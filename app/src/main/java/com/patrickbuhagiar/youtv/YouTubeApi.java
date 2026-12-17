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
                    thumbnail, parsePublishedAt(snippet.optString("publishedAt", "")), "",
                    snippet.optString("channelId", ""), snippet.optString("description", ""),
                    "", 0L, 0L, 0L, snippet.optString("categoryId", ""), false));
        }
        if (!results.isEmpty()) {
            try {
                Map<String, Video> details = videoDetailsByIds(apiKey, results);
                for (int index = 0; index < results.size(); index++) {
                    Video detail = details.get(results.get(index).id);
                    if (detail != null) results.set(index, detail);
                }
            } catch (IOException | JSONException ignored) {
                // Keep usable search results even if metadata enrichment is unavailable.
            }
        }
        return results;
    }

    static Video videoDetails(String apiKey, String videoId) throws IOException, JSONException {
        Map<String, Video> videos = videoDetailsByIds(apiKey,
                java.util.Collections.singletonList(new Video(videoId, "", "", "")));
        return videos.get(videoId);
    }

    private static Map<String, Video> videoDetailsByIds(String apiKey, List<Video> videos)
            throws IOException, JSONException {
        StringBuilder ids = new StringBuilder();
        for (Video video : videos) {
            if (video == null || video.id == null || video.id.isEmpty()) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(video.id);
        }
        if (ids.length() == 0) return new HashMap<>();
        String address = API_ROOT + "videos?part=snippet,contentDetails,statistics&id="
                + encode(ids.toString()) + "&key=" + encode(apiKey);
        JSONObject response = get(address, null);
        JSONArray items = response.optJSONArray("items");
        Map<String, Video> results = new HashMap<>();
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            Video detail = parseVideo(item);
            if (detail != null) results.put(detail.id, detail);
        }
        return results;
    }

    private static Video parseVideo(JSONObject item) {
        String id = item.optString("id", "");
        JSONObject snippet = item.optJSONObject("snippet");
        if (id.isEmpty() || snippet == null) return null;
        String thumbnail = thumbnailUrl(snippet.optJSONObject("thumbnails"),
                "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg");
        JSONObject content = item.optJSONObject("contentDetails");
        JSONObject statistics = item.optJSONObject("statistics");
        return new Video(id, snippet.optString("title", "Untitled video"),
                snippet.optString("channelTitle", "YouTube channel"), thumbnail,
                parsePublishedAt(snippet.optString("publishedAt", "")), "",
                snippet.optString("channelId", ""), snippet.optString("description", ""),
                content == null ? "" : content.optString("duration", ""),
                statistics == null ? 0L : statistics.optLong("viewCount", 0L),
                statistics == null ? 0L : statistics.optLong("likeCount", 0L),
                statistics == null ? 0L : statistics.optLong("commentCount", 0L),
                snippet.optString("categoryId", ""), true);
    }

    static List<Channel> searchChannels(String apiKey, String query)
            throws IOException, JSONException {
        String address = API_ROOT + "search?part=snippet&type=channel&maxResults=12&q="
                + encode(query) + "&key=" + encode(apiKey);
        JSONObject response = get(address, null);
        JSONArray items = response.optJSONArray("items");
        List<Channel> results = new ArrayList<>();
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            JSONObject id = item == null ? null : item.optJSONObject("id");
            JSONObject snippet = item == null ? null : item.optJSONObject("snippet");
            String channelId = id == null ? "" : id.optString("channelId", "");
            if (channelId.isEmpty() || snippet == null) continue;
            results.add(new Channel(channelId,
                    snippet.optString("title", "YouTube channel"),
                    snippet.optString("description", ""),
                    thumbnailUrl(snippet.optJSONObject("thumbnails"), ""), "", "", "", "",
                    parsePublishedAt(snippet.optString("publishedAt", "")), "", false));
        }
        try {
            enrichChannels(apiKey, results);
        } catch (IOException | JSONException ignored) {
            // Keep usable search results if channel statistics are unavailable.
        }
        return results;
    }

    static Channel channelDetails(String apiKey, String channelId)
            throws IOException, JSONException {
        List<Channel> result = channelDetailsByIds(apiKey,
                java.util.Collections.singletonList(channelId));
        return result.isEmpty() ? null : result.get(0);
    }

    private static void enrichChannels(String apiKey, List<Channel> channels)
            throws IOException, JSONException {
        StringBuilder ids = new StringBuilder();
        for (Channel channel : channels) {
            if (channel.id == null || channel.id.isEmpty()) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(channel.id);
        }
        if (ids.length() == 0) return;
        List<Channel> details = channelDetailsByIds(apiKey,
                java.util.Arrays.asList(ids.toString().split(",")));
        Map<String, Channel> byId = new HashMap<>();
        for (Channel channel : details) byId.put(channel.id, channel);
        for (int index = 0; index < channels.size(); index++) {
            Channel detail = byId.get(channels.get(index).id);
            if (detail != null) {
                detail.subscriptionId = channels.get(index).subscriptionId;
                detail.subscriptionStatusKnown = channels.get(index).subscriptionStatusKnown;
                channels.set(index, detail);
            }
        }
    }

    private static List<Channel> channelDetailsByIds(String apiKey, List<String> channelIds)
            throws IOException, JSONException {
        StringBuilder ids = new StringBuilder();
        for (String channelId : channelIds) {
            if (channelId == null || channelId.isEmpty()) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(channelId);
        }
        List<Channel> results = new ArrayList<>();
        if (ids.length() == 0) return results;
        String address = API_ROOT + "channels?part=snippet,statistics&id="
                + encode(ids.toString()) + "&key=" + encode(apiKey);
        JSONArray items = get(address, null).optJSONArray("items");
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            Channel channel = item == null ? null : parseChannel(item);
            if (channel != null) results.add(channel);
        }
        return results;
    }

    private static Channel parseChannel(JSONObject item) {
        String id = item.optString("id", "");
        JSONObject snippet = item.optJSONObject("snippet");
        if (id.isEmpty() || snippet == null) return null;
        JSONObject statistics = item.optJSONObject("statistics");
        String subscribers = statistics == null || statistics.optBoolean("hiddenSubscriberCount", false)
                ? "" : statistics.optString("subscriberCount", "");
        return new Channel(id, snippet.optString("title", "YouTube channel"),
                snippet.optString("description", ""),
                thumbnailUrl(snippet.optJSONObject("thumbnails"), ""),
                snippet.optString("customUrl", ""), subscribers,
                statistics == null ? "" : statistics.optString("videoCount", ""),
                statistics == null ? "" : statistics.optString("viewCount", ""),
                parsePublishedAt(snippet.optString("publishedAt", "")), "", true);
    }

    static List<Playlist> searchPlaylists(String apiKey, String query)
            throws IOException, JSONException {
        String address = API_ROOT + "search?part=snippet&type=playlist&maxResults=12&q="
                + encode(query) + "&key=" + encode(apiKey);
        JSONObject response = get(address, null);
        JSONArray items = response.optJSONArray("items");
        List<Playlist> results = new ArrayList<>();
        if (items == null) return results;
        List<String> ids = new ArrayList<>();
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            JSONObject id = item == null ? null : item.optJSONObject("id");
            JSONObject snippet = item == null ? null : item.optJSONObject("snippet");
            String playlistId = id == null ? "" : id.optString("playlistId", "");
            if (playlistId.isEmpty() || snippet == null) continue;
            ids.add(playlistId);
            results.add(new Playlist(playlistId, snippet.optString("title", "Untitled playlist"),
                    0, "", snippet.optString("description", ""),
                    thumbnailUrl(snippet.optJSONObject("thumbnails"), ""),
                    snippet.optString("channelId", ""),
                    snippet.optString("channelTitle", "YouTube channel"), true));
        }
        if (!ids.isEmpty()) {
            try {
                Map<String, Playlist> details = playlistDetailsByIds(apiKey, ids);
                for (int index = 0; index < results.size(); index++) {
                    Playlist detail = details.get(results.get(index).id);
                    if (detail != null) results.set(index, detail);
                }
            } catch (IOException | JSONException ignored) {
                // Keep basic search data if playlist metadata is unavailable.
            }
        }
        return results;
    }

    static Playlist playlistDetails(String apiKey, String playlistId)
            throws IOException, JSONException {
        Map<String, Playlist> details = playlistDetailsByIds(apiKey,
                java.util.Collections.singletonList(playlistId));
        return details.get(playlistId);
    }

    private static Map<String, Playlist> playlistDetailsByIds(String apiKey, List<String> playlistIds)
            throws IOException, JSONException {
        StringBuilder ids = new StringBuilder();
        for (String playlistId : playlistIds) {
            if (playlistId == null || playlistId.isEmpty()) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(playlistId);
        }
        Map<String, Playlist> results = new HashMap<>();
        if (ids.length() == 0) return results;
        String address = API_ROOT + "playlists?part=snippet,contentDetails,status&id="
                + encode(ids.toString()) + "&key=" + encode(apiKey);
        JSONArray items = get(address, null).optJSONArray("items");
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            Playlist playlist = item == null ? null : parsePlaylist(item);
            if (playlist != null) results.put(playlist.id, playlist);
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
                        snippet.optString("description", ""),
                        thumbnailUrl(snippet.optJSONObject("thumbnails"), ""), "", "", "", "",
                        parsePublishedAt(snippet.optString("publishedAt", "")),
                        item.optString("id", ""), false, true));
            }
        }
        return new SubscriptionPage(results, response.optString("nextPageToken", ""));
    }

    static String subscriptionIdForChannel(String accessToken, String channelId)
            throws IOException, JSONException {
        if (channelId == null || channelId.isEmpty()) return "";
        String address = API_ROOT + "subscriptions?part=snippet&mine=true&forChannelId="
                + encode(channelId) + "&maxResults=50";
        JSONArray items = get(address, accessToken).optJSONArray("items");
        if (items == null) return "";
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            JSONObject snippet = item == null ? null : item.optJSONObject("snippet");
            JSONObject resource = snippet == null ? null : snippet.optJSONObject("resourceId");
            String subscribedChannelId = resource == null ? "" : resource.optString("channelId", "");
            String subscriptionId = item == null ? "" : item.optString("id", "");
            if (channelId.equals(subscribedChannelId) && !subscriptionId.isEmpty()) {
                return subscriptionId;
            }
        }
        return "";
    }

    static String subscribeToChannel(String apiKey, String accessToken, String channelId)
            throws IOException, JSONException {
        JSONObject resourceId = new JSONObject()
                .put("kind", "youtube#channel")
                .put("channelId", channelId);
        JSONObject snippet = new JSONObject().put("resourceId", resourceId);
        JSONObject body = new JSONObject().put("snippet", snippet);
        String address = API_ROOT + "subscriptions?part=snippet&key=" + encode(apiKey);
        String subscriptionId = postJson(address, accessToken, body).optString("id", "");
        if (subscriptionId.isEmpty()) {
            throw new IOException("YouTube did not return the new subscription ID.");
        }
        return subscriptionId;
    }

    static void unsubscribeFromChannel(String apiKey, String accessToken, String subscriptionId)
            throws IOException, JSONException {
        String address = API_ROOT + "subscriptions?id=" + encode(subscriptionId)
                + "&key=" + encode(apiKey);
        delete(address, accessToken);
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
                status == null ? "" : status.optString("privacyStatus", ""),
                snippet == null ? "" : snippet.optString("description", ""),
                snippet == null ? "" : thumbnailUrl(snippet.optJSONObject("thumbnails"), ""),
                snippet == null ? "" : snippet.optString("channelId", ""),
                snippet == null ? "YouTube channel"
                        : snippet.optString("channelTitle", "YouTube channel"), true);
    }

    private static String thumbnailUrl(JSONObject thumbnails, String fallback) {
        if (thumbnails == null) return fallback == null ? "" : fallback;
        for (String size : new String[]{"maxres", "high", "medium", "default"}) {
            JSONObject thumbnail = thumbnails.optJSONObject(size);
            if (thumbnail == null) continue;
            String url = thumbnail.optString("url", "");
            if (!url.isEmpty()) return url;
        }
        return fallback == null ? "" : fallback;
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
        final String description;
        final String thumbnailUrl;
        final String channelId;
        final String channelTitle;
        final boolean metadataLoaded;

        Playlist(String id, String title, int itemCount, String privacyStatus) {
            this(id, title, itemCount, privacyStatus, "", "", "", "YouTube channel", false);
        }

        Playlist(String id, String title, int itemCount, String privacyStatus,
                 String description, String thumbnailUrl, String channelId, String channelTitle,
                 boolean metadataLoaded) {
            this.id = id;
            this.title = title;
            this.itemCount = itemCount;
            this.privacyStatus = privacyStatus == null ? "" : privacyStatus;
            this.description = description == null ? "" : description;
            this.thumbnailUrl = thumbnailUrl == null ? "" : thumbnailUrl;
            this.channelId = channelId == null ? "" : channelId;
            this.channelTitle = channelTitle == null ? "YouTube channel" : channelTitle;
            this.metadataLoaded = metadataLoaded;
        }
    }

    static final class Video {
        final String id;
        final String title;
        final String channel;
        final String thumbnailUrl;
        final long publishedAtMs;
        final String playlistItemId;
        final String channelId;
        final String description;
        final String duration;
        final long viewCount;
        final long likeCount;
        final long commentCount;
        final String categoryId;
        final boolean metadataLoaded;

        Video(String id, String title, String channel, String thumbnailUrl) {
            this(id, title, channel, thumbnailUrl, 0L, "");
        }

        Video(String id, String title, String channel, String thumbnailUrl, long publishedAtMs) {
            this(id, title, channel, thumbnailUrl, publishedAtMs, "");
        }

        Video(String id, String title, String channel, String thumbnailUrl,
              long publishedAtMs, String playlistItemId) {
            this(id, title, channel, thumbnailUrl, publishedAtMs, playlistItemId,
                    "", "", "", 0L, 0L, 0L, "", false);
        }

        Video(String id, String title, String channel, String thumbnailUrl,
              long publishedAtMs, String playlistItemId, String channelId, String description,
              String duration, long viewCount, long likeCount, long commentCount,
              String categoryId, boolean metadataLoaded) {
            this.id = id;
            this.title = title == null ? "Untitled video" : title;
            this.channel = channel == null ? "YouTube channel" : channel;
            this.thumbnailUrl = thumbnailUrl == null ? "" : thumbnailUrl;
            this.publishedAtMs = publishedAtMs;
            this.playlistItemId = playlistItemId == null ? "" : playlistItemId;
            this.channelId = channelId == null ? "" : channelId;
            this.description = description == null ? "" : description;
            this.duration = duration == null ? "" : duration;
            this.viewCount = viewCount;
            this.likeCount = likeCount;
            this.commentCount = commentCount;
            this.categoryId = categoryId == null ? "" : categoryId;
            this.metadataLoaded = metadataLoaded;
        }
    }

    static final class Channel {
        final String id;
        final String title;
        final String description;
        final String thumbnailUrl;
        final String customUrl;
        final String subscriberCount;
        final String videoCount;
        final String viewCount;
        final long publishedAtMs;
        String subscriptionId;
        final boolean metadataLoaded;
        boolean subscriptionStatusKnown;

        Channel(String id, String title, String description) {
            this(id, title, description, "", "", "", "", "", 0L, "", false, false);
        }

        Channel(String id, String title, String description, String thumbnailUrl,
                String customUrl, String subscriberCount, String videoCount, String viewCount,
                long publishedAtMs, String subscriptionId, boolean metadataLoaded) {
            this(id, title, description, thumbnailUrl, customUrl, subscriberCount, videoCount,
                    viewCount, publishedAtMs, subscriptionId, metadataLoaded, false);
        }

        Channel(String id, String title, String description, String thumbnailUrl,
                String customUrl, String subscriberCount, String videoCount, String viewCount,
                long publishedAtMs, String subscriptionId, boolean metadataLoaded,
                boolean subscriptionStatusKnown) {
            this.id = id == null ? "" : id;
            this.title = title == null ? "YouTube channel" : title;
            this.description = description == null ? "" : description;
            this.thumbnailUrl = thumbnailUrl == null ? "" : thumbnailUrl;
            this.customUrl = customUrl == null ? "" : customUrl;
            this.subscriberCount = subscriberCount == null ? "" : subscriberCount;
            this.videoCount = videoCount == null ? "" : videoCount;
            this.viewCount = viewCount == null ? "" : viewCount;
            this.publishedAtMs = publishedAtMs;
            this.subscriptionId = subscriptionId == null ? "" : subscriptionId;
            this.metadataLoaded = metadataLoaded;
            this.subscriptionStatusKnown = subscriptionStatusKnown;
        }
    }
}
