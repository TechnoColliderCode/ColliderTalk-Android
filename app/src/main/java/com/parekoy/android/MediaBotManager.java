package com.parekoy.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.parekoy.bot.BotConfig;
import com.parekoy.bot.ParekoyBot;
import com.parekoy.bot.YtDlpUpdater;
import com.technocollider.collidertalk.BuildConfig;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Runs Parekoy music bots inside ColliderTalk, one bot per saved media-bot profile.
 * The bot engine (com.parekoy.bot) and the yt-dlp/ffmpeg platform code come from
 * the Parekoy Android open-source project.
 */
public final class MediaBotManager {

    public interface Listener {
        void changed();
    }

    private static final int MAX_LOG = 300;
    private static MediaBotManager instance;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Running> running = new HashMap<>();
    private final Map<String, String> lastState = new HashMap<>();
    private final LinkedList<String> log = new LinkedList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private volatile boolean warming;
    private volatile boolean toolsReady;
    private static final String BOT_PREFS = "collidertalk_media_bots";
    private static final String KEY_RUNNING_IDS = "running_ids";

    private static final class Running {
        final ServerProfile profile;
        volatile ParekoyBot bot;
        volatile boolean stopRequested;
        Thread thread;

        Running(ServerProfile p) {
            profile = p;
        }
    }

    public static synchronized MediaBotManager get(Context c) {
        if (instance == null) {
            instance = new MediaBotManager(c.getApplicationContext());
        }
        return instance;
    }

    private MediaBotManager(Context app) {
        this.app = app;
        try {
            LowRam.init(app);
        } catch (Throwable ignored) {
        }
        try {
            EqStore.load(app);
        } catch (Throwable ignored) {
        }
        try {
            GeminiKeyStore.apply(app);
        } catch (Throwable ignored) {
        }
        warmUp();
    }

