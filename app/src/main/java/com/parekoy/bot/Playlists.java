package com.parekoy.bot;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Saved playlists, the same files as the Python bot's PlaylistsManager: one
 * &lt;name&gt;.json per playlist, written like json.dump(..., indent=4, ensure_ascii=False):
 *
 * {"name": "...", "tracks": [{"title", "url", "source", "added_by", "timestamp"}, ...]}
 *
 * A file that is just a list of tracks (the oldest format) is read too. Files can be
 * copied between the PC's playlists folder and the phone's Parekoy/playlist folder.
 */
public final class Playlists {
    private static final Object EDIT_LOCK = new Object();
    private final File dir;

    public Playlists(File dir) { this.dir = dir; }

    public File dir() { return dir; }

    /** One playlist in the list: its name (the file name without .json) and track count. */
    public static final class Info {
        public final String name;
        public final int count;
        Info(String name, int count) { this.name = name; this.count = count; }
    }

    /** Python names files with letters, digits, spaces, - and _ only. */
    public static String cleanName(String name) {
        StringBuilder b = new StringBuilder();
        for (char c : name.toCharArray()) if (Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_') b.append(c);
        return b.toString().trim();
    }

    private File file(String name) { return new File(dir, name + ".json"); }

    public boolean exists(String name) { return file(name).isFile(); }

    public void ensureDir() throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("can't make the folder " + dir);
    }

