package com.parekoy.android;

import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.Context;

/**
 * 1.9.3: phones with little memory, found on their own (no setting).
 *
 * A Realme C30s (Android 12 Go) running six bots was closed by Android for low memory after
 * 12 minutes, as a foreground service. The app itself used 57 MB; most of the memory was in the
 * ffmpeg players, one per playing song: loudnorm keeps the song at 192 kHz in doubles, about
 * 50 MB per player. On a low-RAM phone (Android Go, or 3 GB or less) the players use dynaudnorm
 * and ffmpeg's own resampler instead (about 12 MB each), yt-dlp looks up two songs at a time
 * instead of three, and one-off yt-dlp runs go one at a time. Every other phone keeps 1.9.2's
 * sound and behaviour exactly.
 *
 * Phones with 4 GB or less also get a note when the app opens, once per app version, with how
 * many bots they can run at the same time; starting more than that gives a short note, never a
 * block.
 */
final class LowRam {
    private LowRam() { }

    /** Uses less memory: Android Go, or 3 GB or less. */
    static volatile boolean lean;
    /** The RAM size on the box, in GB (0 when not known). */
    static volatile float boxGb;
    static volatile boolean goPhone;
    static volatile long totalBytes;

    static void init(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            totalBytes = mi.totalMem;
            goPhone = am.isLowRamDevice();
            boxGb = boxSize(mi.totalMem);
            lean = decideLean(goPhone, boxGb);
        } catch (Throwable ignored) { }
    }

    /** Android Go, or a phone sold with 3 GB or less. */
    static boolean decideLean(boolean go, float gb) {
        return go || (gb > 0 && gb <= 3f);
    }

    private static final float[] SIZES = {0.5f, 1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 10f, 12f, 16f, 18f, 24f, 32f};

    /**
     * The size on the box. Android reports less than that (the kernel and the modem keep some),
     * e.g. 3.6 GB on a 4 GB phone, so it is the smallest usual size at or above what Android reports.
     */
    static float boxSize(long totalMem) {
        if (totalMem <= 0) return 0;
        double gib = totalMem / (1024.0 * 1024 * 1024);
        for (float s : SIZES) if (gib <= s + 0.05) return s;
        return (float) Math.ceil(gib);
    }

    /** "3", "1.5": the size as people say it. */
    static String gbText(float gb) {
        return gb == Math.rint(gb) ? String.valueOf((int) gb) : String.valueOf(gb);
    }

    /** Whether the open-app note and the too-many-bots note apply: 4 GB or less. */
    static boolean warns() { return boxGb > 0 && boxGb <= 4f; }

    /**
     * How many bots can run at the same time. From 1.9.3's measurements (see the 1.9.3 notes):
     * about 140 MB for the app (57 MB on the realme C30s with six bots) and the yt-dlp worker
     * (about 85 MB), then per playing bot about 14 MB of ffmpeg with the low-RAM chain (twice that
     * while it crossfades) or about 52 MB with the full sound (twice that while it crossfades),
     * plus a few MB in the app, kept well under what got Parekoy closed on the C30s (six bots,
     * full sound, about 450 MB).
     */
    static int suggestedBots(float gb, boolean lean) {
        if (gb <= 0) return 0;
        if (lean) {
            if (gb <= 1f) return 1;
            if (gb <= 1.5f) return 2;
            if (gb <= 2f) return 3;
            if (gb <= 3f) return 5;
            return 6;
        }
        if (gb <= 2f) return 1;
        if (gb <= 3f) return 3;
        return 4;
    }

    static int suggestedBots() { return suggestedBots(boxGb, lean); }

    /** For the log's phone line: "3 GB RAM (Android reports 2.7 GB), Android Go, low-memory mode". */
    static String describe() {
        if (boxGb <= 0) return "RAM not known";
        return com.parekoy.bot.I18n.fmt("en", "{0} GB RAM (Android reports {1} GB){2}, {3}", gbText(boxGb),
                String.format(java.util.Locale.ROOT, "%.1f", totalBytes / (1024.0 * 1024 * 1024)),
                goPhone ? ", Android Go" : "", lean ? "low-memory mode" : "full sound");
    }

    private static volatile int lastTrim;

    /** Android asks for memory back. Only a low-RAM phone acts on it, so other phones are unchanged. */
    static void onTrim(int level) {
        if (!lean) return;
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return;
        if (level != lastTrim) {
            lastTrim = level;
        }
        System.gc();
    }
}
