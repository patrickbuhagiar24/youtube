package com.patrickbuhagiar.youtv;

import android.content.ContentResolver;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Reads the API key and OAuth client credentials from a combined JSON file. */
final class OAuthClientConfig {
    private static final int MAX_FILE_BYTES = 256 * 1024;

    private OAuthClientConfig() { }

    static final class Credentials {
        final String apiKey;
        final String clientId;
        final String clientSecret;

        private Credentials(String apiKey, String clientId, String clientSecret) {
            this.apiKey = apiKey;
            this.clientId = clientId;
            this.clientSecret = clientSecret;
        }
    }

    static Credentials readCredentials(ContentResolver resolver, Uri uri) throws IOException {
        if (uri == null) throw new IOException("No file was selected.");

        InputStream stream = resolver.openInputStream(uri);
        if (stream == null) throw new IOException("Could not read the selected file.");

        byte[] contents;
        try (InputStream input = stream) {
            contents = readLimited(input);
        }

        try {
            String jsonText = new String(contents, StandardCharsets.UTF_8);
            if (!jsonText.isEmpty() && jsonText.charAt(0) == '\uFEFF') {
                jsonText = jsonText.substring(1);
            }

            JSONObject root;
            try {
                root = new JSONObject(jsonText);
            } catch (JSONException exception) {
                throw new IOException("The selected file is not valid combined credentials JSON.", exception);
            }

            String clientId = findClientId(root);
            if (clientId == null) {
                throw new IOException("No OAuth client ID was found. Add a top-level \"client_id\" from your Google Cloud TV OAuth client.");
            }

            String clientSecret = findClientSecret(root);
            if (clientSecret == null) {
                throw new IOException("No OAuth client secret was found. Include \"client_secret\" from the same TV OAuth client as the client ID.");
            }

            String apiKey = findApiKey(root);
            if (apiKey == null) {
                throw new IOException("No YouTube Data API key was found. Add a top-level \"youtube_api_key\" field to the OAuth client JSON.");
            }

            return new Credentials(apiKey, clientId, clientSecret);
        } finally {
            java.util.Arrays.fill(contents, (byte) 0);
        }
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > MAX_FILE_BYTES) {
                throw new IOException("Combined credentials JSON must be 256 KB or smaller.");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String findClientId(JSONObject root) {
        String clientId = validString(root, "client_id");
        if (clientId != null) return clientId;

        JSONObject installed = root.optJSONObject("installed");
        if (installed != null) {
            clientId = validString(installed, "client_id");
            if (clientId != null) return clientId;
        }

        JSONObject web = root.optJSONObject("web");
        if (web != null) {
            clientId = validString(web, "client_id");
        }
        return clientId;
    }

    private static String findClientSecret(JSONObject root) {
        String clientSecret = validString(root, "client_secret");
        if (clientSecret != null) return clientSecret;

        JSONObject installed = root.optJSONObject("installed");
        if (installed != null) {
            clientSecret = validString(installed, "client_secret");
            if (clientSecret != null) return clientSecret;
        }

        JSONObject web = root.optJSONObject("web");
        if (web != null) {
            clientSecret = validString(web, "client_secret");
        }
        return clientSecret;
    }

    private static String findApiKey(JSONObject root) {
        String apiKey = validString(root, "youtube_api_key");
        if (apiKey == null) apiKey = validString(root, "api_key");
        return apiKey;
    }

    private static String validString(JSONObject object, String key) {
        Object value = object.opt(key);
        if (!(value instanceof String)) return null;

        String text = ((String) value).trim();
        if (text.isEmpty() || text.length() > 512) return null;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (Character.isWhitespace(character) || Character.isISOControl(character)) return null;
        }
        return text;
    }
}
