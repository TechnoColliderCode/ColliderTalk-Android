package com.parekoy.bot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 1.1: what was playing, written down every few seconds, so a bot the phone closed (Infinix,
 *  Xiaomi and other phones that kill background apps) comes back with the same song at the
 *  same point and the same queue. Plain JSON, read back with {@link Json}. */
final class Resume {
    private Resume() { }

    /** A saved state older than this isn't resumed (the next start is a fresh one). */
    static final long MAX_AGE_MS = 12L * 60 * 60 * 1000;

    static String q(String s) {
        if (s == null) s = "";
        StringBuilder b = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** A request (queued, or the playing song turned back into one) as JSON. */
    static String item(Track t, double pos) {
        StringBuilder b = new StringBuilder("{");
        b.append("\"query\":").append(q(t.query));
        b.append(",\"title\":").append(q(t.title));
        b.append(",\"by\":").append(q(t.requestedBy));
        b.append(",\"source\":").append(q(t.source));
        b.append(",\"link\":").append(t.link ? 1 : 0);
        b.append(",\"bili\":").append(t.bili ? 1 : 0);
        b.append(",\"radio\":").append(t.directRadio ? 1 : 0);
        b.append(",\"keep\":").append(t.keepTitle ? 1 : 0);
        b.append(",\"pl\":").append(t.fromPlaylist ? 1 : 0);
        if (pos > 0) b.append(",\"pos\":").append(String.format(Locale.ROOT, "%.1f", pos));
        return b.append('}').toString();
    }

    /** The playing song as a request that finds the same video again by its link (stream links
     *  run out), starting where the listeners were. */
    static Track requestFor(Track cur, double pos) {
        String url = cur.webpageUrl == null ? "" : cur.webpageUrl.trim();
        Track r = Track.request(url.isEmpty() ? cur.query : url, cur.requestedBy);
        if (cur.radio) {
            r.directRadio = !url.isEmpty();
            r.title = cur.station == null || cur.station.isEmpty() ? cur.title : cur.station;
            r.source = "Radio";
        } else {
            r.link = !url.isEmpty();
            r.bili = cur.bili;
            r.title = cur.title;
            r.keepTitle = true;
            r.source = cur.source;
            if (!cur.live && pos > 1) r.startAt = pos;
        }
        r.requestedUid = 0; // TeamTalk user ids change after a reconnect
        return r;
    }

    /** The small part written every few seconds: the song, its position, and which saved queue goes with it. */
    static String state(Track current, double pos, long queueSig, int pmIndex, long now) {
        return state(current, pos, queueSig, pmIndex, now, null);
    }

    /** 1.9.2: also the channel the bot is in, so a bot the phone closed comes back to it. */
    static String state(Track current, double pos, long queueSig, int pmIndex, long now, String channel) {
        StringBuilder b = new StringBuilder("{\"v\":2,\"savedAt\":").append(now);
        if (channel != null && !channel.isEmpty() && !channel.equals("/")) b.append(",\"chan\":").append(q(channel));
        b.append(",\"pmIndex\":").append(pmIndex);
        b.append(",\"queueSig\":\"").append(Long.toHexString(queueSig)).append('"');
        if (current != null) {
            Track r = requestFor(current, pos);
            b.append(",\"current\":").append(item(r, r.startAt));
        }
        return b.append('}').toString();
    }

    /** The queue, written only when it changes (a 5,000-song playlist is about 1 MB). */
    static String queue(List<Track> queue, long queueSig) {
        StringBuilder b = new StringBuilder(64 + queue.size() * 160);
        b.append("{\"queueSig\":\"").append(Long.toHexString(queueSig)).append("\",\"queue\":[");
        for (int i = 0; i < queue.size(); i++) {
            if (i > 0) b.append(',');
            b.append(item(queue.get(i), 0));
        }
        return b.append("]}").toString();
    }

    /** Changes when a song is added, removed or moved (cheap: no text is built). */
    static long signature(List<Track> queue) {
        long h = 1125899906842597L + queue.size();
        for (Track t : queue) h = 31 * h + System.identityHashCode(t);
        return h;
    }

    static Track fromItem(Object o) {
        if (!(o instanceof Map)) return null;
        String query = Json.str(o, "query");
        if (query.trim().isEmpty()) return null;
        Track t = Track.request(query, Json.str(o, "by"));
        String title = Json.str(o, "title");
        if (!title.isEmpty()) t.title = title;
        String source = Json.str(o, "source");
        if (!source.isEmpty()) t.source = source;
        t.link = Json.num(o, "link") == 1;
        t.bili = Json.num(o, "bili") == 1;
        t.directRadio = Json.num(o, "radio") == 1;
        t.keepTitle = Json.num(o, "keep") == 1;
        t.fromPlaylist = Json.num(o, "pl") == 1;
        double pos = Json.num(o, "pos");
        if (pos > 0 && !Double.isNaN(pos)) t.startAt = pos;
        return t;
    }

    /** The saved state, or null when there's none, it's broken, or it's too old. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(String text, long now) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            Object o = Json.parse(text);
            if (!(o instanceof Map)) return null;
            Map<String, Object> m = (Map<String, Object>) o;
            double at = Json.num(m, "savedAt");
            if (Double.isNaN(at) || now - (long) at > MAX_AGE_MS) return null;
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    /** The saved queue that belongs with the saved song (empty if they don't match). */
    static List<Track> queueOf(Map<String, Object> m, String queueText) {
        List<Track> out = new ArrayList<>();
        if (queueText == null || queueText.trim().isEmpty()) return out;
        Object qm;
        try { qm = Json.parse(queueText); } catch (Exception e) { return out; }
        if (!Json.str(qm, "queueSig").equals(Json.str(m, "queueSig"))) return out;
        Object q = qm instanceof Map ? ((Map<?, ?>) qm).get("queue") : null;
        if (q instanceof List) for (Object o : (List<?>) q) {
            Track t = fromItem(o);
            if (t != null) out.add(t);
        }
        return out;
    }
}
