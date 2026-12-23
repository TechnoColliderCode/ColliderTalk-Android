package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.9, fl: Filo (ifilo.net, an Iranian video site like Aparat; free, no account). Read through the
 * same public API its own search page uses (POST /api/v2/videos/search/&lt;words&gt;), and a video
 * page's schema.org data (contentUrl) for the stream. Streams are plain HLS with no encryption,
 * on Filo's CDN (moon/sun/fire.ifilo.net, sent on to *.cdn.ir). Every quality has the same sound
 * (AAC, 44.1 kHz, about 130 kbps, checked on 144p, 360p and 720p), so the bot takes the smallest
 * picture: the least data for the same sound. yt-dlp's generic extractor is the fallback.
 */
public final class Filo {
    private Filo() { }

    static final String UA = Bilibili.UA;
    private static final Pattern LINK = Pattern.compile(
            "(?i)(?:https?://)?(?:www\\.|m\\.)?ifilo\\.net/(?:v|embed|video)/(?!playlist\\b|videoMaker\\b)([A-Za-z0-9]{4,16})");
    private static final Pattern LD = Pattern.compile("\"contentUrl\"\\s*:\\s*\"([^\"]+)\"");
    /** 1.9.1: the page's own player data (window.__SSR_VIDEO__): the stream Filo's player plays. */
    private static final Pattern SSR = Pattern.compile("window\\.__SSR_VIDEO__\\s*=\\s*\\{(.*?)\\}\\s*;?\\s*</script>", Pattern.DOTALL);
    private static final Pattern SSR_CODE = Pattern.compile("\"videoCode\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern SSR_STREAM = Pattern.compile("\"streamUrl\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern SSR_VIDEO = Pattern.compile("\"videoUrl\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern SSR_TITLE = Pattern.compile("\"title\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern SSR_DUR = Pattern.compile("\"duration\"\\s*:\\s*(\\d+)");
    private static final Pattern LD_NAME = Pattern.compile("\"@type\"\\s*:\\s*\"VideoObject\"[^}]*?\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern LD_DUR = Pattern.compile("\"duration\"\\s*:\\s*\"PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?\"");
    private static final Pattern OG_TITLE = Pattern.compile("<meta[^>]+property=\"og:title\"[^>]+content=\"([^\"]*)\"");

