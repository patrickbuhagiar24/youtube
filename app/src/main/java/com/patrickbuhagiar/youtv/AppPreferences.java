package com.patrickbuhagiar.youtv;

import android.content.Context;
import android.content.SharedPreferences;

/** Local, per-device credentials. Restrict the YouTube Data API key to its API in Google Cloud. */
final class AppPreferences {
    private static final String FILE = "youtv_settings";
    private static final String API_KEY = "youtube_api_key";
    private static final String CLIENT_ID = "google_oauth_client_id";
    private static final String CLIENT_SECRET = "google_oauth_client_secret";
    private static final String PLAYLIST_SCOPE_GRANTED = "youtube_playlist_scope_granted";
    private static final String PLAYLIST_SCOPE_CLIENT_ID = "youtube_playlist_scope_client_id";

    private AppPreferences() { }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static String apiKey(Context context) {
        return prefs(context).getString(API_KEY, "").trim();
    }

    static String clientId(Context context) {
        return prefs(context).getString(CLIENT_ID, "").trim();
    }

    static String clientSecret(Context context) {
        return prefs(context).getString(CLIENT_SECRET, "").trim();
    }

    static boolean saveCredentials(Context context, String apiKey, String clientId,
                                   String clientSecret) {
        return prefs(context).edit()
                .putString(API_KEY, apiKey == null ? "" : apiKey.trim())
                .putString(CLIENT_ID, clientId == null ? "" : clientId.trim())
                .putString(CLIENT_SECRET, clientSecret == null ? "" : clientSecret.trim())
                .commit();
    }

    static boolean playlistScopeGranted(Context context) {
        SharedPreferences preferences = prefs(context);
        return preferences.getBoolean(PLAYLIST_SCOPE_GRANTED, false)
                && preferences.getString(PLAYLIST_SCOPE_CLIENT_ID, "").equals(clientId(context));
    }

    static void setPlaylistScopeGranted(Context context, boolean granted) {
        SharedPreferences.Editor editor = prefs(context).edit()
                .putBoolean(PLAYLIST_SCOPE_GRANTED, granted);
        if (granted) editor.putString(PLAYLIST_SCOPE_CLIENT_ID, clientId(context));
        else editor.remove(PLAYLIST_SCOPE_CLIENT_ID);
        editor.apply();
    }
}
