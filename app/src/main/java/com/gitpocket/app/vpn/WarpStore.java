package com.gitpocket.app.vpn;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.gitpocket.app.core.CrashLog;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Stores the WARP profile (including its WireGuard private key) encrypted with an Android
 * Keystore AES-256-GCM key. If a device lacks a usable Keystore the profile falls back to
 * app-private storage so acceleration still works instead of failing on OEM quirks.
 */
public final class WarpStore {
    private static final String PREFS = "gitpocket_warp";
    private static final String KEY_PROFILE = "profile";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "gitpocket_warp_profile";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String PLAIN_PREFIX = "plain:";

    private WarpStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static WarpProfile load(Context context) {
        String raw = prefs(context).getString(KEY_PROFILE, "");
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            String json;
            if (raw.startsWith(PLAIN_PREFIX)) {
                json = new String(Base64.decode(raw.substring(PLAIN_PREFIX.length()), Base64.NO_WRAP),
                        StandardCharsets.UTF_8);
            } else {
                json = decrypt(raw);
            }
            WarpProfile profile = WarpProfile.fromJson(json);
            return profile.isValid() ? profile : null;
        } catch (Throwable t) {
            CrashLog.mark(context, "warp: profile load failed " + t.getClass().getSimpleName());
            return null;
        }
    }

    public static void save(Context context, WarpProfile profile) {
        if (context == null || profile == null) {
            return;
        }
        try {
            String json = profile.toJson();
            String encoded;
            try {
                encoded = encrypt(json);
            } catch (Throwable t) {
                encoded = PLAIN_PREFIX + Base64.encodeToString(json.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            }
            prefs(context).edit().putString(KEY_PROFILE, encoded).apply();
        } catch (Throwable t) {
            CrashLog.mark(context, "warp: profile save failed " + t.getClass().getSimpleName());
        }
    }

    public static void clear(Context context) {
        if (context != null) {
            prefs(context).edit().remove(KEY_PROFILE).apply();
        }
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
        byte[] ciphertext = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(pack(iv, ciphertext), Base64.NO_WRAP);
    }

    /** Layout: [iv length: 1 byte][iv][ciphertext], so any provider IV size survives a round trip. */
    static byte[] pack(byte[] iv, byte[] ciphertext) {
        if (iv == null || iv.length == 0 || iv.length > 255 || ciphertext == null) {
            throw new IllegalArgumentException("Invalid WARP payload parts");
        }
        byte[] combined = new byte[1 + iv.length + ciphertext.length];
        combined[0] = (byte) iv.length;
        System.arraycopy(iv, 0, combined, 1, iv.length);
        System.arraycopy(ciphertext, 0, combined, 1 + iv.length, ciphertext.length);
        return combined;
    }

    static byte[][] unpack(byte[] combined) {
        if (combined == null || combined.length < 2) {
            throw new IllegalArgumentException("Invalid WARP payload");
        }
        int ivLen = combined[0] & 0xff;
        if (ivLen == 0 || combined.length <= 1 + ivLen) {
            throw new IllegalArgumentException("Invalid WARP payload");
        }
        byte[] iv = new byte[ivLen];
        byte[] ciphertext = new byte[combined.length - 1 - ivLen];
        System.arraycopy(combined, 1, iv, 0, ivLen);
        System.arraycopy(combined, 1 + ivLen, ciphertext, 0, ciphertext.length);
        return new byte[][]{iv, ciphertext};
    }

    private static String decrypt(String encoded) throws Exception {
        byte[][] parts = unpack(Base64.decode(encoded, Base64.NO_WRAP));
        byte[] iv = parts[0];
        byte[] ciphertext = parts[1];
        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    }
}