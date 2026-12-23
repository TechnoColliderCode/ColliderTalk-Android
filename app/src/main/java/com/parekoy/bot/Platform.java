package com.parekoy.bot;

import java.io.IOException;
import java.util.List;

/** What the bot needs from the device it runs on (Android or desktop Linux). */
public interface Platform {

    /** Result of one yt-dlp run. */
    final class Result {
        public final int exitCode;
        public final String out;
        public final String err;
        public Result(int exitCode, String out, String err) {
            this.exitCode = exitCode;
            this.out = out == null ? "" : out;
            this.err = err == null ? "" : err;
        }
    }

    /** Runs yt-dlp with these arguments (the last one is the link or search). */
    Result runYtDlp(List<String> args) throws Exception;

    /**
     * Starts Python running this script (the yt-dlp worker), with yt-dlp importable.
     * The script gets the yt-dlp location and extra yt-dlp options as arguments.
     * Return null when the device can't do that.
     */
    Process startYtWorker(String script) throws IOException;

    /** The user turned autoplay on or off; remember it for next time. */
    /** 1.1: the song, its position and the queue, saved every few seconds so the bot can resume
     *  them if the phone closes the app (null: nothing to resume, the bot was stopped on purpose). */
    /** 1.9.3: a low-RAM phone (Android Go, or 3 GB or less): ffmpeg and yt-dlp use less memory.
     *  False everywhere else, so other phones keep the 1.9.2 sound exactly. */
    default boolean leanMemory() { return Boolean.getBoolean("parekoy.lean"); }
    default void saveResume(String state) { }
    /** 1.1: the queue that goes with saveResume, written only when it changes (null: none). */
    default void saveResumeQueue(String queue) { }
    default void saveAutoplay(boolean on) { }

    /** 0.17: the user turned YouTube Music on (ytm) or off (yt); remember it for this server. */
    /** 0.19: k or tm changed for this server. */
    default void saveTimeAnnounce(int minutes, int pack) { }
    default void saveYtm(boolean on) { }

    /** st set or cleared the custom status; remember it for next time (Python saves it too). */
    default void saveStatus(String status) { }

    /** 1.9.1: cn, setmotd, cl and cm changed this server's settings; remember them in its profile. */
    default void saveNickname(String nickname) { }
    default void saveMotd(String motd) { }
    default void saveLanguage(String language) { }
    default void saveChannelReplies(boolean on) { }

    /** v set the volume; remember it for this server (Python: config['volume'] = v; save()). */
    default void saveVolume(int volume) { }
    /** xf set the crossfade; remember it for this server (Python saves crossfade_seconds). */
    default void saveCrossfade(double seconds) { }

    /** Starts ffmpeg with these arguments (without the program name). */
    Process startFfmpeg(List<String> args) throws IOException;

    /** 1.9: ffmpeg couldn't start because of a library the app adds to it (err is what ffmpeg
     *  printed). Return true when the platform dropped that library, so starting again can work. */
    default boolean ffmpegLibsFailed(String err) { return false; }

    /** 1.9.1: one ffmpeg run ended. pid: ffmpeg's process id (-1 if unknown); cmd: its command line,
     *  with links shortened and headers hidden (Player.describeArgs); stderr: its last lines. The
     *  Android app keeps the last runs so a crash report of an ffmpeg crash can show them. */
    default void ffmpegRun(long pid, String cmd, int exit, List<String> stderr) { }

    /** 1.9: the language code (a file in the language folder, or "en") for the bot's messages. server: the server's own
     *  choice, "" when it follows the app. Asked for each message, so a change applies at once. */
    default String botLanguage(String server) {
        // 1.9.1: a language is a file in the language folder; without one, English
        if (server != null && !server.isEmpty() && !"auto".equals(server) && I18n.has(server)) return server;
        return "en";
    }

    /** 0.24 qq: end the whole program, like Python's os._exit(0) (every server, then the app). */
    default void quitApp() { }

    /** One line for the log. */
    void log(String line);

    /** The bot's state changed: a short line for the screen and the notification. */
    void onState(String state);

    /** 1.9.13: decrypted Ogg-Opus cue from encrypted assets under assets/dj; null means missing. */
    default short[] djCue(String djName, String kind, int index) { return null; }
    default int djTopicCount(String djName) { return 0; }
    default int djTopicPartCount(String djName, int topicIndex) { return 0; }
    default short[] djTopicCue(String djName, int topicIndex, int partIndex) { return null; }
    default int djSharedCueCount(String kind) { return 0; }
    default short[] djSharedCue(String kind, int index) { return null; }

    /** A folder the bot may write to (dl makes its MP3 here before uploading it). */
    default java.io.File workDir() { return new java.io.File(System.getProperty("java.io.tmpdir")); }
    /** App-private durable storage, distinct from a cache that the OS may evict. */
    default java.io.File persistentDir() { return workDir(); }

    /** 0.26: where the cookies.txt imported in More options is kept (it may not exist), or null. */
    default java.io.File cookiesFile() { return null; }
}
