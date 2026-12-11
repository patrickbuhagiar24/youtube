package com.patrickbuhagiar.youtv;

import android.content.Context;
import android.content.SharedPreferences;

/** Local, per-device configuration. The API key is a project identifier, not a user secret. */
final class AppPreferences {
    private static final String FILE = "youtv_settings";
    private static final String API_KEY = "youtube_api_key";
    private static final String CLIENT_ID = "google_oauth_client_id";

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

    static boolean save(Context context, String apiKey, String clientId) {
        return prefs(context).edit()
                .putString(API_KEY, apiKey == null ? "" : apiKey.trim())
                .putString(CLIENT_ID, clientId == null ? "" : clientId.trim())
                .commit();
    }

    static boolean saveClientId(Context context, String clientId) {
        return prefs(context).edit()
                .putString(CLIENT_ID, clientId == null ? "" : clientId.trim())
                .commit();
    }
}
