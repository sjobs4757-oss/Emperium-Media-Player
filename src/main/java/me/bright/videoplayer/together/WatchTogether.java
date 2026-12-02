package me.bright.videoplayer.together;

import java.io.IOException;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerConfig.DisplayMode;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.VideoProjector;
import me.bright.videoplayer.web.WebMedia;
import me.bright.videoplayer.web.WebPlayer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Watch Together: rooms on the IRC server where one leader picks a web video
 * and how it is shown, and everyone else plays it in sync.
 *
 * <p>The leader broadcasts a {@link RoomMessages.State} on every change and as
 * a heartbeat. Positions are stamped with the server's clock (estimated from
 * the IRC {@code TIME} round trip), so members can work out where the leader is
 * right now. Members correct small drift by playing slightly faster or slower,
 * and big drift by seeking. When the leader starts a new video the room holds
 * paused until every member has buffered a few seconds (or 20 s pass), which
 * hides most loading lag. All of this runs on the game thread.
 */
public final class WatchTogether {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int DEFAULT_PORT = 6667;
    private static final int HEARTBEAT_TICKS = 40;
    private static final int STATUS_TICKS = 30;
    private static final double READY_BUFFER_SECONDS = 5.0;
    private static final long HOLD_TIMEOUT_MS = 20_000L;
    private static final long STATUS_STALE_MS = 6_000L;
    private static final int TIME_SYNC_INTERVAL_TICKS = 1200;

    public enum Connection { OFFLINE, CONNECTING, ONLINE }

    public record RoomInfo(String name, int members, boolean locked, String leader, String topic) {
    }

    public record Member(String nick, boolean leader, boolean self, String status, boolean ready, boolean anySite) {
    }

    /** Display settings a member takes from the leader instead of their own config. */
    public record Overrides(DisplayMode mode, int tiles, boolean fill) {
    }

    private static final class MemberState {
        final String nick;
        RoomMessages.Status status;
        long statusAt;

        MemberState(String nick) {
            this.nick = nick;
        }
    }

    private final VideoPlayerConfig config;
    /** Per server (host:port): this computer's login token and the server's certificate pin. Keep private. */
    private final Path authFile = FabricLoader.getInstance().getConfigDir().resolve("videoplayer-rooms.json");
    /** Pre-TLS credentials; replaced by invites, so it is deleted on start. */
    private final Path legacyAuthFile =
        FabricLoader.getInstance().getConfigDir().resolve("videoplayer-watch-together.json");
    private Map<String, Credentials> credentials = new LinkedHashMap<>();

    private static final class Credentials {
        String token;
        String pin;
    }


    private IrcClient client;
    private Connection connection = Connection.OFFLINE;
    private String serverKey = "";
    private String lastError;
    private String myNick;
    private boolean viaTor;

    // Links the leader shared that this member refused (site not on the allowed list)
    private boolean blockedLink;
    private String lastBlockedUrl = "";

    // Clock
    private long clockOffsetMs;
    private long bestRttMs = Long.MAX_VALUE;
    private long timeRequestSentAt;
    private int timeSamplesWanted;
    private int ticks;

    // Lobby
    private final List<RoomInfo> rooms = new ArrayList<>();
    private final List<RoomInfo> roomsInProgress = new ArrayList<>();

    // Room
    private String room;
    private String roomTopic = "";
    private String leaderNick;
    private final Map<String, MemberState> members = new LinkedHashMap<>();

    // Leader
    private RoomMessages.State lastSent;
    private long seq;
    private int ticksSinceSent;
    private String lastLeaderUrl = "";
    private boolean hold;
    private long holdStartedAt;
    private boolean sendSoon;
    private String lastTopic = "";
    private String lastGatedUrl = "";

    // Member
    private RoomMessages.State state;
    private String loadedUrl;
    private int seekCooldown;
    private int playCooldown;
    private double currentRate = 1.0;
    private int ticksSinceStatus;
    private double lastDrift;

    public WatchTogether(VideoPlayerConfig config) {
        this.config = config;
        loadCredentials();
    }

    // ---- public state for the UI -------------------------------------------

    public Connection connection() {
        return connection;
    }

    public String nick() {
        return myNick;
    }

    public String lastError() {
        return lastError;
    }

    public List<RoomInfo> rooms() {
        return List.copyOf(rooms);
    }

    public boolean inRoom() {
        return room != null;
    }

    public String roomName() {
        return room;
    }

    public String roomTopic() {
        return roomTopic;
    }

    public boolean isLeader() {
        return room != null && myNick != null && myNick.equalsIgnoreCase(leaderNick);
    }

