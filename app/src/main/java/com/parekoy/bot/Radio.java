package com.parekoy.bot;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** The rf radio command, the way the Python Parekoy Music Bot 3.3 does it:
 *  search Radio Browser, rank Philippine and FM stations first, then check the
 *  streams (several at a time) and play the first one that really sends audio. */
public final class Radio {
    private Radio() {}

    static final String PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20";
    static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final String[] API_HOSTS = {
            "all.api.radio-browser.info", "de1.api.radio-browser.info",
            "de2.api.radio-browser.info", "fi1.api.radio-browser.info"};

    /** One station in a radio list. */
    public static final class Station {
        public final String name, url, altUrl;
        Station(String name, String url, String altUrl) { this.name = name; this.url = url; this.altUrl = altUrl; }
    }

    /** What a stream check found. */
    public static final class Check {
        public boolean ok;
        public String url = "", ua = PLAYER_UA, kind = "", reason = "";
        /** For u: the answer's Content-Length (-1: none, as live streams send) and its content type. */
        public long length = -1;
        public String ctype = "";
        /** For u: the server sent icy-* headers (an Icecast/SHOUTcast station). */
        public boolean icy;
        /** For u: the station's icy-name, when it sends one. */
        public String name = "";
        static Check ok(String url, String ua, String kind) { Check c = new Check(); c.ok = true; c.url = url; c.ua = ua; c.kind = kind; return c; }
        Check info(long length, String ctype, boolean icy, String name) {
            this.length = length; this.ctype = ctype; this.icy = icy; this.name = name == null ? "" : name.trim(); return this;
        }
        static Check fail(String url, String reason) { Check c = new Check(); c.url = url; c.reason = reason; return c; }
    }

    /** A radio list (the stations rf found) with its checks cached, so n doesn't test a station twice. */
    public static final class Listing {
        public final String query;
        public final List<Station> stations;
        public volatile int index;
        final Map<String, Check> checks = new ConcurrentHashMap<>();
        Listing(String query, List<Station> stations) { this.query = query; this.stations = stations; }
    }

    // ---------------------------------------------------------------- search

    static Object apiGet(String path, int timeoutMs) throws IOException {
        IOException last = null;
        for (String host : API_HOSTS) {
            try {
                String base = System.getProperty("parekoy.radioApi"); // Linux tests only: a local stand-in
                HttpURLConnection c = open((base != null ? base : "https://" + host) + path, timeoutMs);
                c.setRequestProperty("User-Agent", "PareKoyMusicBot/1.0");
                int code = c.getResponseCode();
                if (code != 200) { c.disconnect(); throw new IOException("HTTP " + code + " from " + host); }
                try (InputStream in = c.getInputStream()) {
                    return Json.parse(new String(readAll(in, 8 << 20), StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                last = e;
            } catch (RuntimeException e) {
                last = new IOException("bad answer from " + host);
            }
        }
        throw last != null ? last : new IOException("Radio Browser is not reachable");
    }

    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String t : (text == null ? "" : text.toLowerCase(Locale.ROOT)).split("[^a-z0-9]+")) if (!t.isEmpty()) out.add(t);
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object o) { return o instanceof List ? (List<Object>) o : new ArrayList<>(); }

    /** Radio Browser stations for the words, best first (Python _radio_search). */
    public static List<Object> search(String query, String amFm) throws IOException {
        String q = enc(query);
        List<Object> stations = asList(apiGet("/json/stations/search?name=" + q + "&limit=100", 12000));
        if (stations.isEmpty()) stations = asList(apiGet("/json/stations/search?tag=" + q + "&limit=20", 12000));
        if (stations.isEmpty()) {
            List<String> qt = tokens(query);
            List<String> words = new ArrayList<>();
            for (String t : qt) if (t.length() >= 3 && !t.matches("\\d+")) words.add(t);
            words.sort((a, b) -> b.length() - a.length());
            if (qt.size() > 1 && !words.isEmpty()) {
                List<Object> cand = asList(apiGet("/json/stations/search?name=" + enc(words.get(0)) + "&limit=500", 12000));
                for (Object s : cand) {
                    List<String> nt = tokens(Json.str(s, "name"));
                    StringBuilder jb = new StringBuilder(); for (String x : nt) jb.append(x); String joined = jb.toString(); // (String.join needs Android 8)
                    boolean all = true;
                    for (String t : qt) if (!(nt.contains(t) || (t.length() >= 2 && joined.contains(t)))) { all = false; break; }
                    if (all) stations.add(s);
                }
            }
        }
        final String ql = query.toLowerCase(Locale.ROOT);
        final String af = amFm == null ? null : amFm.toLowerCase(Locale.ROOT);
        final Map<Object, Double> score = new HashMap<>();
        for (Object s : stations) {
            double sc = 0;
            String name = Json.str(s, "name").toLowerCase(Locale.ROOT);
            String tags = Json.str(s, "tags").toLowerCase(Locale.ROOT);
            String cc = Json.str(s, "countrycode");
            if ("PH".equals(cc)) sc += 100; else if (tags.contains("philippines")) sc += 50;
            if (name.contains(ql)) sc += 10;
            if (af != null && (tags.contains(af) || name.contains(af))) sc += 20;
            sc += Json.num(s, "votes") / 1000.0;
            if (Json.num(s, "lastcheckok") == 0) sc -= 1000;
            score.put(s, sc);
        }
        List<Object> sorted = new ArrayList<>(stations);
        sorted.sort((a, b) -> Double.compare(score.get(b), score.get(a))); // stable, like Python's sort
        return sorted;
    }

    /** The radio list for rf: stations with a stream address, no address twice. */
    public static Listing listing(String query, List<Object> stations) {
        List<Station> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object s : stations) {
            String name = Json.str(s, "name").trim();
            if (name.isEmpty()) name = "Unknown Radio";
            String url = Json.str(s, "url_resolved").trim();
            if (url.isEmpty()) url = Json.str(s, "url").trim();
            if (url.isEmpty() || !seen.add(url)) continue;
            String listed = Json.str(s, "url").trim();
            out.add(new Station(name, url, (!listed.isEmpty() && !listed.equals(url)) ? listed : null));
        }
        return new Listing(query, out);
    }

