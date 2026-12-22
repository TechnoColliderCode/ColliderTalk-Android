package com.technocollider.collidertalk;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * Saves the user settings on the device.
 * Key names match the ColliderTalk desktop settings.json file.
 */
public class SettingsStore {

    public String displayName = "ColliderTalk";
    public boolean autoJoinChannel = true;
    public boolean reconnect = true;
    public boolean micEnabled = true;
    public boolean deafen = false;
    public int outputVolume = 100;              // 0..100 percent
    public float inputGain = 1.0f;              // 0.0..2.0
    public boolean voiceActivation = false;
    public float voiceActivationLevel = 0.52f;  // 0.0..1.0
    public boolean echoCancellation = true;
    public boolean agc = true;
    public boolean denoise = true;
    /** Per-user mute list: "host:port::username" (lower case) to muted. */
    public final Map<String, Boolean> mutedVoice = new HashMap<>();
    public final Map<String, Boolean> mutedMedia = new HashMap<>();

    private static final String PREFS = "collidertalk_settings";
    private static final String KEY = "settings";
    private final SharedPreferences prefs;

    public SettingsStore(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public void load() {
        try {
            applyJson(new JSONObject(prefs.getString(KEY, "{}")));
        } catch (Exception ignored) {
        }
    }

    public void save() {
        JSONObject o = new JSONObject();
        try {
            o.put("display_name", displayName);
            o.put("auto_join_channel", autoJoinChannel);
            o.put("reconnect", reconnect);
            o.put("mic_enabled", micEnabled);
            o.put("deafen", deafen);
            o.put("output_volume", outputVolume);
            o.put("input_gain", (double) inputGain);
            o.put("voice_activation", voiceActivation);
            o.put("voice_activation_level", (double) voiceActivationLevel);
            o.put("echo_cancellation", echoCancellation);
            o.put("agc", agc);
            o.put("denoise", denoise);
            JSONObject ua = new JSONObject();
            for (Map.Entry<String, Boolean> e : mutedVoice.entrySet()) {
                JSONObject u = new JSONObject();
                u.put("muted_voice", e.getValue());
                Boolean m = mutedMedia.get(e.getKey());
                if (m != null) {
                    u.put("muted_media", m);
                }
                ua.put(e.getKey(), u);
            }
            for (Map.Entry<String, Boolean> e : mutedMedia.entrySet()) {
                if (!mutedVoice.containsKey(e.getKey())) {
                    JSONObject u = new JSONObject();
                    u.put("muted_media", e.getValue());
                    ua.put(e.getKey(), u);
                }
            }
            o.put("user_audio", ua);
        } catch (Exception ignored) {
        }
        prefs.edit().putString(KEY, o.toString()).apply();
    }

    /** Reads keys with the same names as the desktop client's settings.json file. */
    public void applyJson(JSONObject o) {
        if (o == null) {
            return;
        }
        if (o.has("display_name")) {
            String n = o.optString("display_name", "").trim();
            if (!n.isEmpty()) {
                displayName = n;
            }
        }
        autoJoinChannel = o.optBoolean("auto_join_channel", autoJoinChannel);
        reconnect = o.optBoolean("reconnect", reconnect);
        micEnabled = o.optBoolean("mic_enabled", micEnabled);
        deafen = o.optBoolean("deafen", deafen);
        outputVolume = clampInt(o.optInt("output_volume", outputVolume), 0, 100);
        inputGain = clampFloat((float) o.optDouble("input_gain", inputGain), 0f, 2f);
        voiceActivation = o.optBoolean("voice_activation", voiceActivation);
        voiceActivationLevel = clampFloat(
                (float) o.optDouble("voice_activation_level", voiceActivationLevel), 0f, 1f);
        echoCancellation = o.optBoolean("echo_cancellation", echoCancellation);
        agc = o.optBoolean("agc", agc);
        denoise = o.optBoolean("denoise", denoise);

        JSONObject ua = o.optJSONObject("user_audio");
        if (ua != null) {
            Iterator<String> it = ua.keys();
            while (it.hasNext()) {
                String orig = it.next();
                JSONObject u = ua.optJSONObject(orig);
                if (u == null) {
                    continue;
                }
                String key = orig.toLowerCase(Locale.ROOT);
                if (u.has("muted_voice")) {
                    mutedVoice.put(key, u.optBoolean("muted_voice", false));
                }
                if (u.has("muted_media")) {
                    mutedMedia.put(key, u.optBoolean("muted_media", false));
                }
            }
        }
    }

    private static String userKey(String host, int port, String username) {
        return (host == null ? "" : host.trim()).toLowerCase(Locale.ROOT) + ":" + port + "::"
                + (username == null ? "" : username.trim()).toLowerCase(Locale.ROOT);
    }

    public boolean isVoiceMuted(String host, int port, String username) {
        return Boolean.TRUE.equals(mutedVoice.get(userKey(host, port, username)));
    }

    public boolean isMediaMuted(String host, int port, String username) {
        return Boolean.TRUE.equals(mutedMedia.get(userKey(host, port, username)));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
