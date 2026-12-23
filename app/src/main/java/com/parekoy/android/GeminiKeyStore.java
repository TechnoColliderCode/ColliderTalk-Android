package com.parekoy.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.parekoy.bot.ParekoyBot;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 1.8: the owner's Google AI (Gemini) API key, one for the whole app. It's encrypted with a key
 * that stays inside the phone's Android Keystore (AES-GCM), and saved in the app's private
 * settings. If a phone's keystore doesn't work, it's kept in the private settings only. Never
 * logged.
 */
final class GeminiKeyStore {
    private GeminiKeyStore() { }

    private static final String ALIAS = "parekoy_gemini_key";

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("parekoy_gemini", Context.MODE_PRIVATE);
    }

    static String load(Context c) {
        SharedPreferences p = prefs(c);
        String enc = p.getString("enc", "");
        if (!enc.isEmpty()) {
            try {
                byte[] all = Base64.decode(enc, Base64.NO_WRAP);
                Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
                ci.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, all, 0, 12));
                return new String(ci.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
            } catch (Throwable e) {
                return "";
            }
        }
        return p.getString("plain", "");
    }

    static void save(Context c, String key) {
        key = key == null ? "" : key.trim();
        SharedPreferences.Editor ed = prefs(c).edit().remove("enc").remove("plain");
        if (!key.isEmpty()) {
            try {
                Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
                ci.init(Cipher.ENCRYPT_MODE, secret());
                byte[] iv = ci.getIV();
                byte[] ct = ci.doFinal(key.getBytes(StandardCharsets.UTF_8));
                byte[] all = new byte[iv.length + ct.length];
                System.arraycopy(iv, 0, all, 0, iv.length);
                System.arraycopy(ct, 0, all, iv.length, ct.length);
                ed.putString("enc", Base64.encodeToString(all, Base64.NO_WRAP));
            } catch (Throwable e) {
                ed.putString("plain", key);
            }
        }
        ed.apply();
        ParekoyBot.setGeminiKey(key);
    }

    static String voice(Context c) { return prefs(c).getString("voice", "Puck"); }
    static void saveVoice(Context c, String voice) { if(voice!=null && voice.matches("[A-Za-z0-9_-]{1,32}")) { prefs(c).edit().putString("voice",voice).apply(); ParekoyBot.setGeminiVoice(voice); } }

    /** At app start: the bots get the saved key. */
    static void apply(Context c) {
        try { ParekoyBot.setGeminiKey(load(c)); ParekoyBot.setGeminiVoice(voice(c)); } catch (Throwable ignored) { }
    }

    private static SecretKey secret() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }
}
