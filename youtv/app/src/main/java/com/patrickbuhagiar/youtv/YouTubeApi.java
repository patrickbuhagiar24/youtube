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
import java.util.ArrayList;
import java.util.List;

/** Small, dependency-free client for the YouTube Data API v3. */
final class YouTubeApi {
    private static final String API_ROOT = "https://www.googleapis.com/youtube/v3/";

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
                    thumbnail));
        }
        return results;
    }

    static List<Channel> subscriptions(String accessToken) throws IOException, JSONException {
        JSONObject response = get(API_ROOT + "subscriptions?part=snippet&mine=true&maxResults=20",
                accessToken);
        JSONArray items = response.optJSONArray("items");
        List<Channel> results = new ArrayList<>();
        if (items == null) return results;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            JSONObject snippet = item.optJSONObject("snippet");
            if (snippet == null) continue;
            JSONObject resource = snippet.optJSONObject("resourceId");
            String channelId = resource == null ? "" : resource.optString("channelId", "");
            results.add(new Channel(channelId,
                    snippet.optString("title", "YouTube channel"),
                    snippet.optString("description", "")));
        }
        return results;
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

    static final class Video {
        final String id;
        final String title;
        final String channel;
        final String thumbnailUrl;

        Video(String id, String title, String channel, String thumbnailUrl) {
            this.id = id;
            this.title = title;
            this.channel = channel;
            this.thumbnailUrl = thumbnailUrl;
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