    public boolean isHolding() {
        return isLeader() ? hold : state != null && state.hold;
    }

    /** True for a room member who is not the leader: their playback is driven by the room. */
    public boolean controlsPlayback() {
        return inRoom() && !isLeader();
    }

    public Overrides overrides() {
        if (!controlsPlayback() || state == null) {
            return null;
        }
        DisplayMode mode;
        try {
            mode = DisplayMode.valueOf(state.mode);
        } catch (IllegalArgumentException | NullPointerException exception) {
            mode = config.displayMode;
        }
        return new Overrides(mode, Math.max(1, Math.min(12, state.tiles)), state.fill);
    }

    public boolean hasToken(String server) {
        Credentials saved = credentials.get(normalizeServer(server));
        return saved != null && saved.token != null && saved.pin != null;
    }

    public String statusText() {
        return switch (connection) {
            case OFFLINE -> lastError != null ? "Offline: " + lastError : "Not connected";
            case CONNECTING -> "Connecting to " + serverKey + (viaTor ? " through Tor" : "") + "...";
            case ONLINE -> {
                if (room == null) {
                    yield "Connected as " + myNick;
                }
                if (isLeader()) {
                    yield hold ? "Waiting for everyone to buffer" : "Leading " + room;
                }
                if (state == null) {
                    yield "Waiting for the leader";
                }
                if (blockedLink) {
                    yield "Refused the leader's link (site not allowed)";
                }
                if (state.gated) {
                    yield "Leader's site needs everyone to allow unknown sites";
                }
                if (state.url.isEmpty()) {
                    yield "The leader isn't playing a web video";
                }
                if (state.hold) {
                    yield "Buffering before the start";
                }
                yield Math.abs(lastDrift) < 0.3 ? "In sync" : String.format(Locale.ROOT, "Syncing (%+.1f s)", lastDrift);
            }
        };
    }

    public List<Member> members() {
        List<Member> list = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (MemberState member : members.values()) {
            boolean leader = member.nick.equalsIgnoreCase(leaderNick);
            boolean self = member.nick.equalsIgnoreCase(myNick);
            String text;
            boolean ready = false;
            if (leader) {
                text = "leader";
            } else if (member.status == null || now - member.statusAt > STATUS_STALE_MS) {
                text = self ? "you" : "connecting";
            } else if (member.status.blocked) {
                text = "won't open this site";
            } else if (member.status.loading) {
                text = "loading";
            } else {
                ready = member.status.ready;
                text = String.format(Locale.ROOT, "%s, %.0f s buffered, %+.1f s",
                    ready ? "ready" : "buffering", member.status.buf, member.status.drift);
            }
            boolean anySite = self ? config.roomAllowAnySite
                : member.status != null && now - member.statusAt <= STATUS_STALE_MS && member.status.anySite;
            list.add(new Member(member.nick, leader, self, text, ready, anySite));
        }
        return list;
    }

    // ---- connection ---------------------------------------------------------

    public void connect(String server, String accessCode) {
        disconnect();
        String key = normalizeServer(server);
        String host = key.substring(0, key.lastIndexOf(':'));
        int port = Integer.parseInt(key.substring(key.lastIndexOf(':') + 1));
        String hwid = Hwid.forServer(key);
        Credentials saved = credentials.get(key);
        String token = saved == null ? null : saved.token;
        String pin = saved == null ? null : saved.pin;
        String code = accessCode == null ? "" : accessCode.trim();
        String password;
        if (pin == null) {
            lastError = "paste the access code you were given";
            return;
        }
        if (!code.isEmpty()) {
            password = "vp1:code:" + code.replace(":", "") + ":" + hwid;
        } else if (token != null) {
            password = "vp1:token:" + token + ":" + hwid;
        } else {
            lastError = "paste the access code you were given";
            return;
        }
        serverKey = key;
        lastError = null;
        connection = Connection.CONNECTING;
        viaTor = host.endsWith(".onion") || config.roomUseTor;
        Bound listener = new Bound();
        IrcClient fresh = new IrcClient(Minecraft.getInstance(), listener);
        listener.owner = fresh;
        client = fresh;
        fresh.connect(host, port, password, ircNick(), viaTor ? torProxies() : List.of(), pin);
    }

    /** Reads an invite; null when the text isn't one. */
    public static Invite parseInvite(String text) {
        return Invite.parse(text);
    }

