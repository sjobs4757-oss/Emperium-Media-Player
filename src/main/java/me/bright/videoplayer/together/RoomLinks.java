package me.bright.videoplayer.together;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * Which links a room member will open. Only https links on the default port,
 * without user-info tricks, from an allowed site (or its subdomains) pass, so a
 * leader can't point everyone's browser at a page that records IP addresses.
 */
public final class RoomLinks {
    private RoomLinks() {
    }

    public static boolean isAllowed(String url, List<String> sites) {
        if (url == null || sites == null) {
            return false;
        }
        try {
            URI uri = new URI(url.trim());
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            if (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            for (String site : sites) {
                String allowed = site == null ? "" : site.trim().toLowerCase(Locale.ROOT);
                if (!allowed.isEmpty() && (host.equals(allowed) || host.endsWith("." + allowed))) {
                    return true;
                }
            }
            return false;
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    public static String hostOf(String url) {
        try {
            String host = new URI(url).getHost();
            return host == null ? "an unknown site" : host;
        } catch (URISyntaxException exception) {
            return "an unknown site";
        }
    }
}