    // ---------------------------------------------------------------- checks

    /** Checks the station (and its other listed address). Cached per list. */
    static Check check(Listing l, Station st) {
        Check c = l.checks.get(st.url);
        if (c != null) return c;
        c = checkStream(st.url, 7000, 0);
        if (!c.ok && st.altUrl != null) {
            Check c2 = checkStream(st.altUrl, 7000, 0);
            if (c2.ok) c = c2;
        }
        l.checks.put(st.url, c);
        return c;
    }

    /** The first station, in this order, that really plays: [index, check], or null. */
    public static Object[] firstWorking(Platform pf, Listing l, List<Integer> order, int maxChecks) {
        List<Integer> ord = order.size() > maxChecks ? order.subList(0, maxChecks) : order;
        if (ord.isEmpty()) return null;
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(8, ord.size()), r -> {
            Thread t = new Thread(r, "parekoy-radio-check"); t.setDaemon(true); return t;
        });
        try {
            Map<Integer, Future<Check>> futs = new HashMap<>();
            for (int i : ord) { final Station st = l.stations.get(i); futs.put(i, ex.submit(() -> check(l, st))); }
            for (int i : ord) {
                Check c;
                try { c = futs.get(i).get(); } catch (Exception e) { c = Check.fail("", String.valueOf(e.getMessage())); }
                if (c.ok) return new Object[]{i, c};
                Station st = l.stations.get(i);
                pf.log("Radio: skipped '" + st.name + "' - " + (c.reason.isEmpty() ? "not playing" : c.reason) + " (" + st.url + ")");
            }
            return null;
        } finally {
            ex.shutdownNow();
        }
    }

    static final String[] AUDIO_MAGIC = {"ID3", "OggS", "fLaC", "RIFF", "\u001aE\u00df\u00a3", "ftyp"};

    /** Python _radio_check_stream: follows redirects, opens .pls/.m3u lists, spots web pages. */
    static Check checkStream(String url, int timeoutMs, int depth) {
        String reason = "no answer";
        for (String ua : new String[]{PLAYER_UA, BROWSER_UA}) {
            String finalUrl = url;
            String ctype;
            byte[] data;
            long length;
            boolean icyHeaders;
            String icyName;
            HttpURLConnection c = null;
            try {
                String u = url;
                int code;
                for (int hop = 0; ; hop++) {
                    c = open(u, timeoutMs);
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("User-Agent", ua);
                    c.setRequestProperty("Icy-MetaData", "0");
                    c.setRequestProperty("Accept", "*/*");
                    code = c.getResponseCode();
                    if (code >= 300 && code < 400 && hop < 8) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        if (loc == null) break;
                        u = new URL(new URL(u), loc).toString();
                        continue;
                    }
                    break;
                }
                finalUrl = u;
                if (code == -1) { c.disconnect(); return Check.ok(u, ua, "icy"); } // "ICY 200 OK" (old SHOUTcast)
                if (code >= 400) {
                    c.disconnect();
                    reason = "HTTP " + code;
                    if (code == 400 || code == 401 || code == 403 || code == 406) continue;
                    break;
                }
                ctype = String.valueOf(c.getContentType()).toLowerCase(Locale.ROOT);
                length = c.getContentLengthLong();
                icyHeaders = c.getHeaderField("icy-name") != null || c.getHeaderField("icy-br") != null
                        || c.getHeaderField("icy-metaint") != null || c.getHeaderField("icy-genre") != null
                        || c.getHeaderField("icy-description") != null;
                icyName = c.getHeaderField("icy-name");
                try (InputStream in = c.getInputStream()) { data = readSome(in, 4096); }
                c.disconnect();
            } catch (SSLException e) {
                if (c != null) c.disconnect();
                return Check.ok(url, ua, "unchecked");
            } catch (IOException e) {
                if (c != null) c.disconnect();
                String m = String.valueOf(e.getMessage());
                if (m.toUpperCase(Locale.ROOT).contains("ICY")) return Check.ok(url, ua, "icy");
                if (m.contains("Invalid Http response") || m.contains("Unexpected status line")) return Check.ok(url, ua, "icy");
                reason = "can't connect (" + m + ")";
                break;
            } catch (Exception e) {
                if (c != null) c.disconnect();
                reason = e.getClass().getSimpleName() + ": " + e.getMessage();
                break;
            }
            if (data.length == 0) { reason = "no data"; break; }
            String head = new String(data, 0, Math.min(512, data.length), StandardCharsets.ISO_8859_1).replaceAll("^\\s+", "");
            String low = head.toLowerCase(Locale.ROOT);
            String all = new String(data, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            if (low.startsWith("#extm3u") && all.contains("#ext-x-")) return Check.ok(finalUrl, ua, "hls");
            String path = finalUrl.toLowerCase(Locale.ROOT).split("\\?")[0];
            boolean isList = low.startsWith("[playlist]") || low.startsWith("#extm3u")
                    || ctype.contains("scpls") || ctype.contains("mpegurl") || ctype.contains("x-ms-asf")
                    || low.startsWith("<asx") || low.substring(0, Math.min(200, low.length())).contains("<playlist")
                    || ((ctype.startsWith("text/plain") || path.endsWith(".m3u") || path.endsWith(".pls"))
                        && (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("#")));
            if (isList) {
                List<String> entries = playlistEntries(new String(data, StandardCharsets.UTF_8));
                if (entries.isEmpty()) { reason = "playlist file with no stream inside"; break; }
                if (depth >= 2) { reason = "playlist inside a playlist"; break; }
                for (String e : entries.subList(0, Math.min(4, entries.size()))) {
                    Check sub = checkStream(e, timeoutMs, depth + 1);
                    if (sub.ok) return sub;
                    if (!sub.reason.isEmpty()) reason = sub.reason;
                }
                break;
            }
            if (low.startsWith("<") || ctype.contains("text/html")) {
                String raw = new String(data, StandardCharsets.ISO_8859_1);
                for (String m : AUDIO_MAGIC) if (raw.startsWith(m)) return Check.ok(finalUrl, ua, "audio").info(length, ctype, icyHeaders, icyName);
                reason = "a web page, not a stream";
                continue;
            }
            return Check.ok(finalUrl, ua, "audio").info(length, ctype, icyHeaders, icyName);
        }
        return Check.fail(url, reason);
    }

    static List<String> playlistEntries(String text) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile("(?im)^\\s*File\\d+\\s*=\\s*(https?://\\S+)").matcher(text);
        while (m.find()) found.add(m.group(1));
        m = Pattern.compile("(?i)href\\s*=\\s*\"(https?://[^\"]+)\"").matcher(text);
        while (m.find()) found.add(m.group(1));
        m = Pattern.compile("(?i)<location>\\s*(https?://[^<\\s]+)\\s*</location>").matcher(text);
        while (m.find()) found.add(m.group(1));
        if (found.isEmpty()) {
            for (String line : text.split("\\r?\\n")) {
                line = line.trim();
                String l = line.toLowerCase(Locale.ROOT);
                if (l.startsWith("http://") || l.startsWith("https://")) found.add(line);
            }
        }
        List<String> out = new ArrayList<>();
        for (String u : found) { u = u.replace("&amp;", "&"); if (!out.contains(u)) out.add(u); }
        return out;
    }

    // ---------------------------------------------------------------- http helpers

    private static SSLSocketFactory lenient;
    private static final HostnameVerifier ANY_HOST = (h, s) -> true;

    /** Lenient TLS, like the Python checks: many station servers have old or expired
     *  certificates that players accept anyway. Only used for looking, never for logins. */
    static synchronized SSLSocketFactory lenientFactory() {
        if (lenient == null) {
            try {
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{new X509TrustManager() {
                    public void checkClientTrusted(X509Certificate[] c, String a) {}
                    public void checkServerTrusted(X509Certificate[] c, String a) {}
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                }}, null);
                lenient = ctx.getSocketFactory();
            } catch (Exception e) {
                lenient = (SSLSocketFactory) SSLSocketFactory.getDefault();
            }
        }
        return lenient;
    }

    static HttpURLConnection open(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection) {
            ((HttpsURLConnection) c).setSSLSocketFactory(lenientFactory());
            ((HttpsURLConnection) c).setHostnameVerifier(ANY_HOST);
        }
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setUseCaches(false);
        return c;
    }

    static byte[] readSome(InputStream in, int max) throws IOException {
        // Like Python's resp.read(4096) on a stream: take what the first reads give, up to max.
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[max];
        long until = System.currentTimeMillis() + 3000;
        while (b.size() < max && System.currentTimeMillis() < until) {
            int n = in.read(buf, 0, max - b.size());
            if (n < 0) break;
            b.write(buf, 0, n);
        }
        return b.toByteArray();
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) { b.write(buf, 0, n); if (b.size() > max) throw new IOException("answer too big"); }
        return b.toByteArray();
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }

    static List<Integer> range(int from, int n) {
        List<Integer> r = new ArrayList<>();
        for (int i = from; i < n; i++) r.add(i);
        return Collections.unmodifiableList(r);
    }
}
