package me.bright.videoplayer.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Entry point for web playback. This class never touches MCEF itself, so it is
 * safe to load when MCEF Modern is not installed; check {@link #isAvailable()}
 * before calling {@link #create}.
 */
public final class WebMedia {
    public static final String MCEF_MOD_ID = "mcef-modern";
    public static final String HOME_PAGE = "https://www.youtube.com/";
    public static final String MISSING_MESSAGE =
        "Web links need the MCEF Modern mod (Modrinth: mcef-modern) for Minecraft 1.21.11.";

    private WebMedia() {
    }

    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded(MCEF_MOD_ID);
    }

    /** Opens a page in a new off-screen browser. Only call when {@link #isAvailable()}. */
    public static WebPlayer create(String url, int width, int height, int framesPerSecond) {
        return McefWebPlayer.create(url, width, height, framesPerSecond);
    }

    public static boolean isWebUrl(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(value.trim());
            String scheme = uri.getScheme();
            return uri.getHost() != null
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    /** Turns what was typed in the address bar into a URL: a link, a bare domain, or a search. */
    public static String normalizeAddress(String typed) {
        String value = typed == null ? "" : typed.trim();
        if (value.isEmpty()) {
            return HOME_PAGE;
        }
        if (isWebUrl(value)) {
            return value;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        boolean looksLikeHost = !value.contains(" ") && (value.contains(".") || lower.startsWith("localhost"));
        if (looksLikeHost && isWebUrl("https://" + value)) {
            return "https://" + value;
        }
        return "https://www.google.com/search?q=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