    /** Stream links from the last searches, by video code, so a result starts without a page load. */
    private static final Map<String, String[]> SEEN = new LinkedHashMap<String, String[]>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String[]> e) { return size() > 200; }
    };

    public static final class Result {
        public final String code, title, uploader, url;
        public final double duration;
        Result(String code, String title, String uploader, double duration) {
            this.code = code; this.title = title; this.uploader = uploader; this.duration = duration;
            this.url = "https://ifilo.net/v/" + code;
        }
    }

    /** A Filo video link, made plain (https://ifilo.net/v/CODE); null if it isn't one. */
    public static String link(String q) {
        if (q == null) return null;
        Matcher m = LINK.matcher(q.trim());
        return m.find() ? "https://ifilo.net/v/" + m.group(1) : null;
    }

    static String code(String link) {
        Matcher m = LINK.matcher(link);
        return m.find() ? m.group(1) : null;
    }

    // ------------------------------------------------------------------ search

    /** Filo's videos for the words, in Filo's own order (up to 20). */
    public static List<Result> search(String query) throws Exception {
        String body = post("https://ifilo.net/api/v2/videos/search/" + enc(query.trim()), "{\"page\":1}");
        Object d = Json.parse(body);
        List<Result> out = new ArrayList<>();
        Object items = d instanceof Map ? ((Map<?, ?>) d).get("items") : null;
        if (!(items instanceof List)) return out;
        for (Object o : (List<?>) items) {
            String code = Json.str(o, "video_code");
            String url = Json.str(o, "url");
            if (code.isEmpty()) continue;
            if ("0".equals(Json.str(o, "active"))) continue;
            Result r = new Result(code, Json.str(o, "title").trim(), Json.str(o, "sender_name"), Json.num(o, "duration"));
            if (url.startsWith("http")) synchronized (SEEN) { SEEN.put(code, new String[]{url, r.title, r.uploader, String.valueOf(r.duration)}); }
            out.add(r);
            if (out.size() >= 20) break;
        }
        return out;
    }

    // ------------------------------------------------------------------ playing a link

    /** The video behind a Filo link, with the sound stream ffmpeg plays. */
    public static Track resolve(Platform pf, String link) throws Exception {
        long t0 = System.currentTimeMillis();
        Track t;
        try {
            t = resolveOwn(link);
        } catch (Exception e) {
            String why = e.getMessage() == null ? e.toString() : e.getMessage();
            if (why.startsWith("!")) throw new Exception(why.substring(1));   // a clear answer from Filo: no point in yt-dlp
            if (pf != null) pf.log("Filo: " + why + "; trying yt-dlp");
            try {
                t = YouTube.resolve(pf, link, false);
            } catch (Exception e2) {
                throw new Exception(why);
            }
        }
        t.webpageUrl = link;
        t.query = link;
        t.source = "Filo";
        t.lookupMs = System.currentTimeMillis() - t0;
        t.resolvedAt = System.currentTimeMillis();
        return t;
    }

    /**
     * 1.9.1: many Filo videos didn't play in 1.9. A search result's "url" is built from the video's
     * own code, but for a video that Filo matched to an earlier upload of the same file, the stream
     * lives under that earlier upload's code and the search's url answers 404. The video's page
     * has the stream its player really plays (window.__SSR_VIDEO__.streamUrl, also its
     * schema.org contentUrl) and the plain MP4 (videoUrl). So: the search's url when it works, else
     * the page's stream, else the page's MP4.
     */
    private static Track resolveOwn(String link) throws Exception {
        String code = code(link);
        if (code == null) throw new Exception("!not a Filo link");
        String title = code, uploader = "";
        double dur = 0;
        String[] seen;
        synchronized (SEEN) { seen = SEEN.get(code); }
        List<String> tries = new ArrayList<>();
        if (seen != null) {
            tries.add(seen[0]); title = seen[1]; uploader = seen[2];
            try { dur = Double.parseDouble(seen[3]); } catch (Exception ignored) { }
        }
        Exception last = null;
        boolean pageRead = false;
        for (int round = 0; round < 2; round++) {
            for (String u : tries) {
                try {
                    String stream = u.contains(".m3u8") ? smallest(u) : u;
                    Track t = new Track();
                    t.id = "";
                    t.title = title.trim();
                    t.uploader = uploader;
                    t.duration = dur;
                    t.streamUrl = stream;
                    t.userAgent = UA;
                    return t;
                } catch (Exception e) {
                    // a refusal from Filo's CDN (only in Iran) is the same for every link: say it now
                    if (String.valueOf(e.getMessage()).startsWith("!Filo's server refused")) throw e;
                    last = e;
                }
            }
            if (pageRead) break;
            pageRead = true;
            String page;
            try {
                page = Aparat.get("https://ifilo.net/v/" + code, null);
            } catch (Exception e) {
                if (String.valueOf(e.getMessage()).contains("404")) throw new Exception("!this Filo video doesn't exist or was removed");
                if (last != null) throw last;
                throw e;
            }
            String[] p = fromPage(page, code);
            tries = new ArrayList<>();
            for (int i = 0; i < 2; i++) if (!p[i].isEmpty() && (seen == null || !p[i].equals(seen[0]))) tries.add(p[i]);
            if (!p[2].isEmpty()) title = p[2];
            if (dur <= 0 && !p[3].isEmpty()) try { dur = Double.parseDouble(p[3]); } catch (Exception ignored) { }
            if (tries.isEmpty()) {
                if (last != null) throw last;
                throw new Exception("!Filo gave no stream for this video (it may be private, removed or still processing)");
            }
        }
        throw last != null ? last : new Exception("!Filo gave no stream for this video");
    }

    /** {stream, mp4, title, seconds} from a video page ("" for what it doesn't have). */
    static String[] fromPage(String page, String code) {
        String stream = "", mp4 = "", title = "", dur = "";
        Matcher ssr = SSR.matcher(page);
        if (ssr.find()) {
            String js = ssr.group(1);
            Matcher c = SSR_CODE.matcher(js);
            if (!c.find() || c.group(1).equals(code) || c.group(1).isEmpty()) {
                Matcher m = SSR_STREAM.matcher(js);
                if (m.find()) stream = unjson(m.group(1));
                m = SSR_VIDEO.matcher(js);
                if (m.find()) mp4 = unjson(m.group(1));
                m = SSR_TITLE.matcher(js);
                if (m.find()) title = unjson(m.group(1));
                m = SSR_DUR.matcher(js);
                if (m.find()) dur = m.group(1);
            }
        }
        if (stream.isEmpty() && mp4.isEmpty()) {
            Matcher m = LD.matcher(page);
            if (m.find()) stream = unjson(m.group(1));
        }
        if (title.isEmpty()) {
            Matcher n = LD_NAME.matcher(page);
            if (n.find()) title = unjson(n.group(1));
            else {
                Matcher og = OG_TITLE.matcher(page);
                if (og.find()) title = og.group(1).replaceFirst("\\s*-\\s*\u0641\u06cc\u0644\u0648\\s*$", "");
            }
        }
        if (dur.isEmpty()) {
            Matcher dm = LD_DUR.matcher(page);
            if (dm.find()) dur = String.valueOf(num(dm.group(1)) * 3600 + num(dm.group(2)) * 60 + num(dm.group(3)));
        }
        if (!stream.startsWith("http")) stream = "";
        if (!mp4.startsWith("http")) mp4 = "";
        return new String[]{stream, mp4, title, dur};
    }

    /** The smallest picture of a master playlist (they all have the same sound); the master itself
     *  when it can't be read as one. Throws a clear message when Filo's CDN refuses it. */
    static String smallest(String master) throws Exception {
        String body;
        try {
            body = Aparat.get(master, null);
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("403") || m.contains("451")) throw new Exception("!Filo's server refused this video from here (" + m.replace("HTTP Error ", "error ") + "); it may be available only in Iran");
            if (m.contains("404")) throw new Exception("!Filo has no stream for this video any more (404)");
            throw e;
        }
        if (!body.startsWith("#EXTM3U")) return master;
        // 1.9.1: the variants from the smallest up; one whose playlist Filo lost (404) is skipped,
        // as some videos list a 144p that isn't there
        List<long[]> order = new ArrayList<>();
        List<String> uris = new ArrayList<>();
        String[] lines = body.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue;
            Matcher bw = Pattern.compile("BANDWIDTH=(\\d+)").matcher(lines[i]);
            long b = bw.find() ? Long.parseLong(bw.group(1)) : Long.MAX_VALUE - 1;
            String uri = i + 1 < lines.length ? lines[i + 1].trim() : "";
            if (uri.isEmpty() || uri.startsWith("#")) continue;
            order.add(new long[]{b, uris.size()});
            uris.add(uri);
        }
        if (uris.isEmpty()) return master;   // a media playlist already
        order.sort((x, y) -> Long.compare(x[0], y[0]));
        Exception last = null;
        for (long[] o : order) {
            String u = new URL(new URL(master), uris.get((int) o[1])).toString();
            try {
                String v = Aparat.get(u, null);
                if (v.startsWith("#EXTM3U")) return u;
            } catch (Exception e) {
                last = e;
            }
        }
        throw new Exception("none of this video's streams answer" + (last == null ? "" : " (" + last.getMessage() + ")"));
    }

    // ------------------------------------------------------------------ helpers

    static String post(String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("Content-Type", "application/json");
        try {
            try (OutputStream o = c.getOutputStream()) { o.write(json.getBytes(StandardCharsets.UTF_8)); }
            int code = c.getResponseCode();
            if (code >= 400) throw new Exception("HTTP Error " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (java.net.SocketTimeoutException e) {
            throw new Exception("no answer from Filo (it may be slow or blocked from here)");
        } catch (java.net.UnknownHostException e) {
            throw new Exception("can't reach Filo");
        } finally {
            c.disconnect();
        }
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    }

    private static int num(String s) { return s == null ? 0 : Integer.parseInt(s); }

    static String unjson(String s) {
        try {
            Object o = Json.parse("\"" + s + "\"");
            return o instanceof String ? (String) o : s;
        } catch (Exception e) {
            return s.replace("\\/", "/");
        }
    }
}
