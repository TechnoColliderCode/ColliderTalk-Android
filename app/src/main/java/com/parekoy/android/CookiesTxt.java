package com.parekoy.android;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 0.26: More options > Import cookies.txt, Python's on_import_cookies. Python copies the file next
 * to the bot as cookies.txt; here it goes into the app's private storage (no backup, never in the
 * Parekoy folder, never in an export or a log), and the yt-dlp worker reads it when it changes.
 */
public final class CookiesTxt {
    private CookiesTxt() {}

    /** Bigger than any real cookies.txt; stops a wrong pick (a video) from being read in. */
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final String HEADER = "# Netscape HTTP Cookie File";

    public static File file(Context c) {
        return new File(c.getApplicationContext().getNoBackupFilesDir(), "cookies.txt");
    }

    /** The cookies in a Netscape cookies.txt: lines of 7 tab-separated fields. */
    static int count(String text) {
        int n = 0;
        for (String l : text.split("\n")) {
            l = l.trim();
            if (l.startsWith("#HttpOnly_")) l = l.substring(10);
            else if (l.isEmpty() || l.startsWith("#")) continue;
            String[] f = l.split("\t", -1);
            if (f.length == 7 && !f[0].isEmpty() && !f[5].isEmpty()) n++;
        }
        return n;
    }

    /**
     * The file as it is saved: LF line ends, and the Netscape first line yt-dlp insists on
     * (some exporters leave it out, and yt-dlp then refuses the whole file). Null when it is
     * not a cookies.txt.
     */
    static String normalize(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        s = s.replace("\r\n", "\n").replace('\r', '\n');
        if (count(s) == 0) return null;
        String first = s.trim().split("\n", 2)[0].trim();
        if (!first.startsWith("# Netscape HTTP Cookie File") && !first.startsWith("# HTTP Cookie File")) {
            s = HEADER + "\n" + s;
        }
        if (!s.endsWith("\n")) s += "\n";
        return s;
    }

    /** Saves it in place of the old one (written to a temporary file first). */
    static void save(File dest, String text) throws IOException {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            throw new IOException("could not save the file");
        }
    }
}
