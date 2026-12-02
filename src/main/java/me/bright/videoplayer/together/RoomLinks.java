package me.bright.videoplayer.together;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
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

    /**
     * For players who turned on unknown sites: any http(s) page on the public internet.
     * Local and private network addresses (localhost, 192.168.x.x, .local names and so on)
     * stay refused, so a leader can't point browsers at devices on someone's home network.
     */
    public static boolean isPublicWebUrl(String url) {
        if (url == null) {
            return false;
        }
        try {
            URI uri = new URI(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null
                || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) {
                return false;
            }
            return !isLocalHost(host.toLowerCase(Locale.ROOT));
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    private static boolean isLocalHost(String host) {
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            return isPrivate(literal(host.substring(1, host.length() - 1)));
        }
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
            || host.endsWith(".lan") || host.endsWith(".internal") || host.endsWith(".home.arpa")
            || !host.contains(".")) {
            return true;
        }
        String last = host.substring(host.lastIndexOf('.') + 1);
        if (last.matches("[0-9]+|0x[0-9a-f]*")) {
            // It looks like an IP address. Browsers also accept short, octal and hex forms
            // (127.1, 0177.0.0.1, 0x7f.0.0.1) for local addresses, so only the plain form is checked
            // and anything unusual is refused.
            if (!host.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}")) {
                return true;
            }
            return isPrivate(literal(host));
        }
        return false;
    }

    /** Parses an IP literal without any DNS lookup; null when it isn't one. */
    private static InetAddress literal(String address) {
        try {
            return address.matches("[0-9a-fA-F:.%]+") ? InetAddress.getByName(address) : null;
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    private static boolean isPrivate(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
            || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int a = bytes[0] & 0xff;
            int b = bytes[1] & 0xff;
            return a == 0 || a >= 224 || (a == 100 && b >= 64 && b <= 127);
        }
        return (bytes[0] & 0xfe) == 0xfc;  // unique local fc00::/7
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
