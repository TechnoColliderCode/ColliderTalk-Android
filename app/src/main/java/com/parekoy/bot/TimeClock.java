package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.19: Python 3.3's spoken time (oras / c, k, tm). The voice packs are folders the user puts in
 * "Bot Clock" inside the Parekoy folder: "Time" is pack 0, "Time 1" is pack 1, and so on. The app
 * never bundles or makes the sounds. Clip names follow Python's four layouts (hrsXX_o / hrsXX + minYY,
 * Hourly + Hour + Minute, raw/now + raw/h_ + raw/m_, and voice/it is + hour + minute + am/pm).
 */
final class TimeClock {
    private final Platform pf;
    private final File base;
    /** pack number -> folder */
    private final TreeMap<Integer, File> packs = new TreeMap<>();
    /** the active pack's clips: lowercase relative path (with /) -> file */
    private final Map<String, File> index = new HashMap<>();
    int active;

    TimeClock(Platform pf, File parekoyDir, int savedPack) {
        this.pf = pf;
        this.base = new File(parekoyDir, "Bot Clock");
        this.active = savedPack;
        scan();
    }

    File folder() { return base; }

    /** Python _scan_time_voice_packs + _reload_active_time_voice_pack. */
    synchronized void scan() {
        packs.clear();
        index.clear();
        File[] subs = base.listFiles();
        if (subs != null) {
            Pattern p = Pattern.compile("^time(?:\\s*(\\d+))?$", Pattern.CASE_INSENSITIVE);
            for (File f : subs) {
                if (!f.isDirectory()) continue;
                Matcher m = p.matcher(f.getName().trim());
                if (!m.matches()) continue;
                int idx = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
                packs.putIfAbsent(idx, f);
            }
        }
        if (!packs.containsKey(active)) active = packs.isEmpty() ? 0 : packs.firstKey();
        File dir = packs.get(active);
        if (dir != null) indexDir(dir, "");
        pf.log("Bot Clock: " + packs.size() + " pack(s) in " + base + ", pack " + active + " has " + index.size() + " clips");
    }

