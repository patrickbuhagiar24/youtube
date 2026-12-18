package com.patrickbuhagiar.youtv;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves a YouTube video ID to native Media3 inputs using public InnerTube player responses. */
final class YouTubeStreamResolver {
    private static final String WATCH_ROOT = "https://www.youtube.com/watch?v=";
    private static final String PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player";
    private static final String PAGE_USER_AGENT = "Mozilla/5.0 (Linux; Android 10; Android TV) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String TIZEN_TV_USER_AGENT = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) 91.0.4472.101/6.5 TV Safari/537.36";
    private static final int MAX_PAGE_BYTES = 3 * 1024 * 1024;

    private YouTubeStreamResolver() { }

    static ResolvedStream resolve(String videoId, String configuredApiKey) throws IOException {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{6,20}")) {
            throw new IOException("The YouTube video ID is invalid.");
        }

        Bootstrap bootstrap = readBootstrap(videoId);
        String apiKey = bootstrap.apiKey;
        if (apiKey.isEmpty() && configuredApiKey != null
                && configuredApiKey.matches("[A-Za-z0-9_-]{20,100}")) {
            // A project API key can be used as a last resort. The key scraped from YouTube's
            // own watch page is preferred because user-supplied keys may be API-restricted.
            apiKey = configuredApiKey;
        }

        List<ClientProfile> profiles = buildProfiles(bootstrap);
        ResolvedStream sabrCandidate = null;
        String lastPlaybackReason = "";
        IOException lastNetworkError = null;

        for (ClientProfile profile : profiles) {
            JSONObject playerResponse;
            try {
                playerResponse = requestPlayer(videoId, apiKey, bootstrap.visitorData, profile);
            } catch (IOException exception) {
                lastNetworkError = exception;
                continue;
            }

            JSONObject playability = playerResponse.optJSONObject("playabilityStatus");
            String playabilityStatus = playability == null ? "" : playability.optString("status", "");
            if (!playabilityStatus.isEmpty() && !"OK".equals(playabilityStatus)) {
                String reason = playability == null ? "" : playability.optString("reason", "");
                if (reason.isEmpty()) reason = "YouTube returned playback status " + playabilityStatus + ".";
                lastPlaybackReason = reason;
                continue;
            }

            ResolvedStream candidate = parsePlayerResponse(videoId, playerResponse, profile,
                    bootstrap.visitorData);
            if (candidate == null) continue;

            // Prefer native URLs and standard HLS/DASH manifests when available. SABR remains a
            // first-class source and is used when this client has no usable byte-addressable URL.
            if (candidate.type != SourceType.SABR) return candidate;
            if (sabrCandidate == null) sabrCandidate = candidate;
        }

