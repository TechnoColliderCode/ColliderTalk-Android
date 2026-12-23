package com.parekoy.android;

import android.content.Context;

import com.parekoy.bot.Platform;
import com.parekoy.bot.ProcessCapture;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs yt-dlp (Python) and ffmpeg from the youtubedl-android packages, the same way that
 * library does, but with our own argument list, so the bot gets exactly what it asks for.
 */
public class AndroidPlatform implements Platform {
    public interface Events {
        void log(String line);
        void state(String state);
        /** The user turned autoplay on or off with un. */
        default void autoplay(boolean on) { }
        /** 0.17: the user turned YouTube Music on (ytm) or off (yt). */
        default void ytm(boolean on) { }
        /** 0.19: k or tm changed. */
        default void timeAnnounce(int minutes, int pack) { }
        /** st set or cleared the custom status. */
        default void status(String status) { }
        /** 1.9.1: cn, setmotd, cl, cm */
        default void nickname(String nickname) { }
        default void motd(String motd) { }
        default void language(String language) { }
        default void channelReplies(boolean on) { }
        /** v set the volume. */
        default void volume(int volume) { }
        /** xf set the crossfade. */
        default void crossfade(double seconds) { }
        /** 0.24: qq, close the whole app. */
        default void quit() { }
        /** 1.1: the song, position and queue to bring back if the phone closes the app (null: none). */
        default void resume(String state) { }
        default void resumeQueue(String queue) { }
    }