    /** Joins with an invite: remembers the server and its pin, then logs in with the code. */
    public String joinWithInvite(String text) {
        Invite invite = parseInvite(text);
        if (invite == null) {
            return "That isn't a valid access code: paste the whole thing (it starts with VP1-).";
        }
        String key = normalizeServer(invite.address());
        Credentials saved = credentials.computeIfAbsent(key, ignored -> new Credentials());
        if (saved.pin != null && !saved.pin.equals(invite.pin())) {
            // A new invite for the same address with a new certificate: the server owner made a new one.
            saved.token = null;
        }
        saved.pin = invite.pin();
        saveCredentials();
        config.roomServer = key;
        config.save();
        connect(key, invite.code());
        return null;
    }

    /** Whether a connection to this address would go through Tor. */
    public boolean usesTor(String server) {
        String key = normalizeServer(server);
        return key.substring(0, key.lastIndexOf(':')).endsWith(".onion") || config.roomUseTor;
    }

    /** Tor's SOCKS port: the configured one, or Tor (9050) then the Tor Browser (9150). */
    private List<InetSocketAddress> torProxies() {
        String setting = config.roomTorProxy == null ? "auto" : config.roomTorProxy.trim();
        if (!setting.isEmpty() && !setting.equalsIgnoreCase("auto")) {
            int colon = setting.lastIndexOf(':');
            try {
                String host = colon > 0 ? setting.substring(0, colon) : "127.0.0.1";
                int port = colon > 0 ? Integer.parseInt(setting.substring(colon + 1)) : Integer.parseInt(setting);
                return List.of(new InetSocketAddress(host, port));
            } catch (NumberFormatException exception) {
                warn("Ignoring roomTorProxy \"" + setting + "\": use host:port or auto.");
            }
        }
        return List.of(new InetSocketAddress("127.0.0.1", 9050), new InetSocketAddress("127.0.0.1", 9150));
    }

    /**
     * Only https links from sites on the allowed list are opened for a room member, so a
     * leader can't send everyone's browser to a page that records visitors' IP addresses.
     */
    public boolean isAllowedRoomLink(String url) {
        return RoomLinks.isAllowed(url, config.roomAllowedSites)
            || (config.roomAllowAnySite && RoomLinks.isPublicWebUrl(url));
    }

    /** Whether every other member of the room has turned on unknown sites (fresh status only). */
    private List<String> membersWithoutAnySite() {
        List<String> missing = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (MemberState member : members.values()) {
            if (member.nick.equalsIgnoreCase(myNick)) {
                continue;
            }
            if (member.status == null || now - member.statusAt > STATUS_STALE_MS || !member.status.anySite) {
                missing.add(member.nick);
            }
        }
        return missing;
    }

    private static String hostOf(String url) {
        return RoomLinks.hostOf(url);
    }

    public void disconnect() {
        IrcClient old = client;
        client = null;
        if (old != null) {
            old.close();
        }
        exitRoom(false);
        connection = Connection.OFFLINE;
        rooms.clear();
    }

    private static String normalizeServer(String server) {
        String value = server == null ? "" : server.trim();
        if (value.isEmpty()) {
            value = "127.0.0.1";
        }
        if (value.startsWith("[") || value.indexOf(':') < 0) {
            value = value + ":" + DEFAULT_PORT;
        }
        int colon = value.lastIndexOf(':');
        String host = value.substring(0, colon).toLowerCase(Locale.ROOT);
        int port;
        try {
            port = Integer.parseInt(value.substring(colon + 1));
        } catch (NumberFormatException exception) {
            port = DEFAULT_PORT;
        }
        return host + ":" + Math.max(1, Math.min(65535, port));
    }

    /** The room nickname setting, or the Minecraft username, made IRC-safe. */
    private String ircNick() {
        String chosen = config.roomNickname == null ? "" : config.roomNickname.trim();
        String name = chosen.isEmpty() ? Minecraft.getInstance().getUser().getName() : chosen;
        String nick = name.replaceAll("[^A-Za-z0-9_\\-]", "");
        if (nick.isEmpty() || Character.isDigit(nick.charAt(0)) || nick.charAt(0) == '-') {
            nick = "mc_" + nick;
        }
        return nick.length() > 30 ? nick.substring(0, 30) : nick;
    }

    /** Passes IRC events on only while they come from the current connection, not an old one. */
    private final class Bound implements IrcClient.Listener {
        private IrcClient owner;

        @Override
        public void onRegistered(String nick) {
            if (owner == client) {
                handleRegistered(nick);
            }
        }

        @Override
        public void onToken(String token) {
            if (owner == client) {
                handleToken(token);
            }
        }

        @Override
        public void onMessage(IrcClient.Message message) {
            if (owner == client) {
                handleMessage(message);
            }
        }

        @Override
        public void onDisconnected(String reason) {
            if (owner == client) {
                handleDisconnected(reason);
            }
        }
    }