        if (sabrCandidate != null) return sabrCandidate;
        if (!lastPlaybackReason.isEmpty()) {
            throw new IOException("YouTube did not allow native playback: " + lastPlaybackReason);
        }
        if (lastNetworkError != null) {
            throw new IOException("Could not contact YouTube's native stream resolver. "
                    + lastNetworkError.getMessage(), lastNetworkError);
        }
        throw new IOException("YouTube did not return a native stream for this video. "
                + "The video may be private, age-restricted, unavailable in this region, or require "
                + "a proof-of-origin token that Youtv cannot currently mint.");
    }

    private static List<ClientProfile> buildProfiles(Bootstrap bootstrap) {
        List<ClientProfile> profiles = new ArrayList<>();
        profiles.add(new ClientProfile("ANDROID_VR", "1.61.48", 28, "Android", "13.0.0",
                "Meta", "Quest 3", "MOBILE", 33));
        profiles.add(new ClientProfile("ANDROID", "21.02.35", 3, "Android", "14.0.0",
                "Google", "Android TV", "MOBILE", 34));
        profiles.add(new ClientProfile("TVHTML5", "7.20250312.18.00", 7, "Tizen", "6.5",
                "Samsung", "SmartTV", "TV", 0));
        if (!bootstrap.webClientVersion.isEmpty()) {
            profiles.add(new ClientProfile("WEB", bootstrap.webClientVersion, 1, "Windows", "10.0",
                    "", "", "WEB", 0));
        } else {
            profiles.add(new ClientProfile("WEB", "2.20250312.01.00", 1, "Windows", "10.0",
                    "", "", "WEB", 0));
        }
        return profiles;
    }

    private static Bootstrap readBootstrap(String videoId) {
        Bootstrap bootstrap = new Bootstrap();
        HttpURLConnection connection = null;
        try {
            URL url = new URL(WATCH_ROOT + encode(videoId));
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(6500);
            connection.setReadTimeout(8500);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", PAGE_USER_AGENT);
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) return bootstrap;
            byte[] bytes;
            try (InputStream input = connection.getInputStream()) {
                bytes = readLimited(input, MAX_PAGE_BYTES);
            }
            String html = new String(bytes, StandardCharsets.UTF_8);
            bootstrap.apiKey = findHtmlValue(html, "INNERTUBE_API_KEY");
            bootstrap.webClientVersion = findHtmlValue(html, "INNERTUBE_CLIENT_VERSION");
            bootstrap.visitorData = findHtmlValue(html, "VISITOR_DATA");
            if (!bootstrap.apiKey.matches("[A-Za-z0-9_-]{20,100}")) bootstrap.apiKey = "";
            if (!bootstrap.webClientVersion.matches("[A-Za-z0-9._-]{3,80}")) {
                bootstrap.webClientVersion = "";
            }
            if (!bootstrap.visitorData.matches("[A-Za-z0-9_-]{8,2048}")) bootstrap.visitorData = "";
        } catch (Exception ignored) {
            // The InnerTube player endpoint is attempted even if the watch-page bootstrap is
            // blocked by a network filter, captive portal, or an age/consent interstitial.
        } finally {
            if (connection != null) connection.disconnect();
        }
        return bootstrap;
    }

    private static String findHtmlValue(String html, String key) {
        if (html == null || html.isEmpty()) return "";
        Pattern pattern = Pattern.compile("\"" + Pattern.quote(key)
                + "\"\\s*:\\s*\"([^\"]+)\"");
        Matcher matcher = pattern.matcher(html);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static JSONObject requestPlayer(String videoId, String apiKey, String visitorData,
                                            ClientProfile profile) throws IOException {
        HttpURLConnection connection = null;
        try {
            String endpoint = PLAYER_ENDPOINT + "?prettyPrint=false";
            if (apiKey != null && !apiKey.isEmpty()) endpoint += "&key=" + encode(apiKey);
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(18000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", profile.userAgent());
            connection.setRequestProperty("X-YouTube-Client-Name", Integer.toString(profile.clientId));
            connection.setRequestProperty("X-YouTube-Client-Version", profile.version);
            connection.setRequestProperty("Origin", "https://www.youtube.com");
            connection.setRequestProperty("Referer", WATCH_ROOT + encode(videoId));
            if (visitorData != null && !visitorData.isEmpty()) {
                connection.setRequestProperty("X-Goog-Visitor-Id", visitorData);
            }

            JSONObject client = new JSONObject()
                    .put("clientName", profile.name)
                    .put("clientVersion", profile.version)
                    .put("hl", "en")
                    .put("gl", "US")
                    .put("platform", profile.platform)
                    .put("osName", profile.osName)
                    .put("osVersion", profile.osVersion)
                    .put("utcOffsetMinutes", 0);
            if (!profile.deviceMake.isEmpty()) client.put("deviceMake", profile.deviceMake);
            if (!profile.deviceModel.isEmpty()) client.put("deviceModel", profile.deviceModel);
            if (profile.androidSdkVersion > 0) client.put("androidSdkVersion", profile.androidSdkVersion);

            JSONObject body = new JSONObject()
                    .put("context", new JSONObject().put("client", client))
                    .put("videoId", videoId)
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true);
            byte[] request = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(request.length);
            try (java.io.OutputStream output = connection.getOutputStream()) {
                output.write(request);
            }

            int status = connection.getResponseCode();
            InputStream responseStream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            if (responseStream == null) throw new IOException("YouTube player request returned HTTP " + status + ".");
            byte[] responseBytes;
            try (InputStream input = responseStream) {
                responseBytes = readLimited(input, MAX_PAGE_BYTES);
            }
            String responseText = new String(responseBytes, StandardCharsets.UTF_8);
            if (status < 200 || status >= 300) {
                String detail = responseText.length() > 260 ? responseText.substring(0, 260) : responseText;
                throw new IOException("YouTube player request returned HTTP " + status + ". " + detail);
            }
            try {
                return new JSONObject(responseText);
            } catch (JSONException exception) {
                throw new IOException("YouTube returned an invalid player response.", exception);
            }
        } catch (JSONException exception) {
            throw new IOException("Could not build the YouTube player request.", exception);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static ResolvedStream parsePlayerResponse(String videoId, JSONObject playerResponse,
                                                      ClientProfile profile, String visitorData) {
        JSONObject streamingData = playerResponse.optJSONObject("streamingData");
        if (streamingData == null) return null;

        JSONObject videoDetails = playerResponse.optJSONObject("videoDetails");
        String title = videoDetails == null ? "" : videoDetails.optString("title", "");
        long durationMs = 0L;
        if (videoDetails != null) {
            try {
                durationMs = Math.max(0L, Long.parseLong(videoDetails.optString("lengthSeconds", "0")) * 1000L);
            } catch (NumberFormatException ignored) { }
        }

        List<Format> muxed = readFormats(streamingData.optJSONArray("formats"), true);
        List<Format> adaptive = readFormats(streamingData.optJSONArray("adaptiveFormats"), false);
        List<Format> videoFormats = new ArrayList<>();
        List<Format> audioFormats = new ArrayList<>();
        for (Format format : adaptive) {
            if (format.hasVideo) videoFormats.add(format);
            if (format.hasAudio && !format.hasVideo) audioFormats.add(format);
        }

        String dashUrl = safeYouTubeMediaUrl(streamingData.optString("dashManifestUrl", ""));
        String hlsUrl = safeYouTubeMediaUrl(streamingData.optString("hlsManifestUrl", ""));
        String sabrUrl = safeYouTubeMediaUrl(streamingData.optString("serverAbrStreamingUrl", ""));
        String ustreamerConfig = streamingData.optString("videoPlaybackUstreamerConfig", "");
        boolean hasSabrFormats = !sabrUrl.isEmpty() && !ustreamerConfig.isEmpty()
                && !videoFormats.isEmpty() && !audioFormats.isEmpty();

        // A SABR-only player response is common for current clients. Defer it until the other
        // client profiles have had a chance to return ordinary Media3 URLs or a manifest.
        if (hasSabrFormats && muxed.isEmpty() && !(hasDirect(videoFormats) && hasDirect(audioFormats))
                && dashUrl.isEmpty() && hlsUrl.isEmpty()) {
            return new ResolvedStream(SourceType.SABR, videoId, title, durationMs,
                    profile, visitorData, Collections.emptyList(), videoFormats, audioFormats,
                    "", "", sabrUrl, ustreamerConfig);
        }

        List<Format> directMuxed = directFormats(muxed);
        if (!directMuxed.isEmpty()) {
            return new ResolvedStream(SourceType.PROGRESSIVE, videoId, title, durationMs,
                    profile, visitorData, directMuxed, videoFormats, audioFormats,
                    "", "", sabrUrl, ustreamerConfig);
        }

        if (hasDirect(videoFormats) && hasDirect(audioFormats)) {
            return new ResolvedStream(SourceType.ADAPTIVE_FORMATS, videoId, title, durationMs,
                    profile, visitorData, Collections.emptyList(), directFormats(videoFormats),
                    directFormats(audioFormats), "", "", sabrUrl, ustreamerConfig);
        }

        if (!hlsUrl.isEmpty()) {
            return new ResolvedStream(SourceType.HLS, videoId, title, durationMs,
                    profile, visitorData, Collections.emptyList(), videoFormats, audioFormats,
                    "", hlsUrl, sabrUrl, ustreamerConfig);
        }
        if (!dashUrl.isEmpty()) {
            return new ResolvedStream(SourceType.DASH, videoId, title, durationMs,
                    profile, visitorData, Collections.emptyList(), videoFormats, audioFormats,
                    dashUrl, "", sabrUrl, ustreamerConfig);
        }
        if (hasSabrFormats) {
            return new ResolvedStream(SourceType.SABR, videoId, title, durationMs,
                    profile, visitorData, Collections.emptyList(), videoFormats, audioFormats,
                    "", "", sabrUrl, ustreamerConfig);
        }
        return null;
    }

    private static List<Format> readFormats(JSONArray formats, boolean muxed) {
        List<Format> result = new ArrayList<>();
        if (formats == null) return result;
        for (int index = 0; index < formats.length(); index++) {
            JSONObject item = formats.optJSONObject(index);
            if (item == null) continue;
            String mimeType = item.optString("mimeType", "");
            boolean isVideo = mimeType.toLowerCase(Locale.ROOT).startsWith("video/");
            boolean isAudio = mimeType.toLowerCase(Locale.ROOT).startsWith("audio/");
            if (muxed && isVideo) isAudio = true;
            if (!isVideo && !isAudio) continue;

            String url = safeYouTubeMediaUrl(item.optString("url", ""));
            String signatureCipher = item.optString("signatureCipher",
                    item.optString("cipher", ""));
            if (url.isEmpty()) url = decipherableCipherUrl(signatureCipher);
            if (!url.isEmpty() && containsUndecipheredN(url)) url = "";

            result.add(new Format(
                    item.optInt("itag", -1),
                    item.optInt("width", 0),
                    item.optInt("height", 0),
                    item.optInt("bitrate", item.optInt("averageBitrate", 0)),
                    item.optInt("fps", 0),
                    parseLong(item.optString("lastModified", "0")),
                    parseLong(item.optString("contentLength", "0")),
                    parseLong(item.optString("approxDurationMs", "0")),
                    mimeType,
                    item.optString("audioQuality", ""),
                    audioTrackId(item),
                    item.optString("xtags", ""),
                    url,
                    isVideo,
                    isAudio));
        }
        result.sort(Comparator.comparingInt((Format value) -> value.height)
                .thenComparingInt(value -> value.bitrate));
        return result;
    }

    private static List<Format> directFormats(List<Format> formats) {
        List<Format> result = new ArrayList<>();
        for (Format format : formats) if (!format.url.isEmpty()) result.add(format);
        return result;
    }

    private static boolean hasDirect(List<Format> formats) {
        for (Format format : formats) if (!format.url.isEmpty()) return true;
        return false;
    }

    private static String audioTrackId(JSONObject item) {
        JSONObject audioTrack = item.optJSONObject("audioTrack");
        return audioTrack == null ? "" : audioTrack.optString("id", "");
    }

    private static String decipherableCipherUrl(String cipher) {
        if (cipher == null || cipher.isEmpty()) return "";
        String url = queryParameter(cipher, "url");
        String signature = queryParameter(cipher, "sig");
        if (signature.isEmpty()) signature = queryParameter(cipher, "signature");
        if (url.isEmpty() || signature.isEmpty()) return "";
        String parameter = queryParameter(cipher, "sp");
        if (parameter.isEmpty()) parameter = "signature";
        Uri result = Uri.parse(url).buildUpon().appendQueryParameter(parameter, signature).build();
        return safeYouTubeMediaUrl(result.toString());
    }

    private static String queryParameter(String query, String name) {
        try {
            String raw = query.startsWith("?") ? query.substring(1) : query;
            String value = Uri.parse("https://local.invalid/?" + raw).getQueryParameter(name);
            return value == null ? "" : value;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static boolean containsUndecipheredN(String url) {
        try {
            String throttlingParameter = Uri.parse(url).getQueryParameter("n");
            return throttlingParameter != null && !throttlingParameter.isEmpty();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static String safeYouTubeMediaUrl(String value) {
        if (value == null || value.trim().isEmpty()) return "";
        try {
            Uri uri = Uri.parse(value.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(scheme) || host == null) return "";
            host = host.toLowerCase(Locale.ROOT);
            if (!host.equals("googlevideo.com") && !host.endsWith(".googlevideo.com")
                    && !host.equals("youtube.com") && !host.endsWith(".youtube.com")) return "";
            return uri.toString();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static long parseLong(String value) {
        try {
            return Math.max(0L, Long.parseLong(value));
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static byte[] readLimited(InputStream input, int maximumBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(maximumBytes, 32 * 1024));
        byte[] buffer = new byte[16 * 1024];
        int total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > maximumBytes) throw new IOException("YouTube response exceeded the size limit.");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception exception) {
            return value;
        }
    }

    enum SourceType { PROGRESSIVE, ADAPTIVE_FORMATS, DASH, HLS, SABR }

    static final class ResolvedStream {
        final SourceType type;
        final String videoId;
        final String title;
        final long durationMs;
        final ClientProfile profile;
        final String visitorData;
        final List<Format> progressiveFormats;
        final List<Format> videoFormats;
        final List<Format> audioFormats;
        final String dashManifestUrl;
        final String hlsManifestUrl;
        final String serverAbrStreamingUrl;
        final String videoPlaybackUstreamerConfig;

        ResolvedStream(SourceType type, String videoId, String title, long durationMs,
                       ClientProfile profile, String visitorData,
                       List<Format> progressiveFormats, List<Format> videoFormats,
                       List<Format> audioFormats, String dashManifestUrl, String hlsManifestUrl,
                       String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig) {
            this.type = type;
            this.videoId = videoId;
            this.title = title;
            this.durationMs = durationMs;
            this.profile = profile;
            this.visitorData = visitorData;
            this.progressiveFormats = progressiveFormats;
            this.videoFormats = videoFormats;
            this.audioFormats = audioFormats;
            this.dashManifestUrl = dashManifestUrl;
            this.hlsManifestUrl = hlsManifestUrl;
            this.serverAbrStreamingUrl = serverAbrStreamingUrl;
            this.videoPlaybackUstreamerConfig = videoPlaybackUstreamerConfig;
        }

        boolean isAdaptiveManifest() {
            return type == SourceType.DASH || type == SourceType.HLS;
        }

        Format bestProgressive(int maxHeight) {
            return bestFormat(progressiveFormats, maxHeight);
        }

        Format bestVideo(int maxHeight) {
            return bestFormat(videoFormats, maxHeight);
        }

        Format bestAudio() {
            if (audioFormats.isEmpty()) return null;
            Format selected = audioFormats.get(0);
            for (Format format : audioFormats) {
                if (format.bitrate > selected.bitrate) selected = format;
            }
            return selected;
        }

        private static Format bestFormat(List<Format> formats, int maxHeight) {
            if (formats.isEmpty()) return null;
            Format withinLimit = null;
            Format lowest = formats.get(0);
            for (Format format : formats) {
                if (format.height == 0 || format.height < lowest.height) lowest = format;
                if (maxHeight <= 0 || format.height <= maxHeight) {
                    if (withinLimit == null || format.height > withinLimit.height
                            || (format.height == withinLimit.height && format.bitrate > withinLimit.bitrate)) {
                        withinLimit = format;
                    }
                }
            }
            return withinLimit == null ? lowest : withinLimit;
        }

        String sourceSummary() {
            switch (type) {
                case SABR: return "SABR stream";
                case DASH: return "DASH manifest";
                case HLS: return "HLS playlist";
                case ADAPTIVE_FORMATS: return "separate audio and video streams";
                default: return "progressive stream";
            }
        }
    }

    static final class Format {
        final int itag;
        final int width;
        final int height;
        final int bitrate;
        final int fps;
        final long lastModified;
        final long contentLength;
        final long approxDurationMs;
        final String mimeType;
        final String audioQuality;
        final String audioTrackId;
        final String xtags;
        final String url;
        final boolean hasVideo;
        final boolean hasAudio;

        Format(int itag, int width, int height, int bitrate, int fps, long lastModified,
               long contentLength, long approxDurationMs, String mimeType, String audioQuality,
               String audioTrackId, String xtags, String url, boolean hasVideo, boolean hasAudio) {
            this.itag = itag;
            this.width = width;
            this.height = height;
            this.bitrate = bitrate;
            this.fps = fps;
            this.lastModified = lastModified;
            this.contentLength = contentLength;
            this.approxDurationMs = approxDurationMs;
            this.mimeType = mimeType;
            this.audioQuality = audioQuality;
            this.audioTrackId = audioTrackId;
            this.xtags = xtags;
            this.url = url;
            this.hasVideo = hasVideo;
            this.hasAudio = hasAudio;
        }

        byte[] formatIdProto() {
            YouTubeSabrSession.ProtoWriter writer = new YouTubeSabrSession.ProtoWriter();
            if (itag >= 0) writer.int32(1, itag);
            if (lastModified > 0) writer.uint64(2, lastModified);
            if (!xtags.isEmpty()) writer.string(3, xtags);
            return writer.toByteArray();
        }

        String describe() {
            if (height > 0) return height + "p";
            if (hasAudio) return audioQuality.isEmpty() ? "audio" : audioQuality;
            return "itag " + itag;
        }
    }

    static final class ClientProfile {
        final String name;
        final String version;
        final int clientId;
        final String osName;
        final String osVersion;
        final String deviceMake;
        final String deviceModel;
        final String platform;
        final int androidSdkVersion;

        ClientProfile(String name, String version, int clientId, String osName, String osVersion,
                      String deviceMake, String deviceModel, String platform, int androidSdkVersion) {
            this.name = name;
            this.version = version;
            this.clientId = clientId;
            this.osName = osName;
            this.osVersion = osVersion;
            this.deviceMake = deviceMake;
            this.deviceModel = deviceModel;
            this.platform = platform;
            this.androidSdkVersion = androidSdkVersion;
        }

        String userAgent() {
            if ("ANDROID_VR".equals(name)) {
                return "com.google.android.apps.youtube.vr.oculus/" + version
                        + " (Linux; U; Android " + osVersion + "; Quest 3 Build/TP1A) gzip";
            }
            if ("ANDROID".equals(name)) {
                return "com.google.android.youtube/" + version
                        + " (Linux; U; Android " + osVersion + "; " + deviceModel + " Build/UP1A) gzip";
            }
            if ("TVHTML5".equals(name)) return TIZEN_TV_USER_AGENT;
            if ("WEB".equals(name)) return DESKTOP_USER_AGENT;
            return PAGE_USER_AGENT;
        }
    }

    private static final class Bootstrap {
        String apiKey = "";
        String webClientVersion = "";
        String visitorData = "";
    }
}
