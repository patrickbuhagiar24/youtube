package com.patrickbuhagiar.youtv;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** OAuth 2.0 device authorization flow for a TV / limited-input Android device. */
final class GoogleOAuth {
    private static final String TAG = "YoutvOAuth";
    private static final String DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    static final String SCOPE_YOUTUBE_READONLY = "https://www.googleapis.com/auth/youtube.readonly";
    static final String SCOPE_YOUTUBE_WRITE =
            "https://www.googleapis.com/auth/youtube.force-ssl";

    private GoogleOAuth() { }

    static DeviceCode requestDeviceCode(String clientId) throws IOException, JSONException {
        return requestDeviceCode(clientId, false);
    }

    static DeviceCode requestDeviceCode(String clientId, boolean writeAccess)
            throws IOException, JSONException {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("client_id", clientId);
        values.put("scope", writeAccess
                ? SCOPE_YOUTUBE_WRITE : SCOPE_YOUTUBE_READONLY);
        JSONObject response;
        try {
            response = postForm(DEVICE_CODE_URL, values);
        } catch (OAuthException exception) {
            if (writeAccess && "invalid_scope".equals(exception.error)) {
                throw new IOException("Google rejected the YouTube write scope before issuing a device code. "
                        + "In the Google Cloud project that owns this imported TV / limited-input OAuth client, "
                        + "confirm YouTube Data API v3 is enabled and youtube.force-ssl is listed under OAuth "
                        + "Data Access. If it is already listed, Google is rejecting this scope for the current "
                        + "device-flow client; no write authorization was issued. Google said: "
                        + exception.getMessage());
            }
            throw exception;
        }
        String deviceCode = response.optString("device_code", "");
        String userCode = response.optString("user_code", "");
        String verificationUrl = response.optString("verification_url",
                response.optString("verification_uri", "https://www.google.com/device"));
        if (deviceCode.isEmpty() || userCode.isEmpty()) {
            throw new IOException("Google did not return a device sign-in code.");
        }
        return new DeviceCode(deviceCode, userCode, verificationUrl,
                response.optInt("expires_in", 900), Math.max(5, response.optInt("interval", 5)));
    }

    static Token waitForToken(String clientId, String clientSecret, DeviceCode deviceCode,
                              AtomicBoolean cancelled) throws Exception {
        String checkedClientSecret = requireClientSecret(clientSecret);
        long expiresAt = System.currentTimeMillis() + deviceCode.expiresInSeconds * 1000L;
        int intervalSeconds = deviceCode.intervalSeconds;
        while (System.currentTimeMillis() < expiresAt) {
            if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Sign-in cancelled.");
            }
            Thread.sleep(intervalSeconds * 1000L);
            if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Sign-in cancelled.");
            }

            Map<String, String> values = new LinkedHashMap<>();
            values.put("client_id", clientId);
            values.put("client_secret", checkedClientSecret);
            values.put("device_code", deviceCode.deviceCode);
            values.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
            try {
                JSONObject response = postForm(TOKEN_URL, values);
                String accessToken = response.optString("access_token", "");
                if (accessToken.isEmpty()) throw new IOException("Google returned no access token.");
                int expiresIn = response.optInt("expires_in", 3600);
                return new Token(accessToken, response.optString("refresh_token", ""),
                        System.currentTimeMillis() + expiresIn * 1000L);
            } catch (OAuthException exception) {
                if ("authorization_pending".equals(exception.error)) continue;
                if ("slow_down".equals(exception.error)) {
                    intervalSeconds += 5;
                    continue;
                }
                if ("access_denied".equals(exception.error)) {
                    throw new IOException("Google sign-in was denied.");
                }
                if ("expired_token".equals(exception.error)) {
                    throw new IOException("The sign-in code expired. Please try again.");
                }
                throw exception;
            }
        }
        throw new IOException("The sign-in code expired. Please try again.");
    }

    static Token refresh(String clientId, String clientSecret, String refreshToken)
            throws IOException, JSONException {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("client_id", clientId);
        values.put("client_secret", requireClientSecret(clientSecret));
        values.put("refresh_token", refreshToken);
        values.put("grant_type", "refresh_token");
        JSONObject response = postForm(TOKEN_URL, values);
        String accessToken = response.optString("access_token", "");
        if (accessToken.isEmpty()) throw new IOException("Google returned no refreshed access token.");
        return new Token(accessToken,
                response.optString("refresh_token", refreshToken),
                System.currentTimeMillis() + response.optInt("expires_in", 3600) * 1000L);
    }

    static String freshAccessToken(android.content.Context context, String clientId) throws Exception {
        Token token = TokenStore.load(context);
        if (token == null) throw new IOException("Connect a Google account first.");
        if (!token.accessToken.isEmpty() && token.expiresAtMs > System.currentTimeMillis() + 60_000L) {
            return token.accessToken;
        }
        if (token.refreshToken.isEmpty()) {
            throw new IOException("Your Google sign-in expired. Please connect the account again.");
        }
        token = refresh(clientId, AppPreferences.clientSecret(context), token.refreshToken);
        TokenStore.save(context, token);
        return token.accessToken;
    }

    private static String requireClientSecret(String clientSecret) throws IOException {
        String value = clientSecret == null ? "" : clientSecret.trim();
        if (value.isEmpty()) {
            throw new IOException("Re-import the Google OAuth credentials JSON including client_secret.");
        }
        return value;
    }

    private static JSONObject postForm(String address, Map<String, String> values)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        byte[] body = encodeForm(values).getBytes(StandardCharsets.UTF_8);
        try {
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            String responseBody = readBody(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            JSONObject json = responseBody.isEmpty() ? new JSONObject() : new JSONObject(responseBody);
            if (status >= 400) {
                String error = json.optString("error", "oauth_error");
                String description = json.optString("error_description", "Google sign-in request failed.");
                throw new OAuthException(error, description);
            }
            return json;
        } finally {
            java.util.Arrays.fill(body, (byte) 0);
            connection.disconnect();
        }
    }

    private static String encodeForm(Map<String, String> values) throws IOException {
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (result.length() > 0) result.append('&');
            result.append(URLEncoder.encode(entry.getKey(), "UTF-8"));
            result.append('=');
            result.append(URLEncoder.encode(entry.getValue(), "UTF-8"));
        }
        return result.toString();
    }

    private static String readBody(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static final class DeviceCode {
        final String deviceCode;
        final String userCode;
        final String verificationUrl;
        final int expiresInSeconds;
        final int intervalSeconds;

        DeviceCode(String deviceCode, String userCode, String verificationUrl,
                   int expiresInSeconds, int intervalSeconds) {
            this.deviceCode = deviceCode;
            this.userCode = userCode;
            this.verificationUrl = verificationUrl;
            this.expiresInSeconds = expiresInSeconds;
            this.intervalSeconds = intervalSeconds;
        }
    }

    static final class Token {
        final String accessToken;
        final String refreshToken;
        final long expiresAtMs;

        Token(String accessToken, String refreshToken, long expiresAtMs) {
            this.accessToken = accessToken == null ? "" : accessToken;
            this.refreshToken = refreshToken == null ? "" : refreshToken;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class OAuthException extends IOException {
        final String error;

        OAuthException(String error, String description) {
            super(description);
            this.error = error;
            // Intentionally do not log request bodies, codes, or tokens.
            Log.w(TAG, "OAuth request returned " + error);
        }
    }
}
