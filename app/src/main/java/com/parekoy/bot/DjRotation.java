package com.parekoy.bot;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Recent DJ rotation history, stored per bot so it survives session and process restarts.
 *
 *  2.0: every entry carries the time it was last played, so a repeat window can be enforced.
 *  Before this, "played" meant "played ever", so a thin slot cycled the same handful of songs
 *  forever: the five it managed to find came back as soon as the queue emptied.
 */
final class DjRotation {
    /** Older entries are forgotten, which also keeps the file from growing without bound. */
    static final long KEEP_MS = 30L * 24 * 3600 * 1000;

    private final Map<String, Long> videoIds = new LinkedHashMap<>();
    private final Map<String, Long> songTitles = new LinkedHashMap<>();
    private final File store;
    private final Consumer<String> log;

    DjRotation() { this(null, null); }

    DjRotation(File store) { this(store, null); }

    DjRotation(File store, Consumer<String> log) {
        this.store = store;
        this.log = log == null ? s -> { } : log;
        load();
    }

    synchronized boolean contains(YouTube.MixEntry entry) {
        return entry != null && (videoIds.containsKey(entry.id) || matched(entry) != null);
    }

    /** 2.0: true when this track was played less than windowMs ago, so it must not come back yet. */
    synchronized boolean recent(YouTube.MixEntry entry, long windowMs) {
        if (entry == null) return false;
        long now = System.currentTimeMillis();
        Long byId = entry.id == null ? null : videoIds.get(entry.id);
        if (byId != null && now - byId < windowMs) return true;
        String key = matched(entry);
        if (key == null) return false;
        Long byTitle = songTitles.get(key);
        return byTitle != null && now - byTitle < windowMs;
    }

    /** 2.1: when this entry was last played, 0 if never. The newest of its id and title keys, so
     *  "least recently played" is exact rather than guessed. */
    synchronized long lastPlayed(YouTube.MixEntry entry) {
        if (entry == null) return 0L;
        long t = 0L;
        Long byId = entry.id == null ? null : videoIds.get(entry.id);
        if (byId != null) t = byId;
        for (String k : SongKey.keys(entry.title, entry.channel)) {
            Long v = songTitles.get(k);
            if (v != null && v > t) t = v;
        }
        return t;
    }

    /** The title key of this entry that is already known, or null. */
    private String matched(YouTube.MixEntry entry) {
        for (String k : SongKey.keys(entry.title, entry.channel)) if (songTitles.containsKey(k)) return k;
        return null;
    }

    synchronized void remember(YouTube.MixEntry entry) {
        if (entry == null || entry.id == null || entry.id.isEmpty()) return;
        long now = System.currentTimeMillis();
        boolean changed = !Long.valueOf(now).equals(videoIds.put(entry.id, now));
        for (String k : SongKey.keys(entry.title, entry.channel)) {
            Long old = songTitles.put(k, now);
            if (old == null || old != now) changed = true;
        }
        if (changed) save();
    }

    synchronized int size() { return videoIds.size(); }

    private void load() {
        if (store == null || !store.isFile()) return;
        try {
            byte[] bytes;
            try (FileInputStream in = new FileInputStream(store)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n);
                bytes = out.toByteArray();
            }
            Object parsed = Json.parseComplete(new String(bytes, StandardCharsets.UTF_8));
            if (!(parsed instanceof Map)) throw new IllegalArgumentException("history is not an object");
            Map<?, ?> root = (Map<?, ?>) parsed;
            read(root.get("videoIds"), videoIds);
            read(root.get("songTitles"), songTitles);
        } catch (Exception e) {
            log.accept("DJ history could not be read: " + e.getMessage());
        }
    }

    /** Accepts both shapes: the old array of names (no time, treated as long ago) and the new
     *  object of name -> time. A history written before 2.0 must not block everything forever. */
    private static void read(Object value, Map<String, Long> into) {
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                if (item instanceof String && !((String) item).isEmpty()) into.put((String) item, 0L);
            }
        } else if (value instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!(e.getKey() instanceof String) || ((String) e.getKey()).isEmpty()) continue;
                long t = 0L;
                if (e.getValue() instanceof Double) t = ((Double) e.getValue()).longValue();
                else if (e.getValue() instanceof String) {
                    try { t = Long.parseLong((String) e.getValue()); } catch (NumberFormatException ignored) { }
                }
                into.put((String) e.getKey(), t);
            }
        }
    }

    private void save() {
        if (store == null) return;
        long cutoff = System.currentTimeMillis() - KEEP_MS;
        videoIds.entrySet().removeIf(e -> e.getValue() < cutoff);
        songTitles.entrySet().removeIf(e -> e.getValue() < cutoff);
        File parent = store.getAbsoluteFile().getParentFile();
        File tmp = new File(store.getPath() + ".tmp");
        try {
            if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory())
                throw new java.io.IOException("can't create history folder");
            StringBuilder json = new StringBuilder("{\"videoIds\":{");
            appendTimes(json, videoIds);
            json.append("},\"songTitles\":{");
            appendTimes(json, songTitles);
            json.append("}}");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(store)) {
                File backup = new File(store.getPath() + ".bak");
                if (backup.exists() && !backup.delete()) throw new java.io.IOException("can't remove stale history backup");
                boolean hadOld = store.isFile();
                if (hadOld && !store.renameTo(backup)) throw new java.io.IOException("can't preserve old DJ history");
                if (!tmp.renameTo(store)) {
                    if (hadOld) backup.renameTo(store);
                    throw new java.io.IOException("can't replace DJ history");
                }
                if (hadOld) backup.delete();
            }
        } catch (Exception e) {
            tmp.delete();
            log.accept("DJ history could not be saved: " + e.getMessage());
        }
    }

    private static void appendTimes(StringBuilder out, Map<String, Long> values) {
        boolean first = true;
        for (Map.Entry<String, Long> e : values.entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append('"');
            quote(out, e.getKey());
            out.append("\":").append(e.getValue());
        }
    }

    private static void quote(StringBuilder out, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
    }

    static File storeFile(File dataDir, String host, int port) {
        String identity = (host == null ? "" : host.trim().toLowerCase(java.util.Locale.ROOT)) + ":" + port;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (int i = 0; i < 16; i++) name.append(String.format("%02x", digest[i]));
            return new File(new File(dataDir, "dj-history"), name + ".json");
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
