package me.bright.videoplayer.gui;

import java.util.Locale;

import java.util.List;

import me.bright.videoplayer.VideoPlayerConfig;
import me.bright.videoplayer.VideoPlayerConfig.DisplayMode;
import me.bright.videoplayer.VideoPlayerMod;
import me.bright.videoplayer.gui.ui.Icon;
import me.bright.videoplayer.gui.ui.Ui;
import me.bright.videoplayer.gui.ui.UiButton;
import me.bright.videoplayer.gui.ui.UiChoice;
import me.bright.videoplayer.gui.ui.UiList;
import me.bright.videoplayer.gui.ui.UiPanelScreen;
import me.bright.videoplayer.gui.ui.UiScrubber;
import me.bright.videoplayer.gui.ui.UiSlider;
import me.bright.videoplayer.gui.ui.UiTab;
import me.bright.videoplayer.gui.ui.UiTextField;
import me.bright.videoplayer.gui.ui.UiToggle;
import me.bright.videoplayer.together.WatchTogether;
import me.bright.videoplayer.together.WatchTogether.Connection;
import me.bright.videoplayer.together.WatchTogether.Member;
import me.bright.videoplayer.together.WatchTogether.RoomInfo;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Watch Together: connect to the room server, pick or create a room, and see
 * who is in it. The leader's playback and display settings drive everyone else.
 */
public final class RoomsScreen extends UiPanelScreen {
    private enum View { CONNECT, LOBBY, ROOM }

    private static final int ROW = 22;
    /** Which page the room view's right side shows: 0 = Room, 1 = Screen. */
    private static int roomPage;

    private View view;
    private boolean viewWasLeader;
    private boolean compact;
    private int gap = 6;

    private UiTextField inviteField;
    private UiTextField nickField;
    private UiToggle torToggle;
    private UiButton connectButton;
    private UiList<RoomInfo> roomList;
    private UiTextField joinPassword;
    private UiButton joinButton;
    private UiTextField nameField;
    private UiToggle privateToggle;
    private UiTextField createPassword;
    private UiList<Member> memberList;
    private UiButton makeLeaderButton;
    private UiButton removeButton;
    private UiSlider skyTilesSlider;
    private UiButton moveWindowButton;
    private int pendingRoomPage = -1;
    private UiButton transportPause;
    private boolean manualConnect;
    private boolean pendingManualConnect;
    private boolean autoConnectTried;
    private int whitelistedInfoY = -1;
    private int nowPlayingY = -1;
    private int cornerInfoY = -1;
    private int screenInfoY = -1;

    private String notice;
    private long noticeUntil;
    private int helpY = -1;
    private String help;

    public RoomsScreen(Screen parent) {
        super(Component.literal("Watch Together"), parent);
    }

    private static WatchTogether together() {
        return VideoPlayerMod.together();
    }

    private static VideoPlayerConfig config() {
        return VideoPlayerMod.config();
    }

    private View currentView() {
        WatchTogether together = together();
        if (together.connection() != Connection.ONLINE) {
            return View.CONNECT;
        }
        return together.inRoom() ? View.ROOM : View.LOBBY;
    }

    @Override
    protected void init() {
        layoutPanel(600, 340, 0, false);
        compact = panelH < 300;
        gap = compact ? 4 : 6;
        view = currentView();
        viewWasLeader = together().isLeader();
        helpY = -1;
        help = null;
        roomList = null;
        memberList = null;
        nickField = null;
        torToggle = null;
        inviteField = null;
        skyTilesSlider = null;
        moveWindowButton = null;
        makeLeaderButton = null;
        removeButton = null;
        nowPlayingY = -1;
        cornerInfoY = -1;
        screenInfoY = -1;
        whitelistedInfoY = -1;
        transportPause = null;

        // Already whitelisted on the saved server: connect straight away, no fields to fill in.
        WatchTogether together = together();
        if (!autoConnectTried && together.connection() == Connection.OFFLINE
            && together.hasToken(config().roomServer)) {
            autoConnectTried = true;
            together.connect(config().roomServer, "");
            view = currentView();
        }
        switch (view) {
            case CONNECT -> buildConnect();
            case LOBBY -> buildLobby();
            case ROOM -> buildRoom();
        }
    }