    private void indexDir(File dir, String rel) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String name = rel.isEmpty() ? f.getName() : rel + "/" + f.getName();
            if (f.isDirectory()) indexDir(f, name);
            else {
                String low = name.toLowerCase(Locale.ROOT);
                if (low.endsWith(".mp3") || low.endsWith(".wav") || low.endsWith(".ogg") || low.endsWith(".m4a"))
                    index.put(low, f);
            }
        }
    }

    synchronized boolean hasPack() { return !index.isEmpty(); }
    synchronized boolean hasPackNumber(int n) { return packs.containsKey(n); }

    static String noPackText() {
        return "\u26A0 No 'Bot Clock' voice pack found. In the Parekoy folder (next to the playlist folder), "
                + "make a folder named 'Bot Clock', then a folder named 'Time' inside it with the time clips "
                + "(for example hrs10_o.mp3, hrs10.mp3 and min15.mp3).";
    }

    /** Python list_time_voice_packs_text. */
    synchronized String listText() {
        if (packs.isEmpty()) return noPackText();
        StringBuilder b = new StringBuilder("Bot Clock voice packs:");
        for (int idx : packs.keySet()) {
            String label = idx == 0 ? "Time" : "Time " + idx;
            b.append('\n').append(idx == active ? "\u2705 " : "\u25AB ").append(label).append(" \u2014 ").append(idx == 0 ? "tm" : "tm" + idx);
        }
        return b.toString();
    }

    /** Python time_voice_select (tm N): false when there's no such pack. */
    synchronized boolean select(int n) {
        if (!packs.containsKey(n)) return false;
        active = n;
        index.clear();
        indexDir(packs.get(n), "");
        return true;
    }

    synchronized String activeName() { return active == 0 ? "Time" : "Time " + active; }

    private static String two(int n) { return String.format(Locale.ROOT, "%02d", n); }

    /** All of these clips, or null (Python: all(paths)). */
    private List<File> all(String... names) {
        List<File> out = new ArrayList<>();
        for (String n : names) {
            File f = index.get(n.toLowerCase(Locale.ROOT));
            if (f == null) return null;
            out.add(f);
        }
        return out;
    }

    /** Python _time_clip_files, the same four layouts in the same order (empty: the pack can't say it). */
    synchronized List<File> clipsFor(int hr, int mi) {
        List<File> r;
        // A (flat): hrsXX_o.mp3 on the hour, else hrsXX.mp3 + minYY.mp3
        r = mi == 0 ? all("hrs" + two(hr) + "_o.mp3") : all("hrs" + two(hr) + ".mp3", "min" + two(mi) + ".mp3");
        if (r != null) return r;
        // B (folders): Hourly/HH00.mp3 on the hour, else Hour/H.mp3 + Minute/M.mp3
        r = mi == 0 ? all("Hourly/" + two(hr) + "00.mp3") : all("Hour/" + hr + ".mp3", "Minute/" + mi + ".mp3");
        if (r != null) return r;
        // B with a missing minute clip: the closest earlier one, up to 9 minutes back
        if (mi != 0 && index.get("hour/" + hr + ".mp3") != null) {
            for (int back = 1; back < 10; back++) {
                int approx = mi - back;
                if (approx < 0) break;
                File cand = index.get("minute/" + approx + ".mp3");
                if (cand != null) {
                    List<File> out = new ArrayList<>();
                    out.add(index.get("hour/" + hr + ".mp3"));
                    out.add(cand);
                    return out;
                }
            }
        }
        // C: raw/now.mp3 + raw/h_H.mp3 (+ raw/m_M.mp3)
        r = mi == 0 ? all("raw/now.mp3", "raw/h_" + hr + ".mp3") : all("raw/now.mp3", "raw/h_" + hr + ".mp3", "raw/m_" + mi + ".mp3");
        if (r != null) return r;
        // D: voice/it is.mp3 + voice/H12.mp3 + voice/MM.mp3 + voice/am|pm.mp3
        int h12 = hr % 12 == 0 ? 12 : hr % 12;
        r = all("voice/it is.mp3", "voice/" + h12 + ".mp3", "voice/" + (mi == 0 ? "00" : String.valueOf(mi)) + ".mp3",
                "voice/" + (hr < 12 ? "am" : "pm") + ".mp3");
        if (r != null) return r;
        return new ArrayList<>();
    }

    /** Decodes the clips one after another into 48 kHz stereo 16-bit (null when ffmpeg fails). */
    short[] decode(List<File> files) {
        if (files.isEmpty()) return null;
        List<String> args = new ArrayList<>();
        args.add("-hide_banner");
        args.add("-loglevel");
        args.add("error");
        for (File f : files) { args.add("-i"); args.add(f.getAbsolutePath()); }
        StringBuilder fc = new StringBuilder();
        for (int i = 0; i < files.size(); i++) fc.append('[').append(i).append(":a]");
        fc.append("concat=n=").append(files.size()).append(":v=0:a=1[out]");
        args.add("-filter_complex");
        args.add(fc.toString());
        args.add("-map");
        args.add("[out]");
        args.add("-f"); args.add("s16le");
        args.add("-ar"); args.add(String.valueOf(Player.SAMPLE_RATE));
        args.add("-ac"); args.add(String.valueOf(Player.CHANNELS));
        args.add("pipe:1");
        Process pr = null;
        try {
            pr = pf.startFfmpeg(args);
            final Process proc = pr;
            Thread drain = new Thread(() -> {
                try (InputStream es = proc.getErrorStream()) {
                    byte[] b = new byte[4096];
                    int n;
                    StringBuilder sb = new StringBuilder();
                    while ((n = es.read(b)) > 0) if (sb.length() < 2000) sb.append(new String(b, 0, n));
                    if (sb.length() > 0) pf.log("Bot Clock ffmpeg: " + sb.toString().trim());
                } catch (Exception ignored) { }
            });
            drain.setDaemon(true);
            drain.start();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = pr.getInputStream()) {
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) {
                    bo.write(b, 0, n);
                    if (bo.size() > 48000 * 4 * 60) break; // a minute is plenty for a time
                }
            }
            pr.waitFor();
            byte[] raw = bo.toByteArray();
            if (raw.length < 4) return null;
            short[] pcm = new short[raw.length / 2];
            for (int i = 0; i < pcm.length; i++) pcm[i] = (short) ((raw[2 * i] & 0xff) | (raw[2 * i + 1] << 8));
            return pcm;
        } catch (Exception e) {
            pf.log("Bot Clock: can't decode the clips: " + e);
            return null;
        } finally {
            if (pr != null) pr.destroy();
        }
    }
}
