package com.patrickbuhagiar.youtv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Persists public subscription-feed metadata locally so Home can open without refetching. */
final class SubscriptionFeedStore {
    static final long CACHE_TTL_MS = 15 * 60 * 1000L;

    private static final String FILE = "youtv_subscription_feed";
    private static final String VIDEOS = "videos";
    private static final String NEXT_PAGE_TOKEN = "next_page_token";
    private static final String LAST_UPDATED_MS = "last_updated_ms";

    private SubscriptionFeedStore() { }

    static Cache load(Context context) {
        SharedPreferences preferences = preferences(context);
        String json = preferences.getString(VIDEOS, "");
        if (json.isEmpty()) return null;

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
                        item.optLong("published_at_ms", 0L)));
            }
            return new Cache(videos,
                    preferences.getString(NEXT_PAGE_TOKEN, ""),
                    preferences.getLong(LAST_UPDATED_MS, 0L));
        } catch (JSONException exception) {
            return null;
        }
    }

    static void save(Context context, List<YouTubeApi.Video> videos,
                     String nextPageToken, long lastUpdatedMs) {
        JSONArray items = new JSONArray();
        try {
            for (YouTubeApi.Video video : videos) {
                JSONObject item = new JSONObject();
                item.put("id", safe(video.id));
                item.put("title", safe(video.title));
                item.put("channel", safe(video.channel));
                item.put("thumbnail_url", safe(video.thumbnailUrl));
                item.put("published_at_ms", video.publishedAtMs);
                items.put(item);
            }
        } catch (JSONException exception) {
            return;
        }

        preferences(context).edit()
                .putString(VIDEOS, items.toString())
                .putString(NEXT_PAGE_TOKEN, safe(nextPageToken))
                .putLong(LAST_UPDATED_MS, lastUpdatedMs)
                .apply();
    }

    static void clear(Context context) {
        preferences(context).edit().clear().apply();
    }

    static boolean isFresh(Cache cache, long nowMs) {
        return cache != null && isFresh(cache.lastUpdatedMs, nowMs);
    }

    static boolean isFresh(long lastUpdatedMs, long nowMs) {
        return lastUpdatedMs > 0L && nowMs >= lastUpdatedMs
                && nowMs - lastUpdatedMs < CACHE_TTL_MS;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    static final class Cache {
        final List<YouTubeApi.Video> videos;
        final String nextPageToken;
        final long lastUpdatedMs;

        Cache(List<YouTubeApi.Video> videos, String nextPageToken, long lastUpdatedMs) {
            this.videos = videos;
            this.nextPageToken = nextPageToken == null ? "" : nextPageToken;
            this.lastUpdatedMs = lastUpdatedMs;
        }
    }
}