    private void handleRegistered(String nick) {
        myNick = nick;
        connection = Connection.ONLINE;
        lastError = null;
        bestRttMs = Long.MAX_VALUE;
        timeSamplesWanted = 5;
        refreshRooms();
        info("Connected to the Watch Together server as " + nick + ".");
    }

    private void handleToken(String token) {
        credentials.computeIfAbsent(serverKey, ignored -> new Credentials()).token = token;
        saveCredentials();
        info("This computer is now whitelisted on " + serverKey + ".");
    }

    private void handleDisconnected(String reason) {
        boolean wasOnline = connection == Connection.ONLINE;
        client = null;
        exitRoom(false);
        connection = Connection.OFFLINE;
        rooms.clear();
        lastError = reason;
        if (wasOnline) {
            warn("Disconnected from Watch Together: " + reason);
        }
    }

    // ---- rooms --------------------------------------------------------------

    public void refreshRooms() {
        if (client != null && connection == Connection.ONLINE) {
            client.send("LIST");
        }
    }

    /** Room names are IRC channels: letters, digits, '-' and '_' only. */
    public static String roomChannel(String name) {
        String cleaned = name.trim().replaceAll("\\s+", "-").replaceAll("[^A-Za-z0-9_\\-]", "");
        if (cleaned.length() > 32) {
            cleaned = cleaned.substring(0, 32);
        }
        return cleaned.isEmpty() ? null : "#" + cleaned;
    }

    public String createRoom(String name, String password) {
        String channel = roomChannel(name);
        if (channel == null) {
            return "Give the room a name (letters, digits, - and _).";
        }
        for (RoomInfo existing : rooms) {
            if (existing.name().equalsIgnoreCase(channel)) {
                return "A room called " + channel.substring(1) + " already exists.";
            }
        }
        if (password != null && password.isBlank()) {
            return "Private rooms need a password.";
        }
        if (password != null && password.contains(" ")) {
            return "Passwords can't contain spaces.";
        }
        joinRoom(channel, password);
        return null;
    }

    public void joinRoom(String channel, String password) {
        if (client == null || connection != Connection.ONLINE) {
            return;
        }
        if (room != null) {
            client.send("PART " + room + " :Switching rooms");
            exitRoom(true);
        }
        client.send("JOIN " + channel + (password != null && !password.isBlank() ? " " + password.trim() : ""));
    }

    public void leaveRoom() {
        if (client != null && room != null) {
            client.send("PART " + room + " :Left");
        }
        exitRoom(true);
        refreshRooms();
    }

    private void enterRoom(String channel) {
        room = channel;
        roomTopic = "";
        leaderNick = null;
        members.clear();
        members.put(myNick.toLowerCase(Locale.ROOT), new MemberState(myNick));
        state = null;
        loadedUrl = null;
        lastSent = null;
        lastLeaderUrl = "";
        hold = false;
        sendSoon = true;
        info("Joined room " + channel.substring(1) + ".");
    }

    /** Leaves room state; a member also stops what the room was playing. */
    private void exitRoom(boolean announce) {
        if (room == null) {
            return;
        }
        boolean wasFollower = controlsPlayback();
        String left = room;
        room = null;
        blockedLink = false;
        lastBlockedUrl = "";
        leaderNick = null;
        members.clear();
        state = null;
        hold = false;
        lastSent = null;
        resetRate();
        VideoProjector projector = VideoPlayerMod.projector();
        if (wasFollower && projector != null && loadedUrl != null) {
            projector.stopPlayback(false);
        }
        loadedUrl = null;
        if (announce) {
            info("Left room " + left.substring(1) + ".");
        }
    }

    public void makeLeader(String nick) {
        if (isLeader() && client != null) {
            client.send("MODE " + room + " +o " + nick);
            client.send("MODE " + room + " -o " + myNick);
        }
    }

    public void kick(String nick) {
        if (isLeader() && client != null) {
            client.send("KICK " + room + " " + nick + " :Removed by the leader");
        }
    }

    /** Leader: pause, let everyone buffer, then start together. */
    public void startTogether() {
        if (!isLeader()) {
            return;
        }
        hold = true;
        holdStartedAt = System.currentTimeMillis();
        sendSoon = true;
        WebPlayer page = VideoPlayerMod.projector().webPlayer();
        if (page != null && page.hasVideo() && !page.isPaused()) {
            page.pause();
        }
    }

    /** Member: drop the sync history and jump straight to the leader's position. */
    public void resync() {
        seekCooldown = 0;
        playCooldown = 0;
        loadedUrl = null;
    }

    // ---- IRC events ----------------------------------------------------------

