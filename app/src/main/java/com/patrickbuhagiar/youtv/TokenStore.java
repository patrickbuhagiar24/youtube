package com.patrickbuhagiar.youtv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Stores OAuth tokens encrypted with an AES key held by Android Keystore. */
final class TokenStore {
    private static final String PREFS = "youtv_oauth_tokens";
    private static final String VALUE = "encrypted_tokens_v1";
    private static final String KEY_ALIAS = "com.patrickbuhagiar.youtv.oauth.v1";
    private static final int GCM_TAG_BITS = 128;

    private TokenStore() { }

    static void save(Context context, GoogleOAuth.Token token)
            throws GeneralSecurityException, JSONException {
        JSONObject json = new JSONObject()
                .put("access_token", token.accessToken)
                .put("refresh_token", token.refreshToken == null ? "" : token.refreshToken)
                .put("expires_at_ms", token.expiresAtMs);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(json.toString().getBytes(StandardCharsets.UTF_8));
        String packed = Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
        prefs(context).edit().putString(VALUE, packed).commit();
        Arrays.fill(encrypted, (byte) 0);
    }

    static GoogleOAuth.Token load(Context context)
            throws GeneralSecurityException, JSONException {
        String packed = prefs(context).getString(VALUE, null);
        if (packed == null || packed.isEmpty()) return null;

        int separator = packed.indexOf(':');
        if (separator < 1 || separator == packed.length() - 1) {
            clear(context);
            throw new GeneralSecurityException("Saved sign-in data is invalid. Please sign in again.");
        }

        byte[] iv = Base64.decode(packed.substring(0, separator), Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(packed.substring(separator + 1), Base64.NO_WRAP);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            JSONObject json = new JSONObject(new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8));
            return new GoogleOAuth.Token(
                    json.optString("access_token", ""),
                    json.optString("refresh_token", ""),
                    json.optLong("expires_at_ms", 0L));
        } catch (GeneralSecurityException | JSONException exception) {
            clear(context);
            throw exception;
        } finally {
            Arrays.fill(iv, (byte) 0);
            Arrays.fill(encrypted, (byte) 0);
        }
    }

    static boolean hasToken(Context context) {
        try {
            GoogleOAuth.Token token = load(context);
            return token != null && (!token.refreshToken.isEmpty()
                    || (!token.accessToken.isEmpty() && token.expiresAtMs > System.currentTimeMillis()));
        } catch (Exception ignored) {
            return false;
        }
    }

    static void clear(Context context) {
        prefs(context).edit().remove(VALUE).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey getOrCreateKey() throws GeneralSecurityException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        try {
            keyStore.load(null);
            if (keyStore.containsAlias(KEY_ALIAS)) {
                return (SecretKey) keyStore.getKey(KEY_ALIAS, null);
            }
            KeyGenerator generator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build());
            return generator.generateKey();
        } catch (java.io.IOException exception) {
            throw new GeneralSecurityException("Android Keystore is unavailable.", exception);
        }
    }
}
