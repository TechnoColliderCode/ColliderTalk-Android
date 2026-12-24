package com.technocollider.collidertalk;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Saves the user settings on the device.
 * Key names match the ColliderTalk desktop settings.json file, so the Windows
 * settings can be ported into the app without a conversion step.
 */
public class SettingsStore {

    /** Event keys used by the Windows Notifications page. */
    public static final String[] SOUND_EVENT_KEYS = {
            "channel_message", "private_message", "message_self", "login", "logout",
            "user_joined", "user_left", "connection_lost", "file_update",
            "file_transfer_complete", "question_mode", "voice_activation", "mute_all",
            "media_stream"
    };

    /** Voice effect keys (same list and order as the Windows Voice Effect box). */
    public static final String[] VOICE_EFFECT_KEYS = {
            "normal", "echo_reverb", "deep_voice", "chipmunk", "robot", "walkie_talkie",
            "megaphone", "monster", "alien", "underwater", "chorus", "telephone", "ghost",
            "whisper", "harmony", "vibrato", "flanger", "old_tape", "eight_bit", "titan",
            "cyber_droid", "crystal_fairy", "dark_choir", "space_comms", "glitch"
    };

    public static final String[] VOICE_EFFECT_LABELS = {
            "Normal", "Echo & Reverb", "Deep Voice", "Chipmunk", "Robot", "Walkie Talkie",
            "Megaphone", "Monster", "Alien", "Underwater", "Chorus", "Telephone", "Ghost",
            "Whisper", "Harmony", "Vibrato", "Flanger", "Old Tape", "8 Bit", "Titan",
            "Cyber Droid", "Crystal Fairy", "Dark Choir", "Space Comms", "Glitch"
    };

    /** Keyboard shortcut action keys used by the Windows Shortcuts page. */
    public static final String[] SHORTCUT_KEYS = {
            "go_home", "go_server", "go_settings", "toggle_stream",
            "toggle_voice_activation", "toggle_mic", "toggle_deafen", "open_dm",
            "focus_channels", "escape", "open_sound_schemes", "change_nickname",
            "change_status"
    };

    public static final String[] SHORTCUT_LABELS = {
            "Go to Home", "Go to Server", "Go to Settings", "Toggle Media Stream",
            "Toggle Voice Activation", "Toggle Microphone", "Toggle Deafen",
            "Open Direct Message", "Focus Channel List", "Close or Back",
            "Open Sound Schemes", "Open Change Nickname", "Open Change Status"
    };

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

    // Preferences (Profile Picture)
    public String profilePath = "";

    // Sound Configuration
    public int inputDevice = 0;                  // Android sound device ID, 0 = system default
    public int outputDevice = 0;                 // Android sound device ID, 0 = system default
    public String voiceEffect = "normal";
    public boolean voiceEchoEnabled = true;
    public boolean voiceReverbEnabled = true;
    public int voiceEchoLevel = 100;
    public int voiceReverbLevel = 100;
    public int voiceReverbRoomSize = 100;
    public boolean shareDesktopAudio = true;
    public int desktopAudioVolume = 100;
    public String language = "en";

    // Notifications
    public String soundScheme = "bundled";
    public boolean tts = false;
    public String ttsVoice = "";
    public boolean monitorDmNotifications = false;
    public boolean shareProfilePicture = false;
    public boolean avatarShareDefaultOn = true;
    public final Map<String, Boolean> soundEvents = defaultSoundEvents();
    public final Map<String, String> shortcuts = defaultShortcuts();

    // Change Status (Android remembers it so it is set again on the next login)
    public int statusMode = 0;                   // 0 Available, 1 Away, 2 Busy, 4 Question
    public String statusMessage = "";

    /** Per-user mute list: "host:port::username" (lower case) to muted. */
    public final Map<String, Boolean> mutedVoice = new HashMap<>();
    public final Map<String, Boolean> mutedMedia = new HashMap<>();

    /** All TeamTalk receive subscription bits (same as Windows SUBSCRIBE_ALL). */
    public static final int SUBSCRIBE_ALL = 0x1FF;

    /** Per-user subscription mask: "host:port::username" to Subscription bits. */
    public final Map<String, Integer> userSubscriptions = new HashMap<>();

    private static final String PREFS = "collidertalk_settings";
    private static final String KEY = "settings";
    private final SharedPreferences prefs;