    private void handleMessage(IrcClient.Message message) {
        String command = message.command();
        switch (command) {
            case "321" -> roomsInProgress.clear();
            case "322" -> roomsInProgress.add(parseListEntry(message));
            case "323" -> {
                rooms.clear();
                rooms.addAll(roomsInProgress);
            }
            case "391" -> onServerTime(message);
            case "JOIN" -> onJoin(message);
            case "353" -> onNames(message);
            case "332" -> {
                if (message.param(1).equalsIgnoreCase(room)) {
                    roomTopic = message.trailing();
                }
            }
            case "TOPIC" -> {
                if (message.param(0).equalsIgnoreCase(room)) {
                    roomTopic = message.trailing();
                }
            }
            case "PART" -> onLeave(message.nick(), message.param(0), false);
            case "KICK" -> onLeave(message.param(1), message.param(0), true);
            case "QUIT" -> {
                if (room != null) {
                    onLeave(message.nick(), room, false);
                }
            }
            case "NICK" -> onNick(message.nick(), message.trailing());
            case "MODE" -> onMode(message);
            case "PRIVMSG" -> onPrivmsg(message);
            case "475" -> warn("Wrong password for " + message.param(1).substring(1) + ".");
            case "403" -> warn(message.trailing() + ": " + message.param(1));
            case "482" -> warn(message.trailing());
            default -> {
                // Other numerics are informational.
            }
        }
    }

    private static RoomInfo parseListEntry(IrcClient.Message message) {
        String name = message.param(1);
        int count;
        try {
            count = Integer.parseInt(message.param(2));
        } catch (NumberFormatException exception) {
            count = 0;
        }
        String text = message.trailing();
        boolean locked = text.startsWith("[+k]");
        String leader = "";
        String topic = text;
        if (text.startsWith("[")) {
            int close = text.indexOf("] ");
            topic = close >= 0 ? text.substring(close + 2) : "";
            if (topic.startsWith("[")) {
                int leaderClose = topic.indexOf(']');
                leader = leaderClose > 0 ? topic.substring(1, leaderClose) : "";
                topic = leaderClose >= 0 ? topic.substring(leaderClose + 1).trim() : topic;
            }
        }
        return new RoomInfo(name, count, locked, leader, topic);
    }

    private void onServerTime(IrcClient.Message message) {
        if (timeRequestSentAt == 0L) {
            return;
        }
        long now = System.currentTimeMillis();
        long rtt = now - timeRequestSentAt;
        timeRequestSentAt = 0L;
        long serverMillis;
        try {
            serverMillis = Long.parseLong(message.param(2));
        } catch (NumberFormatException exception) {
            return;
        }
        if (rtt <= bestRttMs + 15) {
            bestRttMs = Math.min(bestRttMs, rtt);
            clockOffsetMs = serverMillis + rtt / 2 - now;
        }
    }

    private long serverNow() {
        return System.currentTimeMillis() + clockOffsetMs;
    }

    private void onJoin(IrcClient.Message message) {
        String nick = message.nick();
        String channel = message.param(0);
        if (nick != null && nick.equalsIgnoreCase(myNick)) {
            enterRoom(channel);
            return;
        }
        if (channel.equalsIgnoreCase(room) && nick != null) {
            members.put(nick.toLowerCase(Locale.ROOT), new MemberState(nick));
            if (isLeader()) {
                sendSoon = true;
            }
        }
    }

    private void onNames(IrcClient.Message message) {
        if (!message.param(2).equalsIgnoreCase(room)) {
            return;
        }
        for (String entry : message.trailing().split(" ")) {
            if (entry.isEmpty()) {
                continue;
            }
            boolean op = entry.startsWith("@");
            String nick = op ? entry.substring(1) : entry;
            members.computeIfAbsent(nick.toLowerCase(Locale.ROOT), key -> new MemberState(nick));
            if (op) {
                leaderNick = nick;
            }
        }
    }

    private void onLeave(String nick, String channel, boolean kicked) {
        if (nick == null || room == null || !channel.equalsIgnoreCase(room)) {
            return;
        }
        if (nick.equalsIgnoreCase(myNick)) {
            if (kicked) {
                warn("You were removed from the room.");
            }
            exitRoom(!kicked);
            refreshRooms();
            return;
        }
        members.remove(nick.toLowerCase(Locale.ROOT));
    }

    private void onNick(String oldNick, String newNick) {
        if (oldNick == null) {
            return;
        }
        if (oldNick.equalsIgnoreCase(myNick)) {
            myNick = newNick;
        }
        MemberState member = members.remove(oldNick.toLowerCase(Locale.ROOT));
        if (member != null) {
            MemberState renamed = new MemberState(newNick);
            renamed.status = member.status;
            renamed.statusAt = member.statusAt;
            members.put(newNick.toLowerCase(Locale.ROOT), renamed);
        }
        if (oldNick.equalsIgnoreCase(leaderNick)) {
            leaderNick = newNick;
        }
    }

