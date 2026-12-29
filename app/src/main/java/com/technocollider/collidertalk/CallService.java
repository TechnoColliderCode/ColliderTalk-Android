package com.technocollider.collidertalk;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Foreground service for an active ColliderTalk call. It keeps the voice connection and
 * microphone running while the app is in the background, like TeamTalk X and TeamTalk Plus.
 * The server connection itself stays in ServerActivity; the service holds the process,
 * the wake lock and the Wi-Fi lock, and shows an ongoing call notification.
 */
public class CallService extends Service {

    private static final String CHANNEL = "call";
    private static final int NOTE_ID = 4102;
    public static final String ACTION_MUTE =
            "com.technocollider.collidertalk.call.ACTION_MUTE";
    public static final String ACTION_LEAVE =
            "com.technocollider.collidertalk.call.ACTION_LEAVE";

    /** ServerActivity listens here for the Mute and Leave buttons in the call notification. */
    public interface Listener {
        void onCallMuteToggle();
        void onCallLeave();
    }

    private static volatile Listener listener;

    public static void setListener(Listener l) {
        listener = l;
    }

    private static volatile boolean alive;
    private static volatile boolean micOn;
    private static volatile boolean cameraOn;
    private static volatile boolean screenOn;
    private static volatile String serverTitle = "";
    private static volatile CallService instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;

    /** Starts the call service when a login succeeds. */
    public static void start(Context c, String title) {
        serverTitle = title == null ? "" : title;
        try {
            Intent i = new Intent(c, CallService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void update(Context c, String title) {
        serverTitle = title == null ? "" : title;
        if (!alive) {
            start(c, serverTitle);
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

    /** Tells Android that the microphone is on, so voice keeps working in the background. */
    public static void setMicOn(Context c, boolean on) {
        if (micOn == on) {
            return;
        }
        micOn = on;
        MAIN.post(() -> {
            CallService s = instance;
            if (s != null) {
                s.goForeground();
            }
        });
    }

    /** Camera transmission needs the camera foreground service type. */
    public static void setCameraOn(Context c, boolean on) {
        if (cameraOn == on) {
            return;
        }
        cameraOn = on;
        // Run at once so the camera foreground type is active before the camera starts.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            CallService s = instance;
            if (s != null) {
                s.goForeground();
            } else {
                start(c, serverTitle);
            }
        } else {
            MAIN.post(() -> {
                CallService s = instance;
                if (s != null) {
                    s.goForeground();
                } else {
                    start(c, serverTitle);
                }
            });
        }
    }

    /** Screen sharing needs the mediaProjection foreground service type. */
    public static void setScreenOn(Context c, boolean on) {
        if (screenOn == on) {
            return;
        }
        screenOn = on;
        // Must be active before getMediaProjection() is called.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            CallService s = instance;
            if (s != null) {
                s.goForeground();
            } else {
                start(c, serverTitle);
            }
        } else {
            MAIN.post(() -> {
                CallService s = instance;
                if (s != null) {
                    s.goForeground();
                } else {
                    start(c, serverTitle);
                }
            });
        }
    }

    public static void stop(Context c) {
        serverTitle = "";
        micOn = false;
        cameraOn = false;
        screenOn = false;
        try {
            c.stopService(new Intent(c, CallService.class));
        } catch (Throwable ignored) {
        }
    }

    public static boolean isActive() {
        return alive;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        alive = true;
        instance = this;
        try {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Call", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows when a ColliderTalk call runs in the background");
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {
        }
        holdLocks();
    }

    private void holdLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "ColliderTalk:call");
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
                        "ColliderTalk:call");
                wifi.setReferenceCounted(false);
                wifi.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void goForeground() {
        Notification n;
        try {
            n = build(this);
        } catch (Throwable t) {
            return;
        }
        boolean mic = micOn && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean cam = cameraOn && checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= 30) {
            int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if (mic) {
                types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            if (cam) {
                types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
            }
            if (screenOn) {
                types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            }
            try {
                startForeground(NOTE_ID, n, types);
                return;
            } catch (Throwable ignored) {
                if (mic) {
                    try {
                        startForeground(NOTE_ID, n,
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                        return;
                    } catch (Throwable ignored2) {
                    }
                }
                try {
                    startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                    return;
                } catch (Throwable ignored3) {
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTE_ID, n);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_MUTE.equals(action)) {
            Listener l = listener;
            if (l != null) {
                l.onCallMuteToggle();
            }
        } else if (ACTION_LEAVE.equals(action)) {
            Listener l = listener;
            if (l != null) {
                l.onCallLeave();
            } else {
                stop(this);
                return START_NOT_STICKY;
            }
        }
        goForeground();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        alive = false;
        instance = null;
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
        super.onDestroy();
    }

    private static Notification build(Context c) {
        String text = serverTitle.isEmpty() ? "Call in progress" : "Connected to " + serverTitle;
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(c, 2,
                new Intent(c, ServerActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                piFlags);
        Notification.Builder b = new Notification.Builder(c, CHANNEL);
        PendingIntent mute = PendingIntent.getService(c, 3,
                new Intent(c, CallService.class).setAction(ACTION_MUTE), piFlags);
        PendingIntent leave = PendingIntent.getService(c, 4,
                new Intent(c, CallService.class).setAction(ACTION_LEAVE), piFlags);
        b.setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("ColliderTalk call")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(micOn ? R.drawable.ic_mic_off : R.drawable.ic_mic,
                        micOn ? "Mute" : "Unmute", mute)
                .addAction(R.drawable.ic_call_end, "Leave", leave);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }
}
