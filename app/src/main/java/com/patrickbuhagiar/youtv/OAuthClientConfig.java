package com.patrickbuhagiar.youtv;

import android.content.ContentResolver;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Reads only the public client ID from a Google OAuth client JSON file. */
final class OAuthClientConfig {
    private static final int MAX_FILE_BYTES = 256 * 1024;

    private OAuthClientConfig() { }

    static String readClientId(ContentResolver resolver, Uri uri) throws IOException {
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
                throw new IOException("The selected file is not valid OAuth client JSON.", exception);
            }

            String clientId = findClientId(root);
            if (clientId == null) {
                throw new IOException("No OAuth client ID was found. Select the JSON downloaded for your Google Cloud OAuth client.");
            }
            return clientId;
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
                throw new IOException("OAuth client JSON must be 256 KB or smaller.");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String findClientId(JSONObject root) {
        String clientId = validClientId(root.optString("client_id", ""));
        if (clientId != null) return clientId;

        JSONObject installed = root.optJSONObject("installed");
        if (installed != null) {
            clientId = validClientId(installed.optString("client_id", ""));
            if (clientId != null) return clientId;
        }

        JSONObject web = root.optJSONObject("web");
        if (web != null) {
            clientId = validClientId(web.optString("client_id", ""));
        }
        return clientId;
    }

    private static String validClientId(String value) {
        if (value == null) return null;
        String clientId = value.trim();
        if (clientId.isEmpty() || clientId.length() > 512) return null;
        for (int i = 0; i < clientId.length(); i++) {
            char character = clientId.charAt(i);
            if (Character.isWhitespace(character) || Character.isISOControl(character)) return null;
        }
        return clientId;
    }
}