    public SettingsStore(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    private static Map<String, Boolean> defaultSoundEvents() {
        Map<String, Boolean> m = new LinkedHashMap<>();
        m.put("user_joined", true);
        m.put("user_left", true);
        m.put("message", true);
        m.put("message_self", false);
        m.put("user_talk", false);
        m.put("user_updated", true);
        m.put("channel_message", true);
        m.put("private_message", true);
        m.put("login", true);
        m.put("logout", true);
        m.put("connection_lost", true);
        m.put("file_update", true);
        m.put("file_transfer_complete", true);
        m.put("question_mode", true);
        m.put("voice_activation", true);
        m.put("mute_all", true);
        m.put("media_stream", true);
        return m;
    }

    private static Map<String, String> defaultShortcuts() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("go_home", "Ctrl+1");
        m.put("go_server", "Ctrl+2");
        m.put("go_settings", "Ctrl+3");
        m.put("toggle_stream", "Ctrl+S");
        m.put("toggle_voice_activation", "Ctrl+Shift+A");
        m.put("toggle_mic", "Ctrl+M");
        m.put("toggle_deafen", "Ctrl+Shift+M");
        m.put("open_dm", "Ctrl+P");
        m.put("escape", "Escape");
        m.put("open_sound_schemes", "");
        m.put("change_nickname", "F5");
        m.put("change_status", "F6");
        m.put("focus_channels", "Ctrl+L");
        return m;
    }

    private static boolean defaultSoundEvent(String key) {
        Boolean b = defaultSoundEvents().get(key);
        return b != null && b;
    }

    public boolean soundEvent(String key) {
        Boolean b = soundEvents.get(key);
        return b != null && b;
    }

    public void setSoundEvent(String key, boolean value) {
        soundEvents.put(key, value);
    }

    public String shortcut(String key) {
        String s = shortcuts.get(key);
        return s == null ? "" : s;
    }

    public void setShortcut(String key, String value) {
        shortcuts.put(key, value == null ? "" : value);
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

            o.put("profile_path", profilePath == null ? "" : profilePath);

            o.put("android_input_device", inputDevice);
            o.put("android_output_device", outputDevice);
            o.put("voice_effect", voiceEffect);
            o.put("voice_echo_enabled", voiceEchoEnabled);
            o.put("voice_reverb_enabled", voiceReverbEnabled);
            o.put("voice_echo_level", voiceEchoLevel);
            o.put("voice_reverb_level", voiceReverbLevel);
            o.put("voice_reverb_room_size", voiceReverbRoomSize);
            o.put("share_desktop_audio", shareDesktopAudio);
            o.put("desktop_audio_volume", desktopAudioVolume);
            o.put("language", language);

            o.put("sound_scheme", soundScheme);
            o.put("tts", tts);
            o.put("tts_voice", ttsVoice);
            o.put("monitor_dm_notifications", monitorDmNotifications);
            o.put("share_profile_picture", shareProfilePicture);
            o.put("avatar_share_default_on", avatarShareDefaultOn);

            JSONObject se = new JSONObject();
            for (Map.Entry<String, Boolean> e : soundEvents.entrySet()) {
                se.put(e.getKey(), e.getValue());
            }
            o.put("sound_events", se);

            JSONObject sc = new JSONObject();
            for (Map.Entry<String, String> e : shortcuts.entrySet()) {
                sc.put(e.getKey(), e.getValue());
            }
            o.put("shortcuts", sc);

            o.put("android_status_mode", statusMode);
            o.put("android_status_message", statusMessage);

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
        try {
            JSONObject us = new JSONObject();
            for (Map.Entry<String, Integer> e : userSubscriptions.entrySet()) {
                us.put(e.getKey(), e.getValue());
            }
            o.put("user_subscriptions", us);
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

        if (o.has("profile_path")) {
            String p = o.optString("profile_path", "");
            if (p != null && !p.trim().isEmpty()) {
                profilePath = p;
            }
        }

        // The Windows input_device/output_device numbers are for Windows sound
        // hardware. Android uses its own sound device numbers.
        inputDevice = o.optInt("android_input_device", inputDevice);
        outputDevice = o.optInt("android_output_device", outputDevice);

        if (o.has("voice_effect")) {
            String fx = o.optString("voice_effect", voiceEffect);
            voiceEffect = isKnownEffect(fx) ? fx : "normal";
        }
        voiceEchoEnabled = o.optBoolean("voice_echo_enabled", voiceEchoEnabled);
        voiceReverbEnabled = o.optBoolean("voice_reverb_enabled", voiceReverbEnabled);
        voiceEchoLevel = clampInt(o.optInt("voice_echo_level", voiceEchoLevel), 0, 100);
        voiceReverbLevel = clampInt(o.optInt("voice_reverb_level", voiceReverbLevel), 0, 100);
        voiceReverbRoomSize = clampInt(o.optInt("voice_reverb_room_size", voiceReverbRoomSize), 0, 100);
        shareDesktopAudio = o.optBoolean("share_desktop_audio", shareDesktopAudio);
        desktopAudioVolume = clampInt(o.optInt("desktop_audio_volume", desktopAudioVolume), 0, 100);
        if (o.has("language")) {
            String lang = o.optString("language", language);
            if ("en".equals(lang) || "es".equals(lang)) {
                language = lang;
            }
        }

        if (o.has("sound_scheme")) {
            String scheme = o.optString("sound_scheme", soundScheme);
            if (scheme != null && !scheme.trim().isEmpty()) {
                soundScheme = scheme.trim();
            }
        }
        tts = o.optBoolean("tts", tts);
        if (o.has("tts_voice")) {
            ttsVoice = o.optString("tts_voice", ttsVoice);
        }
        monitorDmNotifications = o.optBoolean("monitor_dm_notifications", monitorDmNotifications);
        shareProfilePicture = o.optBoolean("share_profile_picture", shareProfilePicture);
        avatarShareDefaultOn = o.optBoolean("avatar_share_default_on", avatarShareDefaultOn);

        JSONObject se = o.optJSONObject("sound_events");
        if (se != null) {
            Iterator<String> it = se.keys();
            while (it.hasNext()) {
                String k = it.next();
                soundEvents.put(k, se.optBoolean(k, defaultSoundEvent(k)));
            }
        }

        JSONObject sc = o.optJSONObject("shortcuts");
        if (sc != null) {
            Iterator<String> it = sc.keys();
            while (it.hasNext()) {
                String k = it.next();
                shortcuts.put(k, sc.optString(k, ""));
            }
        }

        statusMode = o.optInt("android_status_mode", statusMode);
        if (statusMode != 0 && statusMode != 1 && statusMode != 2 && statusMode != 4) {
            statusMode = 0;
        }
        if (o.has("android_status_message")) {
            statusMessage = o.optString("android_status_message", statusMessage);
        }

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

        JSONObject us = o.optJSONObject("user_subscriptions");
        if (us != null) {
            Iterator<String> it = us.keys();
            while (it.hasNext()) {
                String orig = it.next();
                userSubscriptions.put(orig.toLowerCase(Locale.ROOT),
                        us.optInt(orig, SUBSCRIBE_ALL) & SUBSCRIBE_ALL);
            }
        }
    }

    private static boolean isKnownEffect(String fx) {
        if (fx == null) {
            return false;
        }
        for (String k : VOICE_EFFECT_KEYS) {
            if (k.equals(fx)) {
                return true;
            }
        }
        return false;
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

    public void setVoiceMuted(String host, int port, String username, boolean muted) {
        String k = userKey(host, port, username);
        if (muted) {
            mutedVoice.put(k, true);
        } else {
            mutedVoice.remove(k);
        }
        save();
    }

    public void setMediaMuted(String host, int port, String username, boolean muted) {
        String k = userKey(host, port, username);
        if (muted) {
            mutedMedia.put(k, true);
        } else {
            mutedMedia.remove(k);
        }
        save();
    }

    /** Enabled subscription bits for a user; defaults to everything like Windows. */
    public int userSubscriptionMask(String host, int port, String username) {
        Integer m = userSubscriptions.get(userKey(host, port, username));
        return m == null ? SUBSCRIBE_ALL : (m & SUBSCRIBE_ALL);
    }

    public void setUserSubscriptionMask(String host, int port, String username, int mask) {
        String k = userKey(host, port, username);
        mask &= SUBSCRIBE_ALL;
        if (mask == SUBSCRIBE_ALL) {
            userSubscriptions.remove(k);
        } else {
            userSubscriptions.put(k, mask);
        }
        save();
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