    private int headerCentre() {
        return panelY + (compact ? 14 : 18);
    }

    private int titleY() {
        return panelY + (compact ? 30 : 40);
    }

    private int contentTop() {
        return compact ? titleY() + font.lineHeight + 9 : titleY() + Ui.titleHeight(font) + 8 + font.lineHeight + 12;
    }

    private int footerY() {
        return panelBottom() - (compact ? 9 : pad) - 22;
    }

    private void showNotice(String text) {
        notice = text;
        noticeUntil = System.currentTimeMillis() + 6000L;
    }

    // ---- views -------------------------------------------------------------

    /** Whitelisted on the saved server: one button, no fields. */
    private void buildQuickConnect() {
        int y = contentTop();
        whitelistedInfoY = y;
        y += (font.lineHeight + 4) * 2 + 8;
        boolean connecting = together().connection() == Connection.CONNECTING;
        connectButton = addRenderableWidget(UiButton.primary(connecting ? "Cancel" : "Connect", 120, b -> {
            if (together().connection() == Connection.CONNECTING) {
                together().disconnect();
            } else {
                together().connect(config().roomServer, "");
            }
        }));
        connectButton.setPosition(formX, y);
        UiButton other = addRenderableWidget(UiButton.link("Use a different access code",
            b -> pendingManualConnect = true));
        other.setPosition(connectButton.getRight() + 14, y + (22 - other.getHeight()) / 2);
        addFooter(false);
    }

