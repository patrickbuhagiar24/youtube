package com.patrickbuhagiar.youtv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Stores the user's Watch Later list on this device without additional Google scopes. */
final class WatchLaterStore {
    private static final String FILE = "youtv_watch_later";
    private static final String VIDEOS = "videos";

    private WatchLaterStore() { }

    static List<YouTubeApi.Video> load(Context context) {
        String json = preferences(context).getString(VIDEOS, "");
        if (json.isEmpty()) return new ArrayList<>();

        try {
            JSONArray items = new JSONArray(json);
            List<YouTubeApi.Video> videos = new ArrayList<>();
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                String id = item.optString("id", "");
                if (id.isEmpty()) continue;
                videos.add(new YouTubeApi.Video(id,
                        item.optString("title", "Untitled video"),
                        item.optString("channel", "YouTube channel"),
                        item.optString("thumbnail_url", ""),
                        item.optLong("published_at_ms", 0L), "",
                        item.optString("channel_id", ""), item.optString("description", ""),
                        item.optString("duration", ""), item.optLong("view_count", 0L),
                        item.optLong("like_count", 0L), item.optLong("comment_count", 0L),
                        item.optString("category_id", ""), item.optBoolean("metadata_loaded", false)));
            }
            return videos;
        } catch (JSONException exception) {
            return new ArrayList<>();
        }
    }

    static void save(Context context, List<YouTubeApi.Video> videos) {
        JSONArray items = new JSONArray();
        try {
            for (YouTubeApi.Video video : videos) {
                JSONObject item = new JSONObject();
                item.put("id", safe(video.id));
                item.put("title", safe(video.title));
                item.put("channel", safe(video.channel));
                item.put("thumbnail_url", safe(video.thumbnailUrl));
                item.put("published_at_ms", video.publishedAtMs);
                item.put("channel_id", safe(video.channelId));
                item.put("description", safe(video.description));
                item.put("duration", safe(video.duration));
                item.put("view_count", video.viewCount);
                item.put("like_count", video.likeCount);
                item.put("comment_count", video.commentCount);
                item.put("category_id", safe(video.categoryId));
                item.put("metadata_loaded", video.metadataLoaded);
                items.put(item);
            }
        } catch (JSONException exception) {
            return;
        }
        preferences(context).edit().putString(VIDEOS, items.toString()).apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
