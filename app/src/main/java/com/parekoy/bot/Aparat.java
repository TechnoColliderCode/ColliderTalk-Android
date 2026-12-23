package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.3, ap: Aparat (aparat.com, Iran's video site) and Aparat Music (aparatmusic.com, its
 * separate music site, with plain MP3 songs). Both are read through the public APIs their own
 * web pages use. yt-dlp's Aparat extractor no longer works (aparat.com became a script page and
 * yt-dlp 2025.x fails with "Unable to extract og:title"), so the stream links come from the API
 * too; yt-dlp is only tried when the API fails, in case a later yt-dlp fixes it.
 */
public final class Aparat {
    private Aparat() { }

    static final String UA = Bilibili.UA;
    private static final Pattern VIDEO_LINK = Pattern.compile(
            "(?i)(?:https?://)?(?:www\\.|m\\.)?aparat\\.com/(?:v/|video/video/embed/videohash/|embed/)([A-Za-z0-9]{3,16})");
    private static final Pattern MUSIC_LINK = Pattern.compile(
            "(?i)(?:https?://)?(?:www\\.)?aparatmusic\\.com/tracks?/([A-Za-z0-9]{4,12})(?=[-/?#]|$)");
    /** Aparat Music's API wants its web app's version; it answers 426 to an old one. */
    private static volatile String musicVersion = "1.0.9";
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "aparat");
        t.setDaemon(true);
        return t;
    });

    public static final class Result {
        public final String title, url, uploader;
        public final double duration;
        public final boolean music;
        final String hay;   // the words a song has besides its title: its Latin slug and the singers'
        Result(String title, String url, String uploader, double duration, boolean music, String hay) {
            this.title = title; this.url = url; this.uploader = uploader; this.duration = duration; this.music = music;
            this.hay = hay;
        }
    }

    /** An Aparat or Aparat Music link, made plain; null if it isn't one. */
    public static String link(String q) {
        if (q == null) return null;
        Matcher m = MUSIC_LINK.matcher(q.trim());
        if (m.find()) return "https://aparatmusic.com/tracks/" + m.group(1);
        m = VIDEO_LINK.matcher(q.trim());
        if (m.find()) return "https://www.aparat.com/v/" + m.group(1);
        return null;
    }

    static boolean isMusic(String link) { return link != null && link.contains("aparatmusic.com/"); }

    /** The source name shown in st and saved in playlists. */
    static String sourceOf(String link) { return isMusic(link) ? "Aparat Music" : "Aparat"; }

    // ------------------------------------------------------------------ search

    /**
     * ap's results: Aparat Music songs whose title or singer has every search word come first
     * (up to 5, these are real songs), then Aparat videos (up to 10). When no song fits every
     * word, Aparat Music's own top 3 go after the videos. Both sites are asked at the same time.
     */
    public static List<Result> search(String query, StringBuilder note) throws Exception {
        Future<List<Result>> fm = POOL.submit(() -> searchMusic(query));
        Future<List<Result>> fv = POOL.submit(() -> searchVideos(query));
        List<Result> music = null, videos = null;
        String errM = null, errV = null;
        try { music = fm.get(25, TimeUnit.SECONDS); } catch (Exception e) { errM = msg(e); }
        try { videos = fv.get(25, TimeUnit.SECONDS); } catch (Exception e) { errV = msg(e); }
        if (music == null && videos == null) throw new Exception(errV != null ? errV : errM);
        if (note != null) {
            if (errM != null) note.append("Aparat Music: ").append(errM).append("; ");
            if (errV != null) note.append("Aparat: ").append(errV).append("; ");
        }
        List<Result> fit = new ArrayList<>(), rest = new ArrayList<>();
        if (music != null) {
            List<String> words = words(query);
            for (Result r : music) {
                if (words.isEmpty()) break;
                String hay = norm(r.title + " " + r.uploader + " " + r.hay);
                boolean all = true;
                for (String w : words) if (!hay.contains(w)) { all = false; break; }
                if (all) { if (fit.size() < 5) fit.add(r); }
                else if (rest.size() < 3) rest.add(r);
            }
        }
        // Aparat's text search never comes back empty: for words it doesn't know (ap xqzvbnkplmw)
        // it still sends 40 random videos. So a video or a leftover song only counts when its title,
        // channel, tags or description has at least one of the search words; the ones with the most
        // words go first (in Aparat's order otherwise). Nothing left means "No results".
        List<String> words = words(query);
        List<Result> out = new ArrayList<>(fit);
        if (videos != null) {
            List<Result> good = new ArrayList<>();
            List<Integer> score = new ArrayList<>();
            for (Result v : videos) {
                int s = hits(words, v);
                if (s == 0) continue;
                int at = good.size();
                while (at > 0 && score.get(at - 1) < s) at--;
                good.add(at, v);
                score.add(at, s);
            }
            for (int i = 0; i < good.size() && i < 10; i++) out.add(good.get(i));
        }
        if (fit.isEmpty()) for (Result r : rest) if (hits(words, r) > 0) out.add(r);
        return out;
    }

    /**
     * 1.7, ap: Aparat videos only, like a YouTube search (testers found ap only played Aparat Music,
     * because its songs always came first). Up to 20 videos that have at least one search word,
     * the ones with the most words first, in Aparat's order otherwise.
     */
    public static List<Result> searchVideosOnly(String query) throws Exception {
        List<Result> videos;
        try {
            videos = searchVideos(query);
        } catch (Exception e) {
            throw new Exception("Aparat couldn't be searched: " + msg(e));
        }
        List<String> words = words(query);
        List<Result> good = new ArrayList<>();
        List<Integer> score = new ArrayList<>();
        for (Result v : videos) {
            int s = hits(words, v);
            if (s == 0) continue;
            int at = good.size();
            while (at > 0 && score.get(at - 1) < s) at--;
            good.add(at, v);
            score.add(at, s);
        }
        return good.size() > 20 ? new ArrayList<>(good.subList(0, 20)) : good;
    }

    /** 1.7, apm: Aparat Music songs only. Songs with every search word first, then the others that
     *  have at least one, up to 15. */
    public static List<Result> searchMusicOnly(String query) throws Exception {
        List<Result> music;
        try {
            music = searchMusic(query);
        } catch (Exception e) {
            throw new Exception("Aparat Music couldn't be searched: " + msg(e));
        }
        List<String> words = words(query);
        List<Result> fit = new ArrayList<>(), rest = new ArrayList<>();
        for (Result r : music) {
            String hay = norm(r.title + " " + r.uploader + " " + r.hay);
            boolean all = !words.isEmpty();
            for (String w : words) if (!hay.contains(w)) { all = false; break; }
            if (all) fit.add(r);
            else if (hits(words, r) > 0) rest.add(r);
        }
        fit.addAll(rest);
        return fit.size() > 15 ? new ArrayList<>(fit.subList(0, 15)) : fit;
    }

    /** How many of the search words a result has (words of one letter only count when that's all there is). */
    static int hits(List<String> words, Result r) {
        String hay = " " + norm(r.title + " " + r.uploader + " " + r.hay) + " ";
        boolean longOnes = false;
        for (String w : words) if (w.length() > 1) { longOnes = true; break; }
        int n = 0;
        for (String w : words) {
            if (longOnes && w.length() < 2) continue;
            if (hay.contains(w)) n++;
        }
        return n;
    }

    static List<Result> searchMusic(String query) throws Exception {
        String body = musicGet("/api/v1/search/tracks?q=" + enc(query));
        Object d;
        // an answer this build cannot read is a failed lookup, not an empty one: the caller says so
        // instead of reporting "No results" for a server problem. The reason is ours; the payload is
        // never logged.
        try { d = Json.parse(body); }
        catch (RuntimeException bad) { throw new Exception("Aparat Music sent an answer this build cannot read"); }
        List<Result> out = new ArrayList<>();
        if (!(d instanceof List)) return out;
        for (Object o : (List<?>) d) {
            String id = Json.str(o, "id");
            String type = Json.str(o, "type");
            if (id.isEmpty() || !(type.isEmpty() || "track".equals(type))) continue;
            StringBuilder names = new StringBuilder(), slugs = new StringBuilder(Json.str(o, "slug"));
            Object arts = ((Map<?, ?>) o).get("artists");
            if (arts instanceof List) for (Object a : (List<?>) arts) {
                if (names.length() > 0) names.append(", ");
                names.append(Json.str(a, "name"));
                slugs.append(' ').append(Json.str(a, "slug"));
            }
            out.add(new Result(Json.str(o, "title"), "https://aparatmusic.com/tracks/" + id, names.toString(),
                    Json.num(o, "duration"), true, slugs.toString().replace('-', ' ')));
        }
        return out;
    }

    static List<Result> searchVideos(String query) throws Exception {
        String body = get("https://www.aparat.com/api/fa/v1/video/video/search/text/" + enc(query), null);
        Object d;
        try { d = Json.parse(body); }
        catch (RuntimeException bad) { throw new Exception("Aparat sent an answer this build cannot read"); }
        List<Result> out = new ArrayList<>();
        Object inc = d instanceof Map ? ((Map<?, ?>) d).get("included") : null;
        if (!(inc instanceof List)) return out;
        for (Object o : (List<?>) inc) {
            if (!"Video".equals(Json.str(o, "type"))) continue;
            Object a = ((Map<?, ?>) o).get("attributes");
            String uid = Json.str(a, "uid");
            if (uid.isEmpty()) continue;
            out.add(new Result(Json.str(a, "title"), "https://www.aparat.com/v/" + uid, Json.str(a, "sender_name"),
                    Json.num(a, "duration"), false,
                    Json.str(a, "username") + " " + Json.str(a, "tags") + " " + Json.str(a, "description")));
        }
        return out;
    }

    // ------------------------------------------------------------------ playing a link

    /** The song or video behind an Aparat or Aparat Music link, with a stream ffmpeg can play. */
    public static Track resolve(Platform pf, String link) throws Exception {
        long t0 = System.currentTimeMillis();
        Track t;
        try {
            t = isMusic(link) ? resolveMusic(link) : resolveVideo(link);
        } catch (Exception e) {
            if (pf != null) pf.log("Aparat API: " + msg(e) + "; trying yt-dlp");
            try {
                t = YouTube.resolve(pf, link, false);
            } catch (Exception e2) {
                throw new Exception(msg(e));
            }
        }
        t.webpageUrl = link;
        t.query = link;
        t.source = sourceOf(link);
        t.lookupMs = System.currentTimeMillis() - t0;
        t.resolvedAt = System.currentTimeMillis();
        return t;
    }

    private static Track resolveMusic(String link) throws Exception {
        Matcher m = MUSIC_LINK.matcher(link);
        if (!m.find()) throw new Exception("not an Aparat Music link");
        Object o;
        try { o = Json.parse(musicGet("/api/v1/tracks/" + m.group(1))); }
        catch (RuntimeException bad) { throw new Exception("Aparat Music sent an answer this build cannot read"); }
        String url = Json.str(o, "url");
        if (url.isEmpty() || !url.startsWith("http")) {
            String e = Json.str(o, "error");
            throw new Exception(e.isEmpty() ? "Aparat Music has no file for this song" : "Aparat Music: " + e);
        }
        Track t = new Track();
        t.id = "";
        t.title = Json.str(o, "title");
        StringBuilder names = new StringBuilder();
        Object arts = o instanceof Map ? ((Map<?, ?>) o).get("artists") : null;
        if (arts instanceof List) for (Object a : (List<?>) arts) {
            if (names.length() > 0) names.append(", ");
            names.append(Json.str(a, "name"));
        }
        t.uploader = names.toString();
        if (t.uploader.length() > 0 && !t.title.contains(t.uploader)) t.title = t.uploader + " - " + t.title;
        t.duration = Json.num(o, "duration");
        t.streamUrl = url;
        t.userAgent = UA;
        return t;
    }

    private static Track resolveVideo(String link) throws Exception {
        Matcher m = VIDEO_LINK.matcher(link);
        if (!m.find()) throw new Exception("not an Aparat link");
        String body;
        try {
            body = get("https://www.aparat.com/api/fa/v1/video/video/show/videohash/" + m.group(1), null);
        } catch (Exception e) {
            if (msg(e).contains("404")) throw new Exception("this Aparat video doesn't exist or was removed");
            throw e;
        }
        Object d;
        try { d = Json.parse(body); }
        catch (RuntimeException bad) { throw new Exception("Aparat sent an answer this build cannot read"); }
        Object data = d instanceof Map ? ((Map<?, ?>) d).get("data") : null;
        Object a = data instanceof Map ? ((Map<?, ?>) data).get("attributes") : null;
        if (a == null) throw new Exception("this Aparat video doesn't exist or was removed");
        // The 720p and 1080p files have 128 kbps sound, 360p and 480p 96 kbps, smaller ones
        // 40 kbps at 22 kHz: take 720p, else the best there is up to 1080p.
        String best = null;
        int bestRank = -1;
        Object all = ((Map<?, ?>) a).get("file_link_all");
        if (all instanceof List) for (Object f : (List<?>) all) {
            Object urls = ((Map<?, ?>) f).get("urls");
            if (!(urls instanceof List) || ((List<?>) urls).isEmpty()) continue;
            String u = String.valueOf(((List<?>) urls).get(0));
            int p = 0;
            Matcher pm = Pattern.compile("(\\d+)p").matcher(Json.str(f, "profile"));
            if (pm.find()) p = Integer.parseInt(pm.group(1));
            int rank = p == 720 ? 10000 : (p > 720 ? 5000 - p : p);
            if (rank > bestRank) { bestRank = rank; best = u; }
        }
        boolean live = false;
        if (best == null) {
            String hls = Json.str(a, "hls_link");
            if (hls.startsWith("http")) best = hls;
            String fl = Json.str(a, "file_link");
            if (best == null && fl.startsWith("http")) best = fl;
            live = "1".equals(Json.str(a, "live")) || "true".equals(Json.str(a, "live"));
        }
        if (best == null) throw new Exception("Aparat gave no file for this video (it may still be processing)");
        Track t = new Track();
        t.id = "";
        t.title = Json.str(a, "title");
        t.uploader = Json.str(a, "sender_name");
        t.duration = Json.num(a, "duration");
        t.streamUrl = best;
        t.userAgent = UA;
        t.live = live;
        return t;
    }

    // ------------------------------------------------------------------ helpers

    private static String musicGet(String path) throws Exception {
        try {
            return get("https://aparatmusic.com" + path, musicVersion);
        } catch (Exception e) {
            if (!msg(e).contains("426")) throw e;
            String v = findMusicVersion();
            if (v == null || v.equals(musicVersion)) throw new Exception("Aparat Music wants a newer app version");
            musicVersion = v;
            return get("https://aparatmusic.com" + path, musicVersion);
        }
    }

    /** Aparat Music's web app keeps its version in one of its scripts (vs="1.0.9"). */
    private static String findMusicVersion() {
        try {
            String home = get("https://aparatmusic.com/", null);
            Matcher m = Pattern.compile("/assets/[A-Za-z0-9_.-]+\\.js").matcher(home);
            List<String> js = new ArrayList<>();
            while (m.find()) if (!js.contains(m.group())) js.add(m.group());
            js.sort((x, y) -> Boolean.compare(!x.contains("nonce") && !x.contains("index"), !y.contains("nonce") && !y.contains("index")));
            for (int i = 0; i < js.size() && i < 12; i++) {
                String s = get("https://aparatmusic.com" + js.get(i), null);
                Matcher h = Pattern.compile("\"X-WEB-VERSION\",(\\w+)").matcher(s);
                if (!h.find()) continue;
                Matcher v = Pattern.compile("\\b" + Pattern.quote(h.group(1)) + "=\"(\\d+(?:\\.\\d+)+)\"").matcher(s);
                if (v.find()) return v.group(1);
            }
        } catch (Exception ignored) { }
        return null;
    }

    static String get(String url, String webVersion) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.5");
        if (webVersion != null) c.setRequestProperty("X-WEB-VERSION", webVersion);
        try {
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
            throw new Exception("no answer from " + new URL(url).getHost() + " (it may be slow or blocked from here)");
        } catch (java.net.UnknownHostException e) {
            throw new Exception("can't reach " + new URL(url).getHost());
        } finally {
            c.disconnect();
        }
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    }

    private static String msg(Throwable e) {
        Throwable c = e instanceof java.util.concurrent.ExecutionException && e.getCause() != null ? e.getCause() : e;
        if (c instanceof java.util.concurrent.TimeoutException) return "no answer in time (it may be slow or blocked from here)";
        return c.getMessage() == null ? c.toString() : c.getMessage();
    }

    /** Lowercase, Arabic letters as Persian ones, no diacritics or zero-width joiners. */
    static String norm(String s) {
        String t = s.toLowerCase(Locale.ROOT)
                .replace('\u064A', '\u06CC').replace('\u0649', '\u06CC').replace('\u0643', '\u06A9')
                .replace('\u0629', '\u0647').replace('\u0623', '\u0627').replace('\u0625', '\u0627').replace('\u0622', '\u0627')
                .replace('\u200C', ' ').replace('\u200D', ' ').replace('-', ' ');
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("[\\p{Mn}\\u0640]", "");
        return t.replaceAll("[\\p{Punct}\\u060C\\u061B\\u061F\\u00AB\\u00BB]", " ").replaceAll("\\s+", " ").trim();
    }

    static List<String> words(String q) {
        List<String> out = new ArrayList<>();
        for (String w : norm(q).split(" ")) if (!w.isEmpty()) out.add(w);
        return out;
    }
}