    private void onMode(IrcClient.Message message) {
        if (room == null || !message.param(0).equalsIgnoreCase(room) || message.params().size() < 3) {
            return;
        }
        String modes = message.param(1);
        String target = message.param(2);
        if (modes.equals("+o")) {
            boolean wasLeader = isLeader();
            leaderNick = target;
            if (isLeader() && !wasLeader) {
                // Keep playing what the room was watching, but now we drive it.
                state = null;
                loadedUrl = null;
                resetRate();
                lastLeaderUrl = currentLeaderUrl();
                sendSoon = true;
                info("You now lead the room.");
            }
        } else if (modes.equals("-o") && target.equalsIgnoreCase(leaderNick)) {
            leaderNick = null;
        }
    }

    private void onPrivmsg(IrcClient.Message message) {
        if (room == null || !message.param(0).equalsIgnoreCase(room)) {
            return;
        }
        JsonObject json = RoomMessages.decode(message.trailing());
        String sender = message.nick();
        if (json == null || sender == null || !json.has("t")) {
            return;
        }
        String type = json.get("t").getAsString();
        if (type.equals("state") && sender.equalsIgnoreCase(leaderNick) && !isLeader()) {
            RoomMessages.State incoming = RoomMessages.state(json);
            if (incoming.url == null || !WebMedia.isWebUrl(incoming.url)) {
                incoming.url = "";
            }
            blockedLink = false;
            if (!incoming.url.isEmpty() && !isAllowedRoomLink(incoming.url)) {
                blockedLink = true;
                if (!incoming.url.equals(lastBlockedUrl)) {
                    lastBlockedUrl = incoming.url;
                    warn("Not opening the leader's link from " + hostOf(incoming.url)
                        + ": that site isn't on your allowed list (roomAllowedSites in config/videoplayer.json).");
                }
                incoming.url = "";
            }
            if (incoming.title != null && incoming.title.length() > 200) {
                incoming.title = incoming.title.substring(0, 200);
            }
            state = incoming;
            roomTopic = incoming.title == null ? roomTopic : incoming.title;
        } else if (type.equals("status")) {
            MemberState member = members.computeIfAbsent(sender.toLowerCase(Locale.ROOT), key -> new MemberState(sender));
            member.status = RoomMessages.status(json);
            member.statusAt = System.currentTimeMillis();
        }
    }

    // ---- per-tick work ---------------------------------------------------------

    public void tick(Minecraft minecraft) {
        ticks++;
        if (client == null || connection != Connection.ONLINE) {
            return;
        }
        if (timeRequestSentAt == 0L && (timeSamplesWanted > 0 ? ticks % 10 == 0 : ticks % TIME_SYNC_INTERVAL_TICKS == 0)) {
            timeSamplesWanted = Math.max(0, timeSamplesWanted - 1);
            timeRequestSentAt = System.currentTimeMillis();
            client.send("TIME");
        } else if (timeRequestSentAt != 0L && System.currentTimeMillis() - timeRequestSentAt > 10_000L) {
            timeRequestSentAt = 0L;
        }
        if (room == null) {
            if (ticks % 200 == 0) {
                refreshRooms();
            }
            return;
        }
        if (isLeader()) {
            tickLeader();
        } else {
            tickMember();
        }
    }

    private String currentLeaderUrl() {
        WebPlayer page = VideoPlayerMod.projector().webPlayer();
        String url = page == null ? "" : page.url();
        return WebMedia.isWebUrl(url) ? url : "";
    }

