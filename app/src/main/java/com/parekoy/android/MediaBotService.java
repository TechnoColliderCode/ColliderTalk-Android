package com.parekoy.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.technocollider.collidertalk.MainActivity;
import com.technocollider.collidertalk.R;

import java.util.List;

/**
 * Foreground service that keeps the Parekoy media bots connected while ColliderTalk is in
 * the background. It holds a wake lock, a Wi-Fi lock and an active media session, so the
 * phone treats ColliderTalk as a music player and leaves it running.
 */
public class MediaBotService extends Service {

    private static final String CHANNEL = "media_bots";
    private static final int NOTE_ID = 4101;
    private static final String ACTION_STOP_ALL = "com.technocollider.collidertalk.STOP_MEDIA_BOTS";

    private static volatile boolean alive;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private ConnectivityManager.NetworkCallback netCb;
    private MediaSession session;

    /** Starts or keeps the service alive. Safe to call from the main thread. */
    public static void start(Context c) {
        try {
            Intent i = new Intent(c, MediaBotService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void refresh(Context c) {
        if (!alive) {
            return;
        }
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTE_ID, build(c));
            }
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, MediaBotService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        alive = true;
        try {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Media Bot", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows when a ColliderTalk media bot runs in the background");
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {
        }
        holdLocks();
        watchNetwork();
        startMediaSession();
    }

    private void startMediaSession() {
        try {
            session = new MediaSession(this, "ColliderTalkMediaBot");
            session.setPlaybackState(new PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .setActions(0)
                    .build());
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "ColliderTalk Media Bot")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "Media Bot")
                    .build());
            session.setActive(true);
        } catch (Throwable t) {
            session = null;
        }
    }

    private void holdLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "ColliderTalk:media-bots");
                wake.setReferenceCounted(false);
                wake.acquire();
            }
        } catch (Throwable ignored) {
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            if (wm != null) {
                wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                        "ColliderTalk:media-bots");
                wifi.setReferenceCounted(false);
                wifi.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Reconnects the bots at once when the phone switches between Wi-Fi and mobile data. */
    private void watchNetwork() {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            netCb = new ConnectivityManager.NetworkCallback() {
                private Network last;

                @Override
                public void onAvailable(Network network) {
                    Network was = last;
                    last = network;
                    if (was != null && !was.equals(network)) {
                        MediaBotManager.get(MediaBotService.this).networkChanged();
                    }
                }
            };
            cm.registerDefaultNetworkCallback(netCb);
        } catch (Throwable ignored) {
            netCb = null;
        }
    }

    private boolean goForeground() {
        try {
            Notification n = build(this);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTE_ID, n);
            }
            return true;
        } catch (Throwable t) {
            try {
                MediaBotManager.get(this).appLog("Could not start the background service: " + t);
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean fg = goForeground();
        MediaBotManager bm = MediaBotManager.get(this);
        try {
            if (fg) {
                bm.appLog("Background service is on");
            }
            String action = intent != null ? intent.getAction() : null;
            if (ACTION_STOP_ALL.equals(action)) {
                bm.stopAll();
                stopSelf();
                return START_NOT_STICKY;
            }
            if (intent == null) {
                // Android restarted the service after closing the app: bring the bots back.
                bm.appLog("Android restarted the background service");
                bm.restoreRunning();
            }
        } catch (Throwable ignored) {
        }
        if (!bm.hasRunning()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Keep the service alive when the app card is removed from recent apps.
        if (MediaBotManager.get(this).hasRunning()) {
            goForeground();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        alive = false;
        try {
            if (session != null) {
                session.setActive(false);
                session.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (wifi != null && wifi.isHeld()) {
                wifi.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (netCb != null) {
                ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE))
                        .unregisterNetworkCallback(netCb);
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private static Notification build(Context c) {
        List<String> names = MediaBotManager.get(c).runningTitles();
        String text;
        if (names.isEmpty()) {
            text = "Starting...";
        } else if (names.size() == 1) {
            text = names.get(0) + " is online";
        } else {
            text = names.size() + " bots online";
        }
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                piFlags);
        PendingIntent stop = PendingIntent.getService(c, 1,
                new Intent(c, MediaBotService.class).setAction(ACTION_STOP_ALL), piFlags);
        Notification.Builder b = new Notification.Builder(c, CHANNEL);
        b.setSmallIcon(R.drawable.ic_set_music)
                .setContentTitle("ColliderTalk Media Bot")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(c, R.drawable.ic_set_music),
                        "Stop all", stop).build());
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }
}
