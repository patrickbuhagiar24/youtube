package com.patrickbuhagiar.youtv;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Pure Java navigation policy shared by MainActivity and JVM unit tests. */
public final class UrlPolicy {
    public static final String YOUTUBE_HOME_URL = "https://www.youtube.com/";

    private static final String[] IN_APP_DOMAINS = {
            "youtube.com",
            "youtube-nocookie.com",
            "accounts.google.com",
            "consent.google.com",
            "myaccount.google.com"
    };

    public enum Action {
        ALLOW,
        LOAD_IN_CURRENT_SESSION,
        OPEN_EXTERNAL,
        DENY
    }

    private UrlPolicy() {
    }

    public static boolean isAtOrBelowDomain(String host, String domain) {
        if (host == null || domain == null) return false;
        String lowerHost = host.toLowerCase(Locale.ROOT);
        String lowerDomain = domain.toLowerCase(Locale.ROOT);
        return lowerHost.equals(lowerDomain) || lowerHost.endsWith("." + lowerDomain);
    }

    public static boolean isInAppHost(String host) {
        if (host == null || host.isEmpty()) return false;
        for (String domain : IN_APP_DOMAINS) {
            if (isAtOrBelowDomain(host, domain)) {
                return true;
            }
        }
        return false;
    }

    public static String extractScheme(String rawUri) {
        if (rawUri == null) return null;
        String trimmed = rawUri.trim();
        if (trimmed.isEmpty()) return null;
        int colon = trimmed.indexOf(':');
        if (colon <= 0) return null;
        return trimmed.substring(0, colon).toLowerCase(Locale.ROOT);
    }

    public static String extractHost(String rawUri) {
        if (rawUri == null) return null;
        try {
            URI uri = new URI(rawUri.trim());
            String host = uri.getHost();
            return host != null ? host.toLowerCase(Locale.ROOT) : null;
        } catch (URISyntaxException ignored) {
            return null;
        }
    }

    public static boolean isHttpOrHttps(String rawUri) {
        String scheme = extractScheme(rawUri);
        return "https".equals(scheme) || "http".equals(scheme);
    }

    public static boolean isInternalBrowserScheme(String rawUri) {
        String scheme = extractScheme(rawUri);
        return "about".equals(scheme) || "blob".equals(scheme) || "data".equals(scheme);
    }

    public static Action classifyNavigation(String rawUri, boolean opensNewWindow) {
        if (rawUri == null || rawUri.trim().isEmpty()) {
            return Action.DENY;
        }
        if (isInternalBrowserScheme(rawUri)) {
            return opensNewWindow ? Action.DENY : Action.ALLOW;
        }
        if (!isHttpOrHttps(rawUri)) {
            return Action.DENY;
        }
        if (!opensNewWindow) {
            return Action.ALLOW;
        }
        String host = extractHost(rawUri);
        if (isInAppHost(host)) {
            return Action.LOAD_IN_CURRENT_SESSION;
        }
        return Action.OPEN_EXTERNAL;
    }

    public static boolean isSafeExternalUri(String rawUri) {
        return isHttpOrHttps(rawUri) && extractHost(rawUri) != null;
    }
}