    private void tickLeader() {
        VideoProjector projector = VideoPlayerMod.projector();
        WebPlayer page = projector.webPlayer();
        String url = currentLeaderUrl();
        boolean others = members.size() > 1;

        // An unknown site is only shared when the leader and every member turned unknown sites on.
        boolean gated = false;
        if (!url.isEmpty() && !RoomLinks.isAllowed(url, config.roomAllowedSites)) {
            List<String> missing = membersWithoutAnySite();
            if (!config.roomAllowAnySite || !RoomLinks.isPublicWebUrl(url) || !missing.isEmpty()) {
                gated = true;
                if (!url.equals(lastGatedUrl) || ticks % 600 == 0) {
                    lastGatedUrl = url;
                    if (!config.roomAllowAnySite) {
                        warn("Not sharing " + RoomLinks.hostOf(url) + " with the room: it isn't a trusted site. "
                            + "Everyone, including you, must turn on unknown sites (/video unsafe) to share it.");
                    } else if (!RoomLinks.isPublicWebUrl(url)) {
                        warn("Not sharing " + RoomLinks.hostOf(url) + ": local network addresses are never shared.");
                    } else {
                        warn("Not sharing " + RoomLinks.hostOf(url) + " until these members turn on unknown "
                            + "sites (/video unsafe): " + String.join(", ", missing));
                    }
                }
                url = "";
            }
        }
        if (!gated) {
            lastGatedUrl = "";
        }

        if (!url.equals(lastLeaderUrl)) {
            lastLeaderUrl = url;
            sendSoon = true;
            if (!url.isEmpty() && others) {
                startTogether();
            }
        }

        if (hold) {
            if (page != null && page.hasVideo() && !page.isPaused()) {
                page.pause();
            }
            boolean timedOut = System.currentTimeMillis() - holdStartedAt > HOLD_TIMEOUT_MS;
            if (url.isEmpty() || !others || timedOut || everyoneReady(page)) {
                hold = false;
                if (page != null) {
                    page.play();
                }
                sendSoon = true;
            }
        }

        RoomMessages.State next = new RoomMessages.State();
        next.url = url;
        next.title = page == null ? "" : safe(page.title());
        next.mode = projector.displayMode().name();
        next.tiles = config.skyboxTiles;
        next.fill = config.browserFillVideo;
        next.play = page != null && page.hasVideo() && !page.isPaused() && !hold;
        next.pos = page == null ? 0.0 : page.positionSeconds();
        next.live = page != null && page.isLive();
        next.hold = hold;
        next.gated = gated;
        next.at = serverNow();

        ticksSinceSent++;
        if (sendSoon || ticksSinceSent >= HEARTBEAT_TICKS || changed(lastSent, next)) {
            next.seq = ++seq;
            client.send("PRIVMSG " + room + " :" + RoomMessages.encode(next));
            lastSent = next;
            ticksSinceSent = 0;
            sendSoon = false;
        }

        String topic = next.title.isEmpty() ? (url.isEmpty() ? "" : url) : next.title;
        if (!topic.equals(lastTopic) && ticks % 20 == 0) {
            lastTopic = topic;
            client.send("TOPIC " + room + " :" + (topic.length() > 200 ? topic.substring(0, 200) : topic));
        }
    }

    /** Sends a new state when something visible changed, including a seek by the leader. */
    private boolean changed(RoomMessages.State previous, RoomMessages.State next) {
        if (previous == null) {
            return true;
        }
        if (!previous.url.equals(next.url) || previous.play != next.play || previous.hold != next.hold
            || !previous.mode.equals(next.mode) || previous.tiles != next.tiles || previous.fill != next.fill) {
            return true;
        }
        double expected = previous.play ? previous.pos + (next.at - previous.at) / 1000.0 : previous.pos;
        return !next.live && Math.abs(next.pos - expected) > 1.0;
    }

    private boolean everyoneReady(WebPlayer page) {
        if (page == null || !page.hasVideo()) {
            return false;
        }
        boolean selfReady = page.isLive() || page.bufferedAheadSeconds() >= READY_BUFFER_SECONDS
            || nearEnd(page);
        if (!selfReady) {
            return false;
        }
        long now = System.currentTimeMillis();
        for (MemberState member : members.values()) {
            if (member.nick.equalsIgnoreCase(myNick)) {
                continue;
            }
            if (member.status == null || now - member.statusAt > STATUS_STALE_MS || !member.status.ready) {
                return false;
            }
        }
        return true;
    }

    private static boolean nearEnd(WebPlayer page) {
        double duration = page.durationSeconds();
        return duration > 0.0 && duration - page.positionSeconds() < READY_BUFFER_SECONDS + 1.0;
    }