    private final File nativeDir;
    private final File baseDir;
    private final File cacheDir;
    private final Context app;
    private final File cookiesFile;
    private volatile com.parekoy.bot.DjVoiceClips djClips;
    private com.parekoy.bot.DjVoiceClips djCatalog() throws Exception {
        com.parekoy.bot.DjVoiceClips clips = djClips;
        if (clips != null) return clips;
        synchronized (this) {
            if (djClips == null) {
                try (InputStream manifest = app.getAssets().open("dj/manifest.json")) {
                    djClips = new com.parekoy.bot.DjVoiceClips(path -> app.getAssets().open(path),
                            bytes -> { throw new UnsupportedOperationException(); },
                            com.parekoy.bot.DjVoiceClips.readManifest(manifest));
                }
            }
            return djClips;
        }
    }
    @Override public short[] djCue(String djName, String kind, int index) {
        try { return decodeDjAsset(djCatalog().cueAsset(djName, kind, index)); } catch (Exception e) { return null; }
    }
    @Override public int djTopicCount(String djName) {
        try { return djCatalog().topicCount(djName); } catch (Exception e) { return 0; }
    }
    @Override public int djTopicPartCount(String djName, int topicIndex) {
        try { return djCatalog().topicPartCount(djName, topicIndex); } catch (Exception e) { return 0; }
    }
    @Override public int djSharedCueCount(String kind) {
        try { return djCatalog().sharedAssets(kind).size(); } catch (Exception e) { return 0; }
    }
    @Override public short[] djSharedCue(String kind, int index) {
        try {
            List<String> assets = djCatalog().sharedAssets(kind);
            return index < 0 || index >= assets.size() ? null : decodeDjAsset(assets.get(index));
        } catch (Exception e) { return null; }
    }
    @Override public short[] djTopicCue(String djName, int topicIndex, int partIndex) {
        try { return decodeDjAsset(djCatalog().topicPartAsset(djName, topicIndex, partIndex)); } catch (Exception e) { return null; }
    }
    private short[] decodeDjAsset(String relative) throws Exception {
        if (relative == null) return null;
        String path = relative.startsWith("dj/") ? relative : "dj/" + relative;
        File file = DjAssetStore.decrypt(app, path);
        try {
            Process p = startFfmpeg(java.util.Arrays.asList("-hide_banner", "-loglevel", "error", "-nostdin",
                    "-progress", "pipe:2", "-stats_period", "600", "-i", file.getAbsolutePath(),
                    "-f", "s16le", "-ar", "48000", "-ac", "2", "pipe:1"));
            return DjDecode.read(p, 15000, 48000 * 4 * 60);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally { file.delete(); }
    }
    /** 1.9.3: only on a low-RAM phone (see LowRam). */
    @Override public boolean leanMemory() { return LowRam.lean; }

    @Override public File cookiesFile() { return cookiesFile; }
    private final Events events;

    public AndroidPlatform(Context c, Events events) {
        Context app = c.getApplicationContext();
        this.app = app;
        this.nativeDir = new File(app.getApplicationInfo().nativeLibraryDir);
        this.baseDir = new File(app.getNoBackupFilesDir(), "youtubedl-android");
        this.cookiesFile = CookiesTxt.file(app);
        this.cacheDir = app.getCacheDir();
        this.events = events;
    }

    // ------------------------------------------------------------------ 1.4 first start
    private static final java.util.concurrent.CountDownLatch TOOLS = new java.util.concurrent.CountDownLatch(1);
    private static volatile String toolsError;
    static void toolsReady() { toolsError = null; TOOLS.countDown(); }
    static void toolsFailed(String why) { toolsError = why; }
    /** 1.4: yt-dlp and ffmpeg are got ready in the background when the app opens. Anything that
     *  runs them waits here (up to 2 minutes) instead of failing when it comes first. */
    static void awaitTools() throws IOException {
        try {
            if (TOOLS.getCount() == 0) return;
            long t0 = System.currentTimeMillis();
            while (!TOOLS.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (toolsError != null) throw new IOException(toolsError);
                if (System.currentTimeMillis() - t0 > 120000) throw new IOException("yt-dlp and ffmpeg took too long to get ready");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    /**
     * 1.9.2: starts yt-dlp or ffmpeg at normal priority. A program takes the priority of the
     * thread that starts it, and the yt-dlp worker was started again from the app's low-priority
     * start-up thread after the yt-dlp update (nice 10), so on Samsung phones every lookup and
     * song start stayed slow until the app was closed. The thread's own priority is put back.
     */
    static Process startNormal(ProcessBuilder pb) throws IOException {
        int tid = android.os.Process.myTid();
        int was = 0;
        boolean lowered = false;
        try {
            was = android.os.Process.getThreadPriority(tid);
            if (was > android.os.Process.THREAD_PRIORITY_DEFAULT) {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
                lowered = true;
            }
        } catch (Throwable ignored) { }
        try {
            return pb.start();
        } finally {
            if (lowered) {
                try { android.os.Process.setThreadPriority(was); } catch (Throwable ignored) { }
            }
        }
    }

    private void env(ProcessBuilder pb) {
        File packages = new File(baseDir, "packages");
        String python = new File(packages, "python").getAbsolutePath();
        String ffmpeg = new File(packages, "ffmpeg").getAbsolutePath();
        Map<String, String> e = pb.environment();
        e.put("LD_LIBRARY_PATH", python + "/usr/lib:" + ffmpeg + "/usr/lib");
        e.put("SSL_CERT_FILE", python + "/usr/etc/tls/cert.pem");
        e.put("PATH", System.getenv("PATH") + ":" + nativeDir.getAbsolutePath());
        e.put("PYTHONHOME", python + "/usr");
        e.put("HOME", python + "/usr");
        e.put("TMPDIR", cacheDir.getAbsolutePath());
    }

    /** The yt-dlp file every bot runs (and the one Update yt-dlp replaces). */
    public static File ytDlpFile(Context c) {
        return new File(new File(new File(c.getApplicationContext().getNoBackupFilesDir(), "youtubedl-android"), "yt-dlp"), "yt-dlp");
    }

    /** Runs this yt-dlp file with --version and returns what it prints (e.g. 2026.10.26). */
    public String ytDlpVersion(File ytDlp) throws Exception {
        awaitTools();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(nativeDir, "libpython.so").getAbsolutePath());
        cmd.add(ytDlp.getAbsolutePath());
        cmd.add("--version");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        env(pb);
        pb.redirectErrorStream(true);
        Result result = ProcessCapture.read(pb.start(), 60_000L, 64 * 1024, 0);
        int code = result.exitCode;
        String s = result.out.trim();
        int nl = s.lastIndexOf('\n');
        if (nl >= 0) s = s.substring(nl + 1).trim(); // the version is the last line (warnings come first)
        if (code != 0 || s.isEmpty() || !Character.isDigit(s.charAt(0))) {
            throw new IOException("yt-dlp --version failed (code " + code + "): " + (s.length() > 200 ? s.substring(0, 200) : s));
        }
        return s;
    }

    /** 1.9.3: on a low-RAM phone, one one-off yt-dlp run at a time (each is a whole Python, tens of MB). */
    private static final java.util.concurrent.Semaphore ONE_OFF = new java.util.concurrent.Semaphore(1, true);

    @Override
    public Result runYtDlp(List<String> args) throws Exception {
        if (!LowRam.lean) return runYtDlpNow(args);
        ONE_OFF.acquire();
        try { return runYtDlpNow(args); } finally { ONE_OFF.release(); }
    }

    private Result runYtDlpNow(List<String> args) throws Exception {
        awaitTools();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(nativeDir, "libpython.so").getAbsolutePath());
        cmd.add(new File(new File(baseDir, "yt-dlp"), "yt-dlp").getAbsolutePath());
        cmd.add("--cache-dir");
        cmd.add(ytCacheDir());
        String px = com.parekoy.bot.ProxyBridge.localUrl();   // 1.4 Proxy setting (YouTube only)
        if (!px.isEmpty()) { cmd.add("--proxy"); cmd.add(px); }
        cmd.add("--ffmpeg-location");
        cmd.add(new File(nativeDir, "libffmpeg.so").getAbsolutePath());
        File qjs = new File(nativeDir, "libqjs.so");
        if (qjs.exists()) {
            // YouTube's player code needs a JavaScript runtime; the library ships QuickJS.
            cmd.add("--js-runtimes");
            cmd.add("quickjs:" + qjs.getAbsolutePath());
        }
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        env(pb);
        long limitMs = args.contains("--print") ? 180_000L : 600_000L;
        return ProcessCapture.read(startNormal(pb), limitMs, 16 * 1024 * 1024, 256 * 1024);
    }

    /** yt-dlp keeps what it learned about YouTube's player here between songs. */
    private String ytCacheDir() {
        File d = new File(cacheDir, "yt-dlp-cache");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d.getAbsolutePath();
    }

    /** Starts the yt-dlp worker: our Python script, with the library's yt-dlp importable. */
    @Override
    public Process startYtWorker(String script) throws IOException {
        awaitTools();
        File py = new File(nativeDir, "libpython.so");
        File ytdlp = new File(new File(baseDir, "yt-dlp"), "yt-dlp");
        if (!py.exists() || !ytdlp.exists()) return null;
        File f = new File(cacheDir, "parekoy-ytworker.py");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
            o.write(script.getBytes("UTF-8"));
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(py.getAbsolutePath());
        cmd.add(f.getAbsolutePath());
        cmd.add(ytdlp.getAbsolutePath());
        cmd.add("--cache-dir");
        cmd.add(ytCacheDir());
        File qjs = new File(nativeDir, "libqjs.so");
        if (qjs.exists()) {
            cmd.add("--js-runtimes");
            cmd.add("quickjs:" + qjs.getAbsolutePath());
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        env(pb);
        pb.environment().put("PYTHONUNBUFFERED", "1");
        if (LowRam.lean) pb.environment().put("PAREKOY_LEAN", "1");   // 1.9.3: two lookup threads, not three
        // 0.26: the cookies.txt imported in More options (read again by the worker when it changes)
        pb.environment().put("PAREKOY_COOKIES", cookiesFile.getAbsolutePath());
        pb.environment().put("PAREKOY_PROXY", com.parekoy.bot.ProxyBridge.localUrl());   // 1.4
        return startNormal(pb);
    }

    @Override public void saveAutoplay(boolean on) { events.autoplay(on); }
    @Override public void saveYtm(boolean on) { events.ytm(on); }
    @Override public void saveTimeAnnounce(int minutes, int pack) { events.timeAnnounce(minutes, pack); }
    @Override public void saveVolume(int volume) { events.volume(volume); }
    @Override public void saveResume(String state) { events.resume(state); }
    @Override public void saveResumeQueue(String queue) { events.resumeQueue(queue); }
    @Override public void saveCrossfade(double seconds) { events.crossfade(seconds); }
    @Override public void saveStatus(String status) { events.status(status); }
    @Override public void saveNickname(String nickname) { events.nickname(nickname); }
    @Override public void saveMotd(String motd) { events.motd(motd); }
    @Override public void saveLanguage(String language) { events.language(language); }
    @Override public void saveChannelReplies(boolean on) { events.channelReplies(on); }

    @Override public void ffmpegRun(long pid, String cmd, int exit, List<String> stderr) {
        // ffmpeg run history is not kept in ColliderTalk.
    }

    @Override
    public Process startFfmpeg(List<String> args) throws IOException {
        awaitTools();
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(nativeDir, "libffmpeg.so").getAbsolutePath());
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        env(pb);
        File fix = closingFixDir();
        if (fix != null) {
            Map<String, String> e = pb.environment();
            e.put("LD_LIBRARY_PATH", fix.getAbsolutePath() + ":" + e.get("LD_LIBRARY_PATH"));
        }
        return startNormal(pb);
    }

    // ------------------------------------------------------------------ 1.9 ffmpeg closing crash
    // The youtubedl-android ffmpeg crashed with SIGSEGV (address 0x8) every time it closed: libsoxr's
    // exit clean-up called into libvidstab's copy of the OpenMP runtime (Samsung A04s, Android 14).
    // ffmpeg finds our stand-in libvidstab.so (native/vidstab_stub) first, so that can't happen.
    // It is a copy in the app's files (the linker looks for the file name libvidstab.so).
    private static volatile boolean closingFixOff;
    private static final Object CLOSING_FIX_LOCK = new Object();

    File closingFixDir() {
        if (closingFixOff) return null;
        synchronized (CLOSING_FIX_LOCK) {
            if (closingFixOff) return null;
            try {
                File src = new File(nativeDir, "libparekoy_vidstab.so");
                if (!src.isFile()) { closingFixOff = true; return null; }
                File dir = new File(baseDir.getParentFile(), "ffmpeg-fix");
                File dst = new File(dir, "libvidstab.so");
                if (!dst.isFile() || dst.length() != src.length() || dst.lastModified() < src.lastModified()) {
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("can't make " + dir);
                    File tmp = new File(dir, "libvidstab.so.tmp");
                    try (InputStream in = new java.io.FileInputStream(src); java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
                        byte[] b = new byte[16384];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    }
                    if (!tmp.renameTo(dst)) throw new IOException("can't rename " + tmp);
                    dst.setReadable(true, false);
                }
                return dir;
            } catch (Exception e) {
                closingFixOff = true;
                log("ffmpeg closing-crash fix not used: " + e.getMessage());
                return null;
            }
        }
    }

    /** 1.9: the bot's language: the server's own choice, else the app's (the phone's unless the owner picked one). */
    @Override public String botLanguage(String server) {
        return server != null && !server.isEmpty() && !"auto".equals(server)
                && com.parekoy.bot.I18n.has(server) ? server : "en";
    }

    @Override public boolean ffmpegLibsFailed(String err) {
        if (closingFixOff) return false;
        closingFixOff = true;
        log("ffmpeg closing-crash fix turned off: " + err);
        return true;
    }

    @Override public void log(String line) { events.log(line); }
    @Override public void quitApp() { events.quit(); }

    @Override public void onState(String state) { events.state(state); }

    @Override public File workDir() { return cacheDir; }
    @Override public File persistentDir() { return app.getFilesDir(); }
}