    /** Python list_playlists: every .json in the folder with its track count; sorted by name. */
    public synchronized List<Info> list() {
        List<Info> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        List<File> files = new ArrayList<>();
        for (File f : fs) if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".json")) files.add(f);
        Collections.sort(files, (a, b) -> {
            int c = a.getName().compareToIgnoreCase(b.getName());
            return c != 0 ? c : a.getName().compareTo(b.getName());
        });
        for (File f : files) {
            String n = f.getName();
            n = n.substring(0, n.length() - 5);
            int count = 0;
            try { count = load(n).size(); } catch (Exception ignored) { }
            out.add(new Info(n, count));
        }
        return out;
    }

    /** Python load_playlist: the tracks, or an empty list when the file is missing or broken. */
    @SuppressWarnings("unchecked")
    public synchronized List<Map<String, Object>> load(String name) {
        List<Map<String, Object>> parsed;
        try { parsed = parse(snapshot(file(name)), false); }
        catch (java.io.IOException e) { parsed = null; }
        return parsed == null ? new ArrayList<Map<String, Object>>() : parsed;
    }

    /** The tracks in a playlist file, or null when the file is there but cannot be read. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parse(byte[] bytes, boolean forEdit) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (bytes == null) return out;
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            Object data = forEdit ? Json.parseComplete(text) : Json.parse(text);
            Object tracks = data;
            if (data instanceof Map) {
                // 1.9.18 fix: this class says the file holds "tracks" (the Python bot's key) but only
                // "items" was ever read, so a playlist copied in from the PC looked empty and the
                // next add wrote one song over all of it. Both keys are read now; "items" is written.
                Map<?, ?> m = (Map<?, ?>) data;
                tracks = m.containsKey("items") ? m.get("items") : m.get("tracks");
                // 1.9.22: a playlist whose songs sit under another key ("songs", "entries", a nested
                // object...) was read as unreadable: it looked empty and could not be edited.
                if (!(tracks instanceof List)) tracks = otherTrackList(m, 0);
            }
            if (!(tracks instanceof List)) return null;
            for (Object o : (List<Object>) tracks) {
                if (o instanceof Map) out.add((Map<String, Object>) o);
                else if (forEdit) return null;
            }
        } catch (Exception e) {
            return null;
        }
        return out;
    }

    /** The first list of song objects in a playlist file, under any key, one level into a nested
     *  object too. The keys this bot writes still win; this only rescues files it did not write. */
    private static Object otherTrackList(Map<?, ?> m, int depth) {
        Object loose = null;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map && depth < 2) {
                Object deep = otherTrackList((Map<?, ?>) v, depth + 1);
                if (deep != null) return deep;
                continue;
            }
            if (!(v instanceof List)) continue;
            List<?> l = (List<?>) v;
            if (l.isEmpty()) continue;
            boolean songs = true;
            for (Object o : l) if (!(o instanceof Map)) { songs = false; break; }
            if (!songs) continue;
            String k = String.valueOf(e.getKey()).toLowerCase(java.util.Locale.ROOT);
            if (k.contains("song") || k.contains("track") || k.contains("item") || k.contains("entr")) return v;
            if (loose == null) loose = v;
        }
        return loose;
    }

    /** Python create_playlist. Returns null when it worked, else the reason. */
    public String create(String name) {
        synchronized (EDIT_LOCK) {
            if (file(name).exists()) return "Playlist '" + name + "' already exists.";
            try {
                ensureDir();
                save(name, new ArrayList<>(), null);
                return null;
            } catch (Exception e) {
                return String.valueOf(e.getMessage());
            }
        }
    }

    /** Python add_to_playlist: makes the file when it isn't there yet, refuses a song already in it
     *  (same link, or same title ignoring case). Returns null when it worked, else the reason. */
    public String add(String name, String title, String url, String source, long addedBy) {
        synchronized (EDIT_LOCK) {
            try {
                ensureDir();
                byte[] original = snapshot(file(name));
                List<Map<String, Object>> tracks = editable(name, original);
                String nt = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
                String nu = url == null ? "" : url.trim();
                for (Map<String, Object> it : tracks) {
                    String eu = Json.str(it, "url").trim();
                    String et = Json.str(it, "title").trim().toLowerCase(Locale.ROOT);
                    if ((!eu.isEmpty() && eu.equals(nu)) || (!et.isEmpty() && !nt.isEmpty() && et.equals(nt)))
                        return "Already in " + name + ": \"" + Json.str(it, "title") + "\"";
                }
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("title", title == null || title.isEmpty() ? "Unknown" : title);
                t.put("url", url);
                t.put("source", source);
                t.put("added_by", (double) addedBy);
                t.put("timestamp", System.currentTimeMillis() / 1000.0);
                tracks.add(t);
                save(name, tracks, original);
                return null;
            } catch (Exception e) {
                return String.valueOf(e.getMessage());
            }
        }
    }

    /** Python's playlist-link import (add_to_playlist for each entry, same duplicate rule), but
     *  the file is read and written once. items are {link, title}. Returns {added, skipped}. */
    public int[] addAll(String name, List<String[]> items, String source, String addedBy) throws Exception {
        synchronized (EDIT_LOCK) {
            ensureDir();
            byte[] original = snapshot(file(name));
            List<Map<String, Object>> tracks = editable(name, original);
            java.util.Set<String> urls = new java.util.HashSet<>(), titles = new java.util.HashSet<>();
            for (Map<String, Object> it : tracks) {
                String eu = Json.str(it, "url").trim();
                String et = Json.str(it, "title").trim().toLowerCase(Locale.ROOT);
                if (!eu.isEmpty()) urls.add(eu);
                if (!et.isEmpty()) titles.add(et);
            }
            int added = 0, skipped = 0;
            double now = System.currentTimeMillis() / 1000.0;
            for (String[] e : items) {
                String url = e[0] == null ? "" : e[0].trim();
                String title = e[1] == null || e[1].isEmpty() ? "Unknown" : e[1];
                String nt = title.trim().toLowerCase(Locale.ROOT);
                if ((!url.isEmpty() && urls.contains(url)) || (!nt.isEmpty() && titles.contains(nt))) { skipped++; continue; }
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("title", title);
                t.put("url", url);
                t.put("source", source);
                t.put("added_by", addedBy);
                t.put("timestamp", now);
                tracks.add(t);
                if (!url.isEmpty()) urls.add(url);
                if (!nt.isEmpty()) titles.add(nt);
                added++;
            }
            save(name, tracks, original);
            return new int[]{added, skipped};
        }
    }

    /** Python remove_from_playlist: the removed track, or null when the number is wrong. */
    public Map<String, Object> remove(String name, int index) throws Exception {
        synchronized (EDIT_LOCK) {
            if (!dir.exists()) return null;
            byte[] original = snapshot(file(name));
            List<Map<String, Object>> tracks = editable(name, original);
            if (index < 0 || index >= tracks.size()) return null;
            Map<String, Object> removed = tracks.remove(index);
            save(name, tracks, original);
            return removed;
        }
    }

    public File path(String name) { return file(name); }

    private static byte[] snapshot(File file) throws java.io.IOException {
        try { return Compat.readAllBytes(file); }
        catch (java.io.FileNotFoundException e) {
            // FileNotFoundException can also mean permission denied. Require evidence it is absent.
            String[] names = file.getParentFile().list();
            if (names != null && !java.util.Arrays.asList(names).contains(file.getName())) return null;
            throw e;
        }
    }

    private static List<Map<String, Object>> editable(String name, byte[] original) throws java.io.IOException {
        List<Map<String, Object>> tracks = parse(original, true);
        if (tracks == null) throw new java.io.IOException("The playlist file " + name + ".json can't be read, so nothing was changed. "
                + "Fix or remove that file in the Parekoy playlist folder, or use another playlist name.");
        return tracks;
    }

    private void save(String name, List<Map<String, Object>> tracks, byte[] original) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("items", tracks);
        StringBuilder sb = new StringBuilder();
        write(sb, data, 0, null);
        File f = file(name);
        File tmp = File.createTempFile("playlist-", ".tmp", dir);
        try {
            try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                w.write(sb.toString());
            }
            if (!java.util.Arrays.equals(original, snapshot(f)))
                throw new java.io.IOException("The playlist changed while it was being edited. Try again.");
            if (!tmp.renameTo(f)) throw new Exception("can't save " + f.getName());
        } finally {
            tmp.delete();
        }
    }

    // ---------------------------------------------------------------- JSON like Python's json.dump(indent=4)

    @SuppressWarnings("unchecked")
    static void write(StringBuilder sb, Object v, int level, String key) {
        if (v == null) { sb.append("null"); return; }
        if (v instanceof String) { str(sb, (String) v); return; }
        if (v instanceof Boolean) { sb.append(((Boolean) v) ? "true" : "false"); return; }
        if (v instanceof Number) { num(sb, ((Number) v).doubleValue(), key); return; }
        if (v instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) v;
            if (m.isEmpty()) { sb.append("{}"); return; }
            sb.append("{\n");
            int i = 0;
            for (Map.Entry<String, Object> e : m.entrySet()) {
                indent(sb, level + 1);
                str(sb, e.getKey());
                sb.append(": ");
                write(sb, e.getValue(), level + 1, e.getKey());
                if (++i < m.size()) sb.append(',');
                sb.append('\n');
            }
            indent(sb, level);
            sb.append('}');
            return;
        }
        if (v instanceof List) {
            List<Object> a = (List<Object>) v;
            if (a.isEmpty()) { sb.append("[]"); return; }
            sb.append("[\n");
            for (int i = 0; i < a.size(); i++) {
                indent(sb, level + 1);
                write(sb, a.get(i), level + 1, null);
                if (i < a.size() - 1) sb.append(',');
                sb.append('\n');
            }
            indent(sb, level);
            sb.append(']');
            return;
        }
        str(sb, String.valueOf(v));
    }

    private static void indent(StringBuilder sb, int level) { for (int i = 0; i < level * 4; i++) sb.append(' '); }

    /** Numbers: Python writes added_by as an int and timestamp as a float (time.time()). */
    private static void num(StringBuilder sb, double d, String key) {
        if (Double.isNaN(d) || Double.isInfinite(d)) { sb.append("null"); return; }
        boolean integral = d == Math.rint(d) && Math.abs(d) < 1e15;
        if ("timestamp".equals(key)) {
            String s = new java.math.BigDecimal(Double.toString(d)).toPlainString();
            if (s.indexOf('.') < 0) s += ".0";
            sb.append(s);
        } else if (integral) {
            sb.append((long) d);
        } else {
            sb.append(new java.math.BigDecimal(Double.toString(d)).toPlainString());
        }
    }

    /** ensure_ascii=False: text stays as it is, only quotes, backslashes and control characters are escaped. */
    private static void str(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }
}
