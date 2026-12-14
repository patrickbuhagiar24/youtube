package com.patrickbuhagiar.youtv;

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
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Small, dependency-free client for the YouTube Data API v3. */
final class YouTubeApi {
    private static final String API_ROOT = "https://www.googleapis.com/youtube/v3/";
    private static final int UPLOADS_PER_CHANNEL = 2;
    static final int MAX_SUBSCRIPTION_FEED_VIDEOS = 20;

    private YouTubeApi() { }

    static List<Video> searchVideos(String apiKey, String query) throws IOException, JSONException {
        return searchVideos(apiKey, query, "");
    }

    static List<Video> searchVideos(String apiKey, String query, String channelId)
            throws IOException, JSONException {
        String address = API_ROOT + "search?part=snippet&type=video&maxResults=12&q="
                + encode(query) + "&key=" + encode(apiKey);
        if (channelId != null && !channelId.isEmpty()) address += "&channelId=" + encode(channelId);
        JSONObject response = get(address, null);
        JSONArray items = response.optJSONArray("items");
        List<Video> results = new ArrayList<>();
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            JSONObject id = item.optJSONObject("id");
            JSONObject snippet = item.optJSONObject("snippet");
            if (id == null || snippet == null) continue;
            String videoId = id.optString("videoId", "");
            if (videoId.isEmpty()) continue;
            String thumbnail = "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
            JSONObject thumbnails = snippet.optJSONObject("thumbnails");
            if (thumbnails != null) {
                JSONObject medium = thumbnails.optJSONObject("medium");
                if (medium != null) thumbnail = medium.optString("url", thumbnail);
            }
            results.add(new Video(videoId,
                    snippet.optString("title", "Untitled video"),
                    snippet.optString("channelTitle", "YouTube channel"),
                    thumbnail, parsePublishedAt(snippet.optString("publishedAt", ""))));
        }
        return results;
    }

    static List<Channel> subscriptions(String accessToken) throws IOException, JSONException {
        return subscriptionPage(accessToken, "").channels;
    }

    static SubscriptionPage subscriptionPage(String accessToken, String pageToken)
            throws IOException, JSONException {
        String address = API_ROOT + "subscriptions?part=snippet&mine=true&maxResults=20";
        if (pageToken != null && !pageToken.isEmpty()) {
            address += "&pageToken=" + encode(pageToken);
        }
        JSONObject response = get(address, accessToken);
        JSONArray items = response.optJSONArray("items");
        List<Channel> results = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                JSONObject snippet = item.optJSONObject("snippet");
                if (snippet == null) continue;
                JSONObject resource = snippet.optJSONObject("resourceId");
                String channelId = resource == null ? "" : resource.optString("channelId", "");
                if (channelId.isEmpty()) continue;
                results.add(new Channel(channelId,
                        snippet.optString("title", "YouTube channel"),
                        snippet.optString("description", "")));
            }
        }
        return new SubscriptionPage(results, response.optString("nextPageToken", ""));
    }

    /** Fetches recent uploads from one page of the signed-in user's subscriptions. */
    static FeedPage latestFromSubscriptions(String apiKey, String accessToken, String pageToken)
            throws IOException, JSONException {
        SubscriptionPage page = subscriptionPage(accessToken, pageToken);
        List<Channel> subscribedChannels = page.channels;
        List<Video> results = new ArrayList<>();
        if (subscribedChannels.isEmpty()) return new FeedPage(results, page.nextPageToken);

        StringBuilder channelIds = new StringBuilder();
        for (Channel channel : subscribedChannels) {
            if (channel.id == null || channel.id.isEmpty()) continue;
            if (channelIds.length() > 0) channelIds.append(',');
            channelIds.append(channel.id);
        }
        if (channelIds.length() == 0) return new FeedPage(results, page.nextPageToken);

        String channelsUrl = API_ROOT + "channels?part=contentDetails&id="
                + encode(channelIds.toString()) + "&maxResults=50&key=" + encode(apiKey);
        JSONObject channelsResponse = get(channelsUrl, accessToken);
        JSONArray channelItems = channelsResponse.optJSONArray("items");
        Map<String, String> uploadsPlaylists = new HashMap<>();
        if (channelItems != null) {
            for (int index = 0; index < channelItems.length(); index++) {
                JSONObject item = channelItems.optJSONObject(index);
                if (item == null) continue;
                JSONObject contentDetails = item.optJSONObject("contentDetails");
                JSONObject relatedPlaylists = contentDetails == null
                        ? null : contentDetails.optJSONObject("relatedPlaylists");
                String uploadsId = relatedPlaylists == null
                        ? "" : relatedPlaylists.optString("uploads", "");
                String channelId = item.optString("id", "");
                if (!channelId.isEmpty() && !uploadsId.isEmpty()) {
                    uploadsPlaylists.put(channelId, uploadsId);
                }
            }
        }

        for (Channel channel : subscribedChannels) {
            String uploadsId = uploadsPlaylists.get(channel.id);
            if (uploadsId == null || uploadsId.isEmpty()) continue;

            String playlistUrl = API_ROOT + "playlistItems?part=snippet&playlistId="
                    + encode(uploadsId) + "&maxResults=" + UPLOADS_PER_CHANNEL
                    + "&key=" + encode(apiKey);
            JSONObject playlistResponse = get(playlistUrl, accessToken);
            JSONArray playlistItems = playlistResponse.optJSONArray("items");
            if (playlistItems == null) continue;

            for (int index = 0; index < playlistItems.length(); index++) {
                JSONObject item = playlistItems.optJSONObject(index);
                JSONObject snippet = item == null ? null : item.optJSONObject("snippet");
                if (snippet == null) continue;
                JSONObject resource = snippet.optJSONObject("resourceId");
                String videoId = resource == null ? "" : resource.optString("videoId", "");
                String title = snippet.optString("title", "Untitled video");
                if (videoId.isEmpty() || "Deleted video".equalsIgnoreCase(title)
                        || "Private video".equalsIgnoreCase(title)) {
                    continue;
                }

                String channelTitle = snippet.optString("videoOwnerChannelTitle",
                        snippet.optString("channelTitle", channel.title));
                String thumbnail = "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
                JSONObject thumbnails = snippet.optJSONObject("thumbnails");
                if (thumbnails != null) {
                    JSONObject medium = thumbnails.optJSONObject("medium");
                    if (medium != null) thumbnail = medium.optString("url", thumbnail);
                }
                results.add(new Video(videoId, title, channelTitle, thumbnail,
                        parsePublishedAt(snippet.optString("publishedAt", ""))));
            }
        }

        results.sort((first, second) -> Long.compare(second.publishedAtMs, first.publishedAtMs));
        if (results.size() > MAX_SUBSCRIPTION_FEED_VIDEOS) {
            results = new ArrayList<>(results.subList(0, MAX_SUBSCRIPTION_FEED_VIDEOS));
        }
        return new FeedPage(results, page.nextPageToken);
    }

    static PlaylistsPage playlists(String apiKey, String accessToken, String pageToken)
            throws IOException, JSONException {
        String address = API_ROOT + "playlists?part=snippet,contentDetails,status&mine=true"
                + "&maxResults=50&key=" + encode(apiKey);
        if (pageToken != null && !pageToken.isEmpty()) {
            address += "&pageToken=" + encode(pageToken);
        }
        JSONObject response = get(address, accessToken);
        JSONArray items = response.optJSONArray("items");
        List<Playlist> results = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                Playlist playlist = item == null ? null : parsePlaylist(item);
                if (playlist != null) results.add(playlist);
            }
        }
        return new PlaylistsPage(results, response.optString("nextPageToken", ""));
    }

    static PlaylistItemsPage playlistItems(String apiKey, String accessToken,
                                           String playlistId, String pageToken)
            throws IOException, JSONException {
        String address = API_ROOT + "playlistItems?part=snippet,contentDetails&playlistId="
                + encode(playlistId) + "&maxResults=50&key=" + encode(apiKey);
        if (pageToken != null && !pageToken.isEmpty()) {
            address += "&pageToken=" + encode(pageToken);
        }
        JSONObject response = get(address, accessToken);
        JSONArray items = response.optJSONArray("items");
        List<Video> results = new ArrayList<>();
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                JSONObject snippet = item == null ? null : item.optJSONObject("snippet");
                if (snippet == null) continue;
                JSONObject resource = snippet.optJSONObject("resourceId");
                String videoId = resource == null ? "" : resource.optString("videoId", "");
                String title = snippet.optString("title", "Untitled video");
                if (videoId.isEmpty() || "Deleted video".equalsIgnoreCase(title)
                        || "Private video".equalsIgnoreCase(title)) continue;

                String thumbnail = "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
                JSONObject thumbnails = snippet.optJSONObject("thumbnails");
                if (thumbnails != null) {
                    JSONObject medium = thumbnails.optJSONObject("medium");
                    if (medium != null) thumbnail = medium.optString("url", thumbnail);
                }
                JSONObject contentDetails = item.optJSONObject("contentDetails");
                String publishedAt = contentDetails == null ? ""
                        : contentDetails.optString("videoPublishedAt", "");
                if (publishedAt.isEmpty()) publishedAt = snippet.optString("publishedAt", "");
                results.add(new Video(videoId, title,
                        snippet.optString("videoOwnerChannelTitle",
                                snippet.optString("channelTitle", "YouTube channel")),
                        thumbnail, parsePublishedAt(publishedAt), item.optString("id", "")));
            }
        }
        return new PlaylistItemsPage(results, response.optString("nextPageToken", ""));
    }

    static Playlist createPlaylist(String apiKey, String accessToken, String title)
            throws IOException, JSONException {
        JSONObject snippet = new JSONObject()
                .put("title", title)
                .put("description", "Created with Youtv");
        JSONObject status = new JSONObject().put("privacyStatus", "private");
        JSONObject body = new JSONObject().put("snippet", snippet).put("status", status);
        String address = API_ROOT + "playlists?part=snippet,status&key=" + encode(apiKey);
        return parsePlaylist(postJson(address, accessToken, body));
    }

    static void addVideoToPlaylist(String apiKey, String accessToken,
                                   String playlistId, String videoId)
            throws IOException, JSONException {
        JSONObject resourceId = new JSONObject()
                .put("kind", "youtube#video")
                .put("videoId", videoId);
        JSONObject snippet = new JSONObject()
                .put("playlistId", playlistId)
                .put("resourceId", resourceId);
        JSONObject body = new JSONObject().put("snippet", snippet);
        String address = API_ROOT + "playlistItems?part=snippet&key=" + encode(apiKey);
        postJson(address, accessToken, body);
    }

    static void removePlaylistItem(String apiKey, String accessToken, String playlistItemId)
            throws IOException, JSONException {
        String address = API_ROOT + "playlistItems?id=" + encode(playlistItemId)
                + "&key=" + encode(apiKey);
        delete(address, accessToken);
    }

    private static Playlist parsePlaylist(JSONObject item) {
        String id = item.optString("id", "");
        if (id.isEmpty()) return null;
        JSONObject snippet = item.optJSONObject("snippet");
        JSONObject contentDetails = item.optJSONObject("contentDetails");
        JSONObject status = item.optJSONObject("status");
        return new Playlist(id,
                snippet == null ? "Untitled playlist" : snippet.optString("title", "Untitled playlist"),
                contentDetails == null ? 0 : contentDetails.optInt("itemCount", 0),
                status == null ? "" : status.optString("privacyStatus", ""));
    }

    private static long parsePublishedAt(String value) {
        try {
            return Instant.parse(value).toEpochMilli();
        } catch (DateTimeParseException | NullPointerException exception) {
            return 0L;
        }
    }

    private static JSONObject get(String address, String accessToken)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Youtv/1.0 (Android TV)");
        if (accessToken != null && !accessToken.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + accessToken);
        }
        try {
            int status = connection.getResponseCode();
            String body = readBody(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            JSONObject response = body.isEmpty() ? new JSONObject() : new JSONObject(body);
            if (status >= 400) {
                JSONObject error = response.optJSONObject("error");
                String message = error == null
                        ? "YouTube Data API request failed (HTTP " + status + ")."
                        : error.optString("message", "YouTube Data API request failed.");
                throw new IOException(message);
            }
            return response;
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject postJson(String address, String accessToken, JSONObject payload)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        connection.setRequestProperty("User-Agent", "Youtv/1.0 (Android TV)");
        if (accessToken != null && !accessToken.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + accessToken);
        }
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        try {
            connection.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            String responseBody = readBody(status >= 400
                    ? connection.getErrorStream() : connection.getInputStream());
            JSONObject response = responseBody.isEmpty() ? new JSONObject() : new JSONObject(responseBody);
            if (status >= 400) {
                JSONObject error = response.optJSONObject("error");
                String message = error == null
                        ? "YouTube Data API request failed (HTTP " + status + ")."
                        : error.optString("message", "YouTube Data API request failed.");
                throw new IOException(message);
            }
            return response;
        } finally {
            java.util.Arrays.fill(body, (byte) 0);
            connection.disconnect();
        }
    }

    private static void delete(String address, String accessToken)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod("DELETE");
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Youtv/1.0 (Android TV)");
        if (accessToken != null && !accessToken.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + accessToken);
        }
        try {
            int status = connection.getResponseCode();
            if (status >= 400) {
                String responseBody = readBody(connection.getErrorStream());
                JSONObject response = responseBody.isEmpty() ? new JSONObject() : new JSONObject(responseBody);
                JSONObject error = response.optJSONObject("error");
                String message = error == null
                        ? "YouTube Data API request failed (HTTP " + status + ")."
                        : error.optString("message", "YouTube Data API request failed.");
                throw new IOException(message);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static String readBody(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static final class SubscriptionPage {
        final List<Channel> channels;
        final String nextPageToken;

        SubscriptionPage(List<Channel> channels, String nextPageToken) {
            this.channels = channels;
            this.nextPageToken = nextPageToken == null ? "" : nextPageToken;
        }
    }

    static final class FeedPage {
        final List<Video> videos;
        final String nextPageToken;

        FeedPage(List<Video> videos, String nextPageToken) {
            this.videos = videos;
            this.nextPageToken = nextPageToken == null ? "" : nextPageToken;
        }
    }

    static final class PlaylistsPage {
        final List<Playlist> playlists;
        final String nextPageToken;

        PlaylistsPage(List<Playlist> playlists, String nextPageToken) {
            this.playlists = playlists;
            this.nextPageToken = nextPageToken == null ? "" : nextPageToken;
        }
    }

    static final class PlaylistItemsPage {
        final List<Video> videos;
        final String nextPageToken;

        PlaylistItemsPage(List<Video> videos, String nextPageToken) {
            this.videos = videos;
            this.nextPageToken = nextPageToken == null ? "" : nextPageToken;
        }
    }

    static final class Playlist {
        final String id;
        final String title;
        int itemCount;
        final String privacyStatus;

        Playlist(String id, String title, int itemCount, String privacyStatus) {
            this.id = id;
            this.title = title;
            this.itemCount = itemCount;
            this.privacyStatus = privacyStatus == null ? "" : privacyStatus;
        }
    }

    static final class Video {
        final String id;
        final String title;
        final String channel;
        final String thumbnailUrl;
        final long publishedAtMs;
        final String playlistItemId;

        Video(String id, String title, String channel, String thumbnailUrl) {
            this(id, title, channel, thumbnailUrl, 0L, "");
        }

        Video(String id, String title, String channel, String thumbnailUrl, long publishedAtMs) {
            this(id, title, channel, thumbnailUrl, publishedAtMs, "");
        }

        Video(String id, String title, String channel, String thumbnailUrl,
              long publishedAtMs, String playlistItemId) {
            this.id = id;
            this.title = title;
            this.channel = channel;
            this.thumbnailUrl = thumbnailUrl;
            this.publishedAtMs = publishedAtMs;
            this.playlistItemId = playlistItemId == null ? "" : playlistItemId;
        }
    }

    static final class Channel {
        final String id;
        final String title;
        final String description;

        Channel(String id, String title, String description) {
            this.id = id;
            this.title = title;
            this.description = description;
        }
    }
}