    private void tickMember() {
        if (seekCooldown > 0) {
            seekCooldown--;
        }
        if (playCooldown > 0) {
            playCooldown--;
        }
        VideoProjector projector = VideoPlayerMod.projector();
        RoomMessages.State current = state;
        ticksSinceStatus++;
        if (current == null) {
            return;
        }
        if (current.url.isEmpty()) {
            if (loadedUrl != null) {
                projector.stopPlayback(false);
                loadedUrl = null;
            }
            sendStatus(null);
            return;
        }
        if (!current.url.equals(loadedUrl) || projector.webPlayer() == null) {
            if (projector.playRoomMedia(current.url)) {
                loadedUrl = current.url;
                seekCooldown = 60;
                resetRate();
            }
            sendStatus(null);
            return;
        }
        WebPlayer page = projector.webPlayer();
        if (!page.hasVideo()) {
            sendStatus(page);
            return;
        }

        boolean shouldPlay = current.play && !current.hold;
        double target = shouldPlay ? current.pos + (serverNow() - current.at) / 1000.0 : current.pos;
        if (shouldPlay == page.isPaused() && playCooldown == 0) {
            if (shouldPlay) {
                page.play();
            } else {
                page.pause();
            }
            playCooldown = 10;
        }

        boolean seekable = !current.live && !page.isLive() && page.durationSeconds() > 0.0;
        if (seekable) {
            double drift = page.positionSeconds() - target;
            lastDrift = drift;
            double seekThreshold = shouldPlay ? 1.5 : 0.5;
            if (Math.abs(drift) > seekThreshold && seekCooldown == 0) {
                // Aim a little ahead while playing: the seek itself takes a moment.
                page.seek(Math.max(0.0, target + (shouldPlay ? 0.2 : 0.0)));
                seekCooldown = 60;
                setRate(page, 1.0);
            } else if (shouldPlay && !page.isWaiting()) {
                double absolute = Math.abs(drift);
                if (currentRate == 1.0 && absolute > 0.25) {
                    setRate(page, drift > 0 ? 0.94 : 1.06);
                } else if (currentRate != 1.0 && absolute < 0.06) {
                    setRate(page, 1.0);
                }
            } else if (!shouldPlay && currentRate != 1.0) {
                setRate(page, 1.0);
            }
        } else {
            lastDrift = 0.0;
        }
        sendStatus(page);
    }

    private void setRate(WebPlayer page, double rate) {
        if (rate != currentRate) {
            currentRate = rate;
            page.setPlaybackRate(rate);
        }
    }

    private void resetRate() {
        if (currentRate != 1.0) {
            currentRate = 1.0;
            VideoProjector projector = VideoPlayerMod.projector();
            WebPlayer page = projector == null ? null : projector.webPlayer();
            if (page != null) {
                page.setPlaybackRate(1.0);
            }
        }
    }

    private void sendStatus(WebPlayer page) {
        if (ticksSinceStatus < STATUS_TICKS || client == null || room == null) {
            return;
        }
        ticksSinceStatus = 0;
        RoomMessages.Status status = new RoomMessages.Status();
        status.loading = page == null || !page.hasVideo();
        status.blocked = blockedLink;
        status.anySite = config.roomAllowAnySite;
        if (page != null && page.hasVideo()) {
            status.buf = Math.round(page.bufferedAheadSeconds() * 10.0) / 10.0;
            status.drift = Math.round(lastDrift * 100.0) / 100.0;
            status.ready = page.isLive() || page.bufferedAheadSeconds() >= READY_BUFFER_SECONDS || nearEnd(page);
        }
        client.send("PRIVMSG " + room + " :" + RoomMessages.encode(status));
        MemberState self = members.get(myNick.toLowerCase(Locale.ROOT));
        if (self != null) {
            self.status = status;
            self.statusAt = System.currentTimeMillis();
        }
    }

    // ---- tokens -----------------------------------------------------------------

    private void loadCredentials() {
        try {
            Files.deleteIfExists(legacyAuthFile);
        } catch (IOException ignored) {
            // Only a stale file.
        }
        if (!Files.isRegularFile(authFile)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(authFile, StandardCharsets.UTF_8)) {
            Map<String, Credentials> loaded =
                GSON.fromJson(reader, new TypeToken<Map<String, Credentials>>() { }.getType());
            if (loaded != null) {
                credentials = new LinkedHashMap<>(loaded);
            }
        } catch (IOException | RuntimeException exception) {
            VideoPlayerMod.LOGGER.warn("Could not read {}.", authFile, exception);
        }
    }

    private void saveCredentials() {
        try {
            Files.createDirectories(authFile.getParent());
            Path temporary = authFile.resolveSibling(authFile.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                GSON.toJson(credentials, writer);
            }
            Files.move(temporary, authFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.setPosixFilePermissions(authFile, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Not a POSIX file system (Windows).
            }
        } catch (IOException exception) {
            VideoPlayerMod.LOGGER.warn("Could not save {}.", authFile, exception);
        }
    }

    // ---- helpers ------------------------------------------------------------------

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static void info(String text) {
        message(ChatFormatting.WHITE, text);
    }

    private static void warn(String text) {
        message(ChatFormatting.YELLOW, text);
    }

    private static void message(ChatFormatting color, String text) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal("[Watch Together] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(text).withStyle(color)), false);
        } else {
            VideoPlayerMod.LOGGER.info(text);
        }
    }
}
