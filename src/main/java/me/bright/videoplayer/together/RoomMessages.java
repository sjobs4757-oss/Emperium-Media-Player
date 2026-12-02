package me.bright.videoplayer.together;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The sync messages sent to a room. They travel as CTCP-style PRIVMSGs
 * ({@code \u0001VP <json>\u0001}) so ordinary IRC clients show them as CTCP.
 */
public final class RoomMessages {
    public static final String CTCP_TAG = "VP";
    private static final Gson GSON = new Gson();

    private RoomMessages() {
    }

    /** Sent by the leader: what to play, how to show it, and where playback is. */
    public static final class State {
        public String t = "state";
        public long seq;
        public String url = "";
        public String title = "";
        public String mode = "";
        public int tiles = 4;
        public boolean fill = true;
        /** True while playing (not paused). */
        public boolean play;
        /** Playback position in seconds at server time {@link #at}. */
        public double pos;
        /** Server clock in milliseconds when {@link #pos} was taken. */
        public long at;
        public boolean live;
        /** True while the leader waits for everyone to buffer before starting. */
        public boolean hold;
        /** The leader is on a site that isn't on the allowed list and not everyone allows unknown sites. */
        public boolean gated;
    }

    /** Sent by every member: how loaded and how in-sync they are. */
    public static final class Status {
        public String t = "status";
        public boolean ready;
        public boolean loading;
        public double buf;
        public double drift;
        /** The member refused the leader's link because its site isn't on their allowed list. */
        public boolean blocked;
        /** The member turned on unknown sites (after the warning). */
        public boolean anySite;
    }

    public static String encode(Object message) {
        return "\u0001" + CTCP_TAG + " " + GSON.toJson(message) + "\u0001";
    }

    /** The JSON object in a room PRIVMSG, or null if it is not one of ours. */
    public static JsonObject decode(String text) {
        String prefix = "\u0001" + CTCP_TAG + " ";
        if (text == null || !text.startsWith(prefix)) {
            return null;
        }
        String json = text.substring(prefix.length());
        if (json.endsWith("\u0001")) {
            json = json.substring(0, json.length() - 1);
        }
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public static State state(JsonObject json) {
        return GSON.fromJson(json, State.class);
    }

    public static Status status(JsonObject json) {
        return GSON.fromJson(json, Status.class);
    }
}
