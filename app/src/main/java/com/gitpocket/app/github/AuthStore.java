package com.gitpocket.app.github;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.gitpocket.app.core.CrashLog;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Persists the GitHub session. The access token is encrypted with an AES-256-GCM key
 * held in the Android Keystore (never exportable, never written in plain text).
 * Only non-secret profile fields (login, name, avatar URL) are stored as plain prefs.
 */
public final class AuthStore {
    private static final String PREFS = "gitpocket_auth";
    private static final String KEY_TOKEN = "token_enc";
    private static final String KEY_LOGIN = "login";
    private static final String KEY_NAME = "name";
    private static final String KEY_AVATAR = "avatar";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "gitpocket_github_token";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;

    private AuthStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Fast check that never touches the Keystore; safe on the main thread. */
    public static boolean hasSession(Context context) {
        SharedPreferences sp = prefs(context);
        String enc = sp.getString(KEY_TOKEN, "");
        String login = sp.getString(KEY_LOGIN, "");
        return enc != null && !enc.isEmpty() && login != null && !login.isEmpty();
    }

    public static String getLogin(Context context) {
        return prefs(context).getString(KEY_LOGIN, "");
    }

    public static String getName(Context context) {
        return prefs(context).getString(KEY_NAME, "");
    }

    public static String getAvatarUrl(Context context) {
        return prefs(context).getString(KEY_AVATAR, "");
    }

    /**
     * Encrypts and saves the session. May perform Keystore I/O; call from a background thread.
     *
     * @throws Exception if the Android Keystore is unavailable or encryption fails.
     */
    public static void saveSession(Context context, String token, GitHubClient.User user) throws Exception {
        if (token == null || token.trim().isEmpty()) {
            throw new IllegalArgumentException("Token 不能为空");
        }
        if (user == null || user.login == null || user.login.isEmpty()) {
            throw new IllegalArgumentException("用户信息不完整");
        }
        String encrypted = encrypt(token.trim());
        prefs(context).edit()
                .putString(KEY_TOKEN, encrypted)
                .putString(KEY_LOGIN, user.login)
                .putString(KEY_NAME, user.name == null ? "" : user.name)
                .putString(KEY_AVATAR, user.avatarUrl == null ? "" : user.avatarUrl)
                .apply();
    }

    /** Refreshes non-secret profile fields without touching the encrypted token. */
    public static void updateProfile(Context context, GitHubClient.User user) {
        if (context == null || user == null) {
            return;
        }
        prefs(context).edit()
                .putString(KEY_LOGIN, user.login == null ? "" : user.login)
                .putString(KEY_NAME, user.name == null ? "" : user.name)
                .putString(KEY_AVATAR, user.avatarUrl == null ? "" : user.avatarUrl)
                .apply();
    }

    /** Decrypts the token. May perform Keystore I/O; call from a background thread. Returns null if unavailable. */
    public static String getToken(Context context) {
        String encrypted = prefs(context).getString(KEY_TOKEN, "");
        if (encrypted == null || encrypted.isEmpty()) {
            return null;
        }
        try {
            return decrypt(encrypted);
        } catch (Throwable t) {
            CrashLog.mark(context, "auth: token decrypt failed " + t.getClass().getSimpleName());
            // Corrupted or key-invalidated ciphertext cannot be recovered; force a fresh login.
            prefs(context).edit().remove(KEY_TOKEN).apply();
            return null;
        }
    }

    public static void clear(Context context) {
        prefs(context).edit().clear().apply();
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(ALIAS)) {
            KeyStore.Entry entry = keyStore.getEntry(ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private static String encrypt(String plain) throws Exception {
        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(plain.getBytes("UTF-8"));
        byte[] combined = new byte[IV_LENGTH + ciphertext.length];
        System.arraycopy(iv, 0, combined, 0, Math.min(iv.length, IV_LENGTH));
        System.arraycopy(ciphertext, 0, combined, IV_LENGTH, ciphertext.length);
        return Base64.encodeToString(combined, Base64.NO_WRAP);
    }

    private static String decrypt(String encoded) throws Exception {
        byte[] combined = Base64.decode(encoded, Base64.NO_WRAP);
        if (combined.length <= IV_LENGTH) {
            throw new IllegalArgumentException("Invalid token payload");
        }
        byte[] iv = new byte[IV_LENGTH];
        System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
        byte[] ciphertext = new byte[combined.length - IV_LENGTH];
        System.arraycopy(combined, IV_LENGTH, ciphertext, 0, ciphertext.length);
        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ciphertext), "UTF-8");
    }
}