package com.technocollider.collidertalk;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaPlayer;
import android.util.Log;

import java.io.File;

/**
 * Notification sounds for TeamTalk events.
 * Same event names and file names as backend/sounds.py in the Windows client.
 */
public class Sounds {

    private static MediaPlayer player;

    public static void play(Context ctx, String scheme, String key) {
        if (ctx == null || key == null) {
            return;
        }
        try {
            File custom = schemeFile(ctx, scheme, key);
            String asset = bundledAsset(key);
            if (custom == null && asset == null) {
                return;
            }
            if (player != null) {
                try {
                    player.release();
                } catch (Throwable ignored) {
                }
                player = null;
            }
            final MediaPlayer mp = new MediaPlayer();
            if (custom != null && custom.exists()) {
                mp.setDataSource(custom.getAbsolutePath());
            } else if (asset != null) {
                AssetFileDescriptor afd = ctx.getAssets().openFd(asset);
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
            } else {
                mp.release();
                return;
            }
            mp.setOnCompletionListener(m -> {
                try {
                    m.release();
                } catch (Throwable ignored) {
                }
            });
            mp.prepare();
            mp.start();
            player = mp;
        } catch (Throwable t) {
            Log.w("ColliderTalk", "Sound " + key + " failed: " + t.getMessage());
        }
    }

    private static File schemeDir(Context ctx, String scheme) {
        if (scheme == null || scheme.isEmpty() || "bundled".equals(scheme)) {
            return null;
        }
        return new File(new File(ctx.getFilesDir(), "sound_schemes"), scheme);
    }

    private static File schemeFile(Context ctx, String scheme, String key) {
        File dir = schemeDir(ctx, scheme);
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        String[] names = schemeFiles(key);
        if (names == null) {
            return null;
        }
        for (String n : names) {
            File f = new File(dir, n);
            if (f.isFile()) {
                return f;
            }
        }
        return null;
    }

    private static String[] schemeFiles(String key) {
        switch (key) {
            case "login":
                return new String[]{"logged_on.wav"};
            case "logout":
                return new String[]{"logged_off.wav"};
            case "join_channel":
                return new String[]{"newuser.wav"};
            case "leave_channel":
                return new String[]{"removeuser.wav"};
            case "channel_message":
                return new String[]{"channel_msg.wav"};
            case "private_message":
                return new String[]{"user_msg.wav"};
            case "message_self":
                return new String[]{"channel_msg_sent.wav", "user_msg_sent.wav"};
            case "connection_lost":
                return new String[]{"serverlost.wav"};
            case "file_tx_complete":
                return new String[]{"filetx_complete.wav"};
            case "file_update":
                return new String[]{"fileupdate.wav"};
            case "question_mode":
                return new String[]{"questionmode.wav"};
            case "mute_all":
                return new String[]{"mute_all.wav"};
            case "unmute_all":
                return new String[]{"unmute_all.wav"};
            case "voiceact_on":
                return new String[]{"voiceact_on.wav"};
            case "voiceact_off":
                return new String[]{"voiceact_off.wav"};
            case "mic_tx_on":
                return new String[]{"vox_me_enable.wav", "vox_enable.wav"};
            case "mic_tx_off":
                return new String[]{"vox_me_disable.wav", "vox_disable.wav"};
            case "stream_start":
                return new String[]{"txqueue_start.wav"};
            case "stream_stop":
                return new String[]{"txqueue_stop.wav"};
            default:
                return null;
        }
    }

    private static String bundledAsset(String key) {
        switch (key) {
            case "login":
                return "sounds/login.mp3";
            case "logout":
                return "sounds/logout.mp3";
            case "join_channel":
                return "sounds/join_channel.mp3";
            case "leave_channel":
                return "sounds/leave_channel.mp3";
            case "private_message":
                return "sounds/private_message.mp3";
            case "channel_message":
                return "sounds/channel_message.mp3";
            case "file_tx_complete":
                return "sounds/filetx_complete.mp3";
            case "connection_lost":
                return "sounds/connection_lost.mp3";
            case "file_update":
                return "sounds/file_update.mp3";
            case "message_self":
                return "sounds/message_self.mp3";
            case "question_mode":
                return "sounds/question_mode.mp3";
            case "mute_all":
                return "sounds/mute_all.mp3";
            case "unmute_all":
                return "sounds/unmute_all.mp3";
            case "voiceact_on":
                return "sounds/voiceact_on.mp3";
            case "voiceact_off":
                return "sounds/voiceact_off.mp3";
            case "mic_tx_on":
                return "sounds/mic_tx_on.mp3";
            case "mic_tx_off":
                return "sounds/mic_tx_off.mp3";
            case "stream_start":
                return "sounds/stream_start.mp3";
            case "stream_stop":
                return "sounds/stream_stop.mp3";
            default:
                return null;
        }
    }
}