    /** Starts unpacking yt-dlp and ffmpeg in the background at app start. */
    private void warmUp() {
        if (warming) {
            return;
        }
        warming = true;
        Thread t = new Thread(() -> {
            try {
                YoutubeDL.getInstance().init(app);
                FFmpeg.getInstance().init(app);
                toolsReady = true;
                AndroidPlatform.toolsReady();
                addLog("App", "yt-dlp and ffmpeg are ready");
            } catch (Throwable e) {
                AndroidPlatform.toolsFailed("couldn't unpack yt-dlp or ffmpeg ("
                        + e.getMessage() + ")");
                addLog("App", "Could not unpack yt-dlp or ffmpeg: " + e.getMessage());
                return;
            }
            try {
                AndroidPlatform pf = new AndroidPlatform(app, new AndroidPlatform.Events() {
                    @Override
                    public void log(String line) {
                        addLog("App", line);
                    }

                    @Override
                    public void state(String state) {
                    }
                });
                YtDlpUpdater.Outcome o = YtDlpUpdater.update(
                        AndroidPlatform.ytDlpFile(app), pf::ytDlpVersion,
                        YtDlpUpdater.Channel.STABLE);
                addLog("App", o.message());
            } catch (Throwable ignored) {
            }
        }, "media-bot-tools");
        t.setDaemon(true);
        t.start();
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void changed() {
        main.post(() -> {
            for (Listener l : listeners) {
                l.changed();
            }
        });
    }

    public void appLog(String line) {
        addLog("App", line);
    }

    /** Saves which media bots should run, so the phone can bring them back after closing the app. */
    private void setRunningId(String id, boolean on) {
        try {
            android.content.SharedPreferences p =
                    app.getSharedPreferences(BOT_PREFS, Context.MODE_PRIVATE);
            java.util.Set<String> ids = new java.util.HashSet<>(
                    p.getStringSet(KEY_RUNNING_IDS, new java.util.HashSet<>()));
            if (on) {
                ids.add(id);
            } else {
                ids.remove(id);
            }
            p.edit().putStringSet(KEY_RUNNING_IDS, ids).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Starts again the bots that were running when Android closed the app. */
    public void restoreRunning() {
        try {
            android.content.SharedPreferences p =
                    app.getSharedPreferences(BOT_PREFS, Context.MODE_PRIVATE);
            java.util.Set<String> ids = p.getStringSet(KEY_RUNNING_IDS, null);
            if (ids == null || ids.isEmpty()) {
                return;
            }
            for (String id : new ArrayList<>(ids)) {
                if (isRunning(id)) {
                    continue;
                }
                ServerProfile prof = ServerStore.get(app, id);
                if (prof == null) {
                    setRunningId(id, false);
                    continue;
                }
                addLog("App", "Bringing " + prof.title() + " back after the phone closed the app");
                start(prof);
            }
        } catch (Throwable ignored) {
        }
    }

    private void addLog(String name, String line) {
        synchronized (this) {
            log.add(time.format(new Date()) + " [" + name + "] " + line);
            while (log.size() > MAX_LOG) {
                log.removeFirst();
            }
        }
        MediaBotService.refresh(app);
        changed();
    }

    public synchronized String logText(String name) {
        StringBuilder b = new StringBuilder();
        for (String l : log) {
            if (name == null || l.contains("[" + name + "]") || l.contains("[App]")) {
                b.append(l).append('\n');
            }
        }
        return b.toString();
    }

    public synchronized List<ServerProfile> profiles() {
        return ServerStore.load(app);
    }

    public ServerProfile profile(String id) {
        return ServerStore.get(app, id);
    }

    public void saveProfile(ServerProfile p) {
        ServerStore.put(app, p);
        changed();
    }

    public void deleteProfile(String id) {
        stop(id);
        setRunningId(id, false);
        ServerStore.delete(app, id);
        changed();
    }

    public synchronized boolean isRunning(String id) {
        return running.containsKey(id);
    }

    public synchronized boolean hasRunning() {
        return !running.isEmpty();
    }

    public synchronized List<String> runningTitles() {
        List<String> out = new ArrayList<>();
        for (Running r : running.values()) {
            out.add(r.profile.title());
        }
        return out;
    }

    /** Called when the phone switches network: the bots reconnect right away. */
    public void networkChanged() {
        List<Running> list;
        synchronized (this) {
            list = new ArrayList<>(running.values());
        }
        for (Running r : list) {
            ParekoyBot b = r.bot;
            if (b != null) {
                try {
                    b.networkChanged();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public synchronized String state(String id) {
        String s = lastState.get(id);
        if (!running.containsKey(id)) {
            return s != null && s.startsWith("Stopped") ? s : "Stopped";
        }
        return s == null ? "Starting..." : s;
    }

    private void setState(String id, String s) {
        synchronized (this) {
            lastState.put(id, s);
        }
        MediaBotService.refresh(app);
        changed();
    }

    public void start(ServerProfile p) {
        if (p == null) {
            return;
        }
        if (p.host == null || p.host.trim().isEmpty()) {
            addLog(p.title(), "No server host set");
            return;
        }
        synchronized (this) {
            if (running.containsKey(p.id)) {
                return;
            }
        }
        Running r = new Running(p);
        synchronized (this) {
            running.put(p.id, r);
            lastState.put(p.id, "Starting...");
        }
        setRunningId(p.id, true);
        r.thread = new Thread(() -> runBot(r, p), "media-bot-" + p.title());
        r.thread.setPriority(Thread.NORM_PRIORITY);
        r.thread.start();
        // Keep the bot alive when the user leaves the app.
        MediaBotService.start(app);
        changed();
    }

    private void runBot(Running r, ServerProfile p) {
        String id = p.id;
        String name = p.title();
        try {
            if (BuildConfig.TEAMTALK_REG_NAME != null && !BuildConfig.TEAMTALK_REG_NAME.isEmpty()
                    && BuildConfig.TEAMTALK_REG_KEY != null && !BuildConfig.TEAMTALK_REG_KEY.isEmpty()) {
                try {
                    dk.bearware.TeamTalk5.loadLibrary();
                    dk.bearware.TeamTalk5.setLicenseInformation(
                            BuildConfig.TEAMTALK_REG_NAME, BuildConfig.TEAMTALK_REG_KEY);
                } catch (Throwable ignored) {
                }
            }
            AndroidPlatform pf = new AndroidPlatform(app, new AndroidPlatform.Events() {
                @Override
                public void log(String line) {
                    addLog(name, line);
                }

                @Override
                public void state(String state) {
                    setState(id, state);
                }

                @Override
                public void volume(int volume) {
                    r.profile.volume = volume;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.volume = volume;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void crossfade(double seconds) {
                    r.profile.crossfade = seconds;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.crossfade = seconds;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void nickname(String nickname) {
                    r.profile.nickname = nickname;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.nickname = nickname;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void status(String status) {
                    r.profile.status = status;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.status = status;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void motd(String motd) {
                    r.profile.motd = motd;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.motd = motd;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void language(String language) {
                    r.profile.language = language;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.language = language;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void channelReplies(boolean on) {
                    r.profile.channelReplies = on;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.channelReplies = on;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void autoplay(boolean on) {
                    r.profile.autoplay = on;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.autoplay = on;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void ytm(boolean on) {
                    r.profile.ytm = on;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.ytm = on;
                        ServerStore.put(app, saved);
                    }
                }

                @Override
                public void timeAnnounce(int minutes, int pack) {
                    r.profile.timeAnnounce = minutes;
                    r.profile.timePack = pack;
                    ServerProfile saved = ServerStore.get(app, id);
                    if (saved != null) {
                        saved.timeAnnounce = minutes;
                        saved.timePack = pack;
                        ServerStore.put(app, saved);
                    }
                }
            });
            BotConfig cfg = r.profile.toConfig();
            ParekoyBot bot = new ParekoyBot(cfg, pf);
            r.bot = bot;
            if (r.stopRequested) {
                return;
            }
            bot.run();
        } catch (Throwable t) {
            addLog(name, "Stopped by an error: " + t);
            synchronized (this) {
                lastState.put(id, "Stopped: " + t.getMessage());
            }
        } finally {
            boolean noneLeft;
            synchronized (this) {
                running.remove(id);
                String s = lastState.get(id);
                if (s == null || !s.startsWith("Stopped")) {
                    lastState.put(id, "Stopped");
                }
                noneLeft = running.isEmpty();
            }
            setRunningId(id, false);
            addLog(name, "Bot stopped");
            if (noneLeft) {
                MediaBotService.stop(app);
            } else {
                MediaBotService.refresh(app);
            }
            changed();
        }
    }

    public void stop(String id) {
        Running r;
        synchronized (this) {
            r = running.get(id);
        }
        if (r == null) {
            return;
        }
        r.stopRequested = true;
        setRunningId(id, false);
        ParekoyBot b = r.bot;
        if (b != null) {
            try {
                b.shutdown();
            } catch (Throwable ignored) {
            }
        }
        setState(id, "Stopping...");
    }

    public void stopAll() {
        List<String> ids;
        synchronized (this) {
            ids = new ArrayList<>(running.keySet());
        }
        for (String id : ids) {
            stop(id);
        }
    }
}
