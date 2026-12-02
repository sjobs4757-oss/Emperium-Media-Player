package me.bright.videoplayer.together;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * A room invite ({@code VP1-} + base64url JSON): the server's address, the
 * SHA-256 fingerprint of its certificate (pinned for every connection), and a
 * one-time access code.
 */
public record Invite(String address, String pin, String code) {
    private static final String PREFIX = "VP1-";

    /** Returns the invite in {@code text}, or null when it isn't a valid one. */
    public static Invite parse(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        if (!value.startsWith(PREFIX) || value.length() > 2000) {
            return null;
        }
        try {
            byte[] json = Base64.getUrlDecoder().decode(value.substring(PREFIX.length()));
            JsonObject fields = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
            String address = fields.get("a").getAsString().trim();
            String pin = fields.get("f").getAsString().trim().toLowerCase(Locale.ROOT);
            String code = fields.get("c").getAsString().trim();
            if (!address.matches("[A-Za-z0-9.\\-\\[\\]:]{1,260}") || !address.contains(":")
                || !pin.matches("[0-9a-f]{64}") || !code.matches("[A-Za-z0-9\\-]{4,40}")) {
                return null;
            }
            return new Invite(address, pin, code);
        } catch (RuntimeException exception) {
            return null;
        }
    }
}