    private void buildConnect() {
        WatchTogether together = together();
        if (!manualConnect && together.hasToken(config().roomServer)) {
            buildQuickConnect();
            return;
        }
        int y = contentTop();
        int half = (formW - gap) / 2;

        inviteField = new UiTextField(font, "Access code", Icon.TERMINAL, formW);
        inviteField.setFrame(formX, y, formW);
        inviteField.setMaxLength(2000);
        inviteField.setHintText("Paste the access code you were given (starts with VP1-)");
        addRenderableWidget(inviteField);
        y += UiTextField.HEIGHT + gap;

        nickField = new UiTextField(font, "Room nickname", null, half);
        nickField.setFrame(formX, y, half);
        nickField.setValue(config().roomNickname);
        nickField.setHintText("blank = your Minecraft name");
        nickField.setMaxLength(30);
        nickField.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
            "The name others in the room see. Leave blank to use your Minecraft username.")));
        addRenderableWidget(nickField);
        torToggle = new UiToggle("Use Tor", config().roomUseTor, formW - half - gap,
            "Optional: also hide your IP from the server's operator by connecting through Tor. Needs Tor "
                + "or the Tor Browser running. Not needed to join.", v -> config().roomUseTor = v);
        torToggle.setPosition(formX + half + gap, y);
        addRenderableWidget(torToggle);
        y += UiTextField.HEIGHT + gap;

        boolean connecting = together.connection() == Connection.CONNECTING;
        connectButton = addRenderableWidget(UiButton.primary(connecting ? "Cancel" : "Join", half, b -> {
            if (together().connection() == Connection.CONNECTING) {
                together().disconnect();
                return;
            }
            config().roomNickname = nickField.getValue().trim();
            config().save();
            String error = together().joinWithInvite(inviteField.getValue());
            if (error != null) {
                showNotice(error);
            }
        }));
        connectButton.setPosition(formX, y);
        y += 22 + gap + 4;

        helpY = y;
        help = "Rooms let a group watch the same web video in sync. Paste the access code you were given; you "
            + "only need it once. The connection is encrypted and only ever talks to the server it names.";

        addFooter(false);
    }

    private void buildLobby() {
        int y = contentTop();
        int listW = (formW - 16) * 56 / 100;
        int rightX = formX + listW + 16;
        int rightW = formX + formW - rightX;
        int footer = footerY();

        int joinRowY = footer - 8 - UiTextField.HEIGHT;
        roomList = new UiList<RoomInfo>(formX, y, listW, joinRowY - gap - y, ROW, RoomInfo::name,
            (g, f, room, x, rowY, w, h, selected) -> {
                int centre = rowY + h / 2;
                Ui.circle(g, x + 9, centre, 3, room.locked() ? Ui.WARN : Ui.ACCENT);
                String count = room.members() + (room.members() == 1 ? " viewer" : " viewers");
                int countX = x + w - 8 - f.width(count);
                Ui.text(g, f, count, countX, centre - 3, Ui.TEXT_MUTED);
                String name = room.name().substring(1);
                int nameMax = countX - x - 30;
                Ui.text(g, f, Ui.ellipsize(f, name, nameMax), x + 18, centre - 3, Ui.TEXT);
                int afterName = x + 18 + Math.min(nameMax, f.width(name)) + 8;
                String detail = room.topic().isEmpty() ? (room.locked() ? "private" : "") : room.topic();
                if (!detail.isEmpty() && countX - afterName > 30) {
                    Ui.text(g, f, Ui.ellipsize(f, detail, countX - afterName - 8), afterName, centre - 3,
                        Ui.TEXT_FAINT);
                }
            })
            .emptyText("No rooms yet. Create one on the right.")
            .onActivate(this::joinSelected);
        roomList.setItems(together().rooms());
        addRenderableWidget(roomList);

        int joinW = 64;
        joinPassword = new UiTextField(font, "Room password", null, listW - joinW - gap);
        joinPassword.setFrame(formX, joinRowY, listW - joinW - gap);
        joinPassword.setHintText("only for private rooms");
        addRenderableWidget(joinPassword);
        joinButton = addRenderableWidget(UiButton.primary("Join", joinW, b -> joinSelected(roomList.selected())));
        joinButton.setPosition(formX + listW - joinW, joinRowY);
        joinButton.setHeight(UiTextField.HEIGHT);

        int ry = y;
        nameField = new UiTextField(font, "New room name", null, rightW);
        nameField.setFrame(rightX, ry, rightW);
        nameField.setHintText("movie-night");
        nameField.setMaxLength(32);
        addRenderableWidget(nameField);
        ry += UiTextField.HEIGHT + gap;
        privateToggle = new UiToggle("Private", false, rightW, "Private rooms need a password to join.", v -> {
        });
        privateToggle.setPosition(rightX, ry);
        addRenderableWidget(privateToggle);
        ry += UiTextField.HEIGHT + gap;
        createPassword = new UiTextField(font, "Password", null, rightW);
        createPassword.setFrame(rightX, ry, rightW);
        createPassword.setHintText("for private rooms");
        createPassword.setMaxLength(64);
        addRenderableWidget(createPassword);
        ry += UiTextField.HEIGHT + gap;
        UiButton create = addRenderableWidget(UiButton.primary("Create room", rightW, b -> {
            String error = together().createRoom(nameField.getValue(),
                privateToggle.value() ? createPassword.getValue() : null);
            if (error != null) {
                showNotice(error);
            }
        }));
        create.setPosition(rightX, ry);

        addFooter(true);
    }

    private void joinSelected(RoomInfo room) {
        if (room == null) {
            showNotice("Pick a room first.");
            return;
        }
        String password = joinPassword.getValue().trim();
        if (room.locked() && password.isEmpty()) {
            showNotice("That room is private: type its password, then Join.");
            return;
        }
        together().joinRoom(room.name(), room.locked() ? password : null);
    }

    private void buildRoom() {
        int y = contentTop();
        int listW = (formW - 16) * 50 / 100;
        int rightX = formX + listW + 16;
        int rightW = formX + formW - rightX;
        int footer = footerY();
        WatchTogether together = together();

        memberList = new UiList<Member>(formX, y, listW, footer - 8 - y, ROW, Member::nick,
            (g, f, member, x, rowY, w, h, selected) -> {
                int centre = rowY + h / 2;
                int dot = member.leader() ? Ui.ACCENT : member.ready() ? Ui.GOOD : Ui.WARN;
                Ui.circle(g, x + 9, centre, 3, dot);
                String name = member.nick() + (member.self() ? " (you)" : "") + (member.anySite() ? "  [any site]" : "");
                String status = member.status();
                int statusW = Math.min(f.width(status), w / 2);
                Ui.text(g, f, Ui.ellipsize(f, name, w - 30 - statusW - 8), x + 18, centre - 3, Ui.TEXT);
                Ui.text(g, f, Ui.ellipsize(f, status, statusW), x + w - 8 - statusW, centre - 3, Ui.TEXT_MUTED);
            });
        memberList.setItems(together.members());
        addRenderableWidget(memberList);

        // The right side has two pages, picked with dot tabs like the settings header.
        UiTab roomTab = new UiTab("Room", () -> roomPage == 0, () -> pendingRoomPage = 0);
        roomTab.setPosition(rightX - 2, y - 2);
        addRenderableWidget(roomTab);
        UiTab screenTab = new UiTab("Screen", () -> roomPage == 1, () -> pendingRoomPage = 1);
        screenTab.setPosition(roomTab.getRight() + 10, y - 2);
        addRenderableWidget(screenTab);
        int ry = y + 16 + gap;
        if (roomPage == 1) {
            ry = buildRoomScreen(rightX, ry, rightW);
        } else {
            ry = buildRoomControls(rightX, ry, rightW);
        }
        helpY = ry;
        helpX = rightX;
        helpW = rightW;

        addFooter(true);
    }

    private int helpX;
    private int helpW;

    /** Room page: what's playing, the playback bar, and the leader's or member's controls. */
    private int buildRoomControls(int rightX, int ry, int rightW) {
        nowPlayingY = ry;
        ry += 12 + font.lineHeight + gap + 2;
        boolean leader = together().isLeader();
        UiScrubber scrubber = new UiScrubber(rightW,
            () -> projector().playbackPositionSeconds(),
            () -> projector().durationSeconds(),
            () -> projector().bufferedAheadSeconds(),
            () -> projector().isLiveStream(),
            fraction -> projector().seekToFraction(fraction));
        scrubber.active = leader;
        scrubber.setPosition(rightX, ry);
        addRenderableWidget(scrubber);
        ry += UiTextField.HEIGHT + gap;
        if (leader) {
            int third = (rightW - gap * 2) / 3;
            UiButton back = addRenderableWidget(UiButton.secondary("10s", third, b -> projector().seekBy(-10.0))
                .withIcon(Icon.BACK).withTooltip("Back 10 seconds, for everyone."));
            back.setPosition(rightX, ry);
            transportPause = addRenderableWidget(UiButton.secondary("Pause", third, b -> projector().togglePause())
                .withIcon(Icon.PAUSE).withTooltip("Pause or resume for everyone."));
            transportPause.setPosition(rightX + third + gap, ry);
            UiButton forward = addRenderableWidget(UiButton.secondary("10s", rightW - (third + gap) * 2,
                b -> projector().seekBy(10.0)).withIcon(Icon.FORWARD).withTooltip("Forward 10 seconds, for everyone."));
            forward.setPosition(rightX + (third + gap) * 2, ry);
            ry += 22 + gap;
        }
        if (leader) {
            UiButton start = addRenderableWidget(UiButton.primary("Start together", rightW,
                b -> together().startTogether()).withIcon(Icon.PLAY)
                .withTooltip("Pause, wait until everyone has buffered, then start in sync."));
            start.setPosition(rightX, ry);
            ry += 22 + gap;
            int half = (rightW - gap) / 2;
            makeLeaderButton = addRenderableWidget(UiButton.secondary("Make leader", half, b -> {
                Member member = memberList.selected();
                if (member != null && !member.self()) {
                    together().makeLeader(member.nick());
                }
            }).withTooltip("Hand the room to the selected member."));
            makeLeaderButton.setPosition(rightX, ry);
            removeButton = addRenderableWidget(UiButton.secondary("Remove", rightW - half - gap, b -> {
                Member member = memberList.selected();
                if (member != null && !member.self()) {
                    together().kick(member.nick());
                }
            }).withTooltip("Remove the selected member from the room."));
            removeButton.setPosition(rightX + half + gap, ry);
            ry += 22 + gap + 4;
            help = "Play a web link from the Video tab or the browser (F9): the room follows it. "
                + "Set where it shows on the Screen page.";
        } else {
            UiButton resync = addRenderableWidget(UiButton.secondary("Re-sync", rightW, b -> together().resync())
                .withIcon(Icon.RELOAD).withTooltip("Reload the room's video and jump to the leader's position."));
            resync.setPosition(rightX, ry);
            ry += 22 + gap + 4;
            help = "The leader picks the video and where it shows. Your volume, hearing range and "
                + "window position stay your own.";
        }
        return ry;
    }

    /**
     * Screen page: the leader edits the room's display type and placement here
     * (shared with everyone at once); members see what the room uses.
     */
    private int buildRoomScreen(int rightX, int ry, int rightW) {
        VideoPlayerConfig config = config();
        int half = (rightW - gap) / 2;
        if (together().isLeader()) {
            UiChoice<DisplayMode> display = new UiChoice<>("Display", List.of(DisplayMode.values()),
                config.displayMode, mode -> mode.label, mode -> switch (mode) {
                    case BLOCKS -> "On the block screen marked by two corner markers (each person's nearest pair).";
                    case SKYBOX -> "Repeated around the whole sky.";
                    case SCREEN -> "In an on-screen window each member places themselves.";
                }, half, mode -> {
                    config().displayMode = mode;
                    config().save();
                });
            display.setPosition(rightX, ry);
            addRenderableWidget(display);
            skyTilesSlider = new UiSlider("Sky tiles", 1, 12, 1, config.skyboxTiles, rightW - half - gap,
                v -> Integer.toString((int) v), v -> config().skyboxTiles = (int) v)
                .withTooltip("How many copies of the video go around the horizon (Skybox).");
            skyTilesSlider.setPosition(rightX + half + gap, ry);
            addRenderableWidget(skyTilesSlider);
            ry += UiTextField.HEIGHT + gap;

            cornerInfoY = ry;
            ry += (font.lineHeight + 2) * 2 + 6;

            UiToggle fill = new UiToggle("Fill video", config.browserFillVideo, half,
                "Stretch the page's video over the whole picture and hide the rest of the site.", v -> {
                    config().browserFillVideo = v;
                    config().save();
                });
            fill.setPosition(rightX, ry);
            addRenderableWidget(fill);
            moveWindowButton = addRenderableWidget(UiButton.secondary("Move window", rightW - half - gap,
                b -> minecraft.setScreen(new OverlayEditorScreen(this)))
                .withTooltip("Place your own on-screen window (Screen display). Not shared."));
            moveWindowButton.setPosition(rightX + half + gap, ry);
            moveWindowButton.setHeight(UiTextField.HEIGHT);
            ry += UiTextField.HEIGHT + gap + 2;
            help = null;
        } else {
            screenInfoY = ry;
            ry += (font.lineHeight + 3) * 4 + 6;
            moveWindowButton = addRenderableWidget(UiButton.secondary("Move window", rightW,
                b -> minecraft.setScreen(new OverlayEditorScreen(this)))
                .withTooltip("Place your own on-screen window (Screen display). Not shared."));
            moveWindowButton.setPosition(rightX, ry);
            ry += 22 + gap + 4;
            help = "Only the leader can change these.";
        }
        return ry;
    }

    private void addFooter(boolean online) {
        int footer = footerY();
        if (!online) {
            UiButton done = addRenderableWidget(UiButton.secondary("Done", 90, b -> onClose()));
            done.setPosition(formX + formW - 90, footer);
            return;
        }
        int buttonW = 90;
        UiButton done = addRenderableWidget(UiButton.secondary("Done", buttonW, b -> onClose()));
        done.setPosition(formX + formW - buttonW, footer);
        UiButton disconnect = addRenderableWidget(UiButton.secondary("Disconnect", buttonW,
            b -> together().disconnect()));
        disconnect.setPosition(done.getX() - gap - buttonW, footer);
        if (view == View.ROOM) {
            UiButton leave = addRenderableWidget(UiButton.secondary("Leave room", buttonW,
                b -> together().leaveRoom()));
            leave.setPosition(disconnect.getX() - gap - buttonW, footer);
        } else {
            UiButton refresh = addRenderableWidget(UiButton.secondary("Refresh", buttonW,
                b -> together().refreshRooms()).withIcon(Icon.RELOAD));
            refresh.setPosition(disconnect.getX() - gap - buttonW, footer);
        }
    }

    // ---- live updates -------------------------------------------------------

    @Override
    public void tick() {
        super.tick();
        WatchTogether together = together();
        View now = currentView();
        if (now != view || (now == View.ROOM && together.isLeader() != viewWasLeader)) {
            rebuildWidgets();
            return;
        }
        if (pendingManualConnect) {
            pendingManualConnect = false;
            manualConnect = true;
            if (together.connection() == Connection.CONNECTING) {
                together.disconnect();
            }
            rebuildWidgets();
            return;
        }
        if (transportPause != null) {
            boolean paused = projector().isPlaybackPaused();
            transportPause.setMessage(Component.literal(paused ? "Play" : "Pause"));
            transportPause.withIcon(paused ? Icon.PLAY : Icon.PAUSE);
            transportPause.active = projector().hasActivePlayback();
        }
        if (pendingRoomPage >= 0) {
            int next = pendingRoomPage;
            pendingRoomPage = -1;
            if (next != roomPage) {
                roomPage = next;
                rebuildWidgets();
                return;
            }
        }
        DisplayMode mode = projector().displayMode();
        if (skyTilesSlider != null) {
            skyTilesSlider.active = mode == DisplayMode.SKYBOX;
        }
        if (moveWindowButton != null) {
            moveWindowButton.active = mode == DisplayMode.SCREEN;
        }
        if (torToggle != null && inviteField != null) {
            me.bright.videoplayer.together.Invite invite = WatchTogether.parseInvite(inviteField.getValue());
            torToggle.active = invite == null || !invite.address().toLowerCase(Locale.ROOT).contains(".onion");
        }
        if (view == View.CONNECT && connectButton != null) {
            boolean connecting = together.connection() == Connection.CONNECTING;
            connectButton.setMessage(Component.literal(connecting ? "Cancel" : inviteField != null ? "Join" : "Connect"));
        }
        if (roomList != null) {
            roomList.setItems(together.rooms());
            RoomInfo selected = roomList.selected();
            joinButton.active = selected != null;
            joinPassword.active = selected == null || selected.locked();
            createPassword.active = privateToggle.value();
        }
        if (memberList != null) {
            memberList.setItems(together.members());
            Member selected = memberList.selected();
            boolean other = selected != null && !selected.self();
            if (makeLeaderButton != null) {
                makeLeaderButton.active = other;
                removeButton.active = other;
            }
        }
    }

    // ---- drawing ------------------------------------------------------------

    @Override
    protected void renderPanelContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        WatchTogether together = together();
        int x = Ui.dotLabel(g, font, "Emperium Media Player", formX, headerCentre(), Ui.ACCENT, Ui.TEXT);
        Ui.dotLabel(g, font, "Watch together", x + 22, headerCentre(), Ui.ACCENT, Ui.TEXT);

        String title = switch (view) {
            case CONNECT -> "Connect to rooms";
            case LOBBY -> "Rooms";
            case ROOM -> together.roomName() == null ? "Room" : together.roomName().substring(1)
                + (together.isLeader() ? "  (you lead)" : "");
        };
        String status = together.statusText();
        int statusColor = statusColor(status);
        if (compact) {
            Ui.text(g, font, title, formX, titleY(), Ui.TEXT);
            int statusX = formX + font.width(title) + 14;
            Ui.text(g, font, Ui.ellipsize(font, status, formX + formW - statusX), statusX, titleY(), statusColor);
        } else {
            Ui.title(g, font, title, formX, titleY(), Ui.TEXT);
            int statusY = titleY() + Ui.titleHeight(font) + 8;
            Ui.text(g, font, "Status", formX, statusY, Ui.TEXT_MUTED);
            Ui.text(g, font, Ui.ellipsize(font, status, formW - font.width("Status") - 10),
                formX + font.width("Status") + 10, statusY, statusColor);
        }

        if (whitelistedInfoY >= 0) {
            Ui.dotLabel(g, font, "This computer is whitelisted on " + config().roomServer, formX,
                whitelistedInfoY + font.lineHeight / 2, Ui.GOOD, Ui.TEXT);
            Ui.text(g, font, "Opening Together connects automatically"
                    + (together.usesTor(config().roomServer) ? ", through Tor." : "."), formX + 17,
                whitelistedInfoY + font.lineHeight + 6, Ui.TEXT_MUTED);
        }
        if (nowPlayingY >= 0) {
            Ui.text(g, font, "Now playing", helpX, nowPlayingY, Ui.TEXT_MUTED);
            String topic = together.roomTopic();
            Ui.text(g, font, Ui.ellipsize(font, topic == null || topic.isEmpty() ? "Nothing yet" : topic, helpW),
                helpX, nowPlayingY + 12, Ui.TEXT);
        }
        if (cornerInfoY >= 0) {
            drawInfo(g, "Screen", projector().hasBlockScreen() ? projector().blockScreenText() : null, helpX,
                cornerInfoY);
            Ui.text(g, font, Ui.ellipsize(font, "Mark corners: EMP signs or golden-apple frames.", helpW), helpX,
                cornerInfoY + font.lineHeight + 2, Ui.TEXT_FAINT);
        }
        if (screenInfoY >= 0) {
            WatchTogether.Overrides room = together.overrides();
            int y = screenInfoY;
            int step = font.lineHeight + 3;
            if (room == null) {
                Ui.text(g, font, "Waiting for the leader's settings...", helpX, y, Ui.TEXT_FAINT);
            } else {
                drawInfo(g, "Display", room.mode().label, helpX, y);
                drawInfo(g, "Screen", projector().hasBlockScreen() ? projector().blockScreenText() : null,
                    helpX, y + step);
                drawInfo(g, "Sky tiles", Integer.toString(room.tiles()), helpX, y + step * 2);
                drawInfo(g, "Fill video", room.fill() ? "on" : "off", helpX, y + step * 3);
            }
        }
        if (view == View.LOBBY) {
            int rightX = formX + (formW - 16) * 56 / 100 + 16;
            Ui.text(g, font, "Create a room", rightX, contentTop() - 12, Ui.TEXT_MUTED);
        }

        if (helpY >= 0 && help != null) {
            int helpLeft = view == View.ROOM ? helpX : formX + 4;
            int helpWidth = view == View.ROOM ? helpW : formW - 8;
            int y = helpY;
            for (var line : font.split(Component.literal(help), helpWidth)) {
                if (y + font.lineHeight > footerY() - 6) {
                    break;
                }
                g.drawString(font, line, helpLeft, y, Ui.TEXT_FAINT, false);
                y += font.lineHeight + 2;
            }
        }

        if (notice != null && System.currentTimeMillis() < noticeUntil) {
            Ui.text(g, font, Ui.ellipsize(font, notice, formW - 300), formX, footerY() + 7, Ui.WARN);
        }
    }

    /** "Label  value" on one line; a missing value shows as "not set". */
    private void drawInfo(GuiGraphics g, String label, String value, int x, int y) {
        int labelWidth = 62;
        Ui.text(g, font, label, x, y, Ui.TEXT_MUTED);
        Ui.text(g, font, Ui.ellipsize(font, value == null ? "not set" : value, helpW - labelWidth), x + labelWidth, y,
            value == null ? Ui.TEXT_FAINT : Ui.TEXT);
    }

    private static int statusColor(String status) {
        String lower = status.toLowerCase(Locale.ROOT);
        if (lower.startsWith("offline")) {
            return Ui.BAD;
        }
        if (lower.startsWith("connecting") || lower.startsWith("waiting") || lower.startsWith("syncing")
            || lower.startsWith("buffering") || lower.contains("isn't")) {
            return Ui.WARN;
        }
        if (lower.startsWith("connected") || lower.startsWith("in sync") || lower.startsWith("leading")) {
            return Ui.GOOD;
        }
        return Ui.TEXT;
    }
}
