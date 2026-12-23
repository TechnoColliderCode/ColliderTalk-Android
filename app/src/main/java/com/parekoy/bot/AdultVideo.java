package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Search and playback helpers for the explicit-site commands, matching the PC bot's site flows. */
final class AdultVideo {
    enum Site {
        XNXX("XNXX", "xnxx.com", "https://www.xnxx.com/"),
        PORNHUB("Pornhub", "pornhub.com", "https://www.pornhub.com/");
        final String label, domain, referer;
        Site(String label, String domain, String referer) { this.label = label; this.domain = domain; this.referer = referer; }
    }

    static final class Result {
        final String title, url;
        Result(String title, String url) { this.title = title; this.url = url; }
    }

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern ANCHOR = Pattern.compile("(?is)<a\\b([^>]*)>(.*?)</a\\s*>");
    private static final Pattern ATTR = Pattern.compile("(?is)([a-z_:][-a-z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern ENTITY = Pattern.compile("&(#(?:x[0-9a-f]+|[0-9]+)|[a-z][a-z0-9]+);", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_PATH = Pattern.compile("^/video-[^?#\\\"'<>]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PH_PATH = Pattern.compile("^/view_video\\.php\\?[^#\\\"'<>]*\\bviewkey=([a-zA-Z0-9]+)", Pattern.CASE_INSENSITIVE);
    private AdultVideo() { }

    static String link(Site site, String input) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (s.regionMatches(true, 0, "www.", 0, 4)) s = "https://" + s;
        if (!s.matches("(?i)^https?://.*")) return null;
        try {
            String host = new URI(s).getHost();
            if (host == null) return null;
            host = host.toLowerCase(Locale.ROOT);
            if (!(host.equals(site.domain) || host.endsWith("." + site.domain))) return null;
            return s;
        } catch (Exception e) { return null; }
    }

    static Site siteFor(String url) {
        if (link(Site.PORNHUB, url) != null) return Site.PORNHUB;
        if (link(Site.XNXX, url) != null) return Site.XNXX;
        return null;
    }

    static List<Result> search(Platform pf, Site site, String query) throws Exception {
        String encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20");
        String url;
        if (site == Site.PORNHUB) {
            url = System.getProperty("parekoy.pornhub.searchBase", "https://www.pornhub.com/video/search?search=") + encoded;
        } else {
            url = System.getProperty("parekoy.xnxx.searchBase", "https://www.xnxx.com/search/") + encoded;
        }
        List<Result> results = new ArrayList<>();
        Exception failure = null;
        if (site == Site.XNXX) {
            try { results = ytDlpSearch(pf, site, "xnxxsearch10:" + query); }
            catch (Exception e) { failure = e; }
        }
        if (results.isEmpty()) {
            try { results = scrape(site, url); }
            catch (Exception e) { if (failure == null) failure = e; }
        }
        if (results.isEmpty()) {
            String target = site == Site.XNXX ? "xnxxsearch10:" + query
                    : System.getProperty("parekoy.pornhub.fallbackTarget", "https://www.pornhub.com/video/search?search=") + encoded;
            try { results = ytDlpSearch(pf, site, target); }
            catch (Exception e) { if (failure == null) failure = e; }
        }
        if (!results.isEmpty()) return results;
        if (failure != null) throw new Exception("couldn't search " + site.label + " (" + shortError(failure) + ")", failure);
        return results;
    }

    private static List<Result> scrape(Site site, String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(site == Site.PORNHUB ? 15000 : 20000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        c.setRequestProperty("Referer", site.referer);
        c.setRequestProperty("Cache-Control", "no-cache");
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        try {
            int status = c.getResponseCode();
            if (status >= 400) throw new java.io.IOException("HTTP " + status);
            String encoding = c.getContentEncoding();
            try (InputStream raw = c.getInputStream(); InputStream in = "gzip".equalsIgnoreCase(encoding) || "x-gzip".equalsIgnoreCase(encoding)
                    ? new GZIPInputStream(raw) : "deflate".equalsIgnoreCase(encoding) ? new InflaterInputStream(raw) : raw) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) >= 0;) if (n > 0) out.write(b, 0, n);
                String html = new String(out.toByteArray(), StandardCharsets.UTF_8);
                return parseHtml(site, html);
            }
        } finally { c.disconnect(); }
    }

    static List<Result> parseHtml(Site site, String html) {
        List<Result> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Pattern openAnchor = Pattern.compile("(?is)<a\\b([^>]*)>");
        Matcher opening = openAnchor.matcher(html == null ? "" : html);
        while (opening.find() && out.size() < 10) {
            Map<String, String> attrs = attributes(opening.group(1));
            String href = decode(attrs.get("href"));
            if (href == null) continue;
            String path = href;
            String title = attrs.get("title");
            if (site == Site.PORNHUB) {
                Matcher m = PH_PATH.matcher(path);
                if (!m.find()) continue;
                String key = m.group(1);
                if (seen.contains(key)) continue;
                if (title == null || title.trim().isEmpty()) title = textAfterAnchor(html, opening.end());
                title = decode(stripTags(title)).trim();
                if (title.isEmpty()) continue;
                seen.add(key);
                out.add(new Result(title, "https://www.pornhub.com" + path));
            } else {
                Matcher m = VIDEO_PATH.matcher(path);
                if (!m.find()) continue;
                String key = path;
                if (seen.contains(key)) continue;
                if (title == null || title.trim().isEmpty()) title = textAfterAnchor(html, opening.end());
                title = decode(stripTags(title)).trim();
                if (title.isEmpty()) continue;
                seen.add(key);
                out.add(new Result(title, "https://www.xnxx.com" + path));
            }
        }
        if (out.isEmpty()) parseEmbedded(site, html == null ? "" : html, out, seen);
        return out;
    }

    private static String textAfterAnchor(String html, int start) {
        int close = html.indexOf("</a", start);
        if (close < 0) close = Math.min(html.length(), start + 500);
        return stripTags(html.substring(start, close));
    }


    private static Map<String, String> attributes(String source) {
        Map<String, String> out = new java.util.HashMap<>();
        Matcher m = ATTR.matcher(source == null ? "" : source);
        while (m.find()) {
            String value = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4);
            out.put(m.group(1).toLowerCase(Locale.ROOT), value == null ? "" : value);
        }
        return out;
    }

    private static String stripTags(String source) {
        return (source == null ? "" : source.replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
    }

    private static void parseEmbedded(Site site, String html, List<Result> out, Set<String> seen) {
        // Handle JSON-escaped markup/data blobs that the browser page may serve instead of server-rendered anchors.
        String flat = html.replace("\\\\/", "/").replace("\\\\u002F", "/").replace("\\\\u002f", "/")
                .replace("\\\\u003F", "?").replace("\\\\u003f", "?").replace("\\\\u003D", "=")
                .replace("\\\\u003d", "=").replace("\\\\u0026", "&").replace("\\\\u0026amp;", "&amp;");
        Matcher m = Pattern.compile("(?is)(/view_video\\.php\\?[^\\\"'<> ]*viewkey=([a-zA-Z0-9]+)|/video-[^\\\"'<> ]+)").matcher(flat);
        while (m.find() && out.size() < 10) {
            String path = m.group(1);
            if (site == Site.PORNHUB && !path.startsWith("/view_video.php")) continue;
            if (site == Site.XNXX && !path.startsWith("/video-")) continue;
            String key = site == Site.PORNHUB ? m.group(2) : path;
            if (!seen.add(key)) continue;
            String title = "";
            int at = m.start();
            int lo = Math.max(0, at - 500), hi = Math.min(flat.length(), m.end() + 500);
            String context = flat.substring(lo, hi);
            Matcher t = Pattern.compile("(?is)(?:title|videoTitle|video_title|name)\\s*[\\\"']?\\s*[:=]\\s*[\\\"']([^\\\"']{2,300})").matcher(context);
            if (t.find()) title = t.group(1);
            if (title.isEmpty()) continue;
            title = decode(title).trim();
            out.add(new Result(title, "https://www." + site.domain + path));
        }
    }

    private static String decode(String s) {
        if (s == null) return "";
        String value = s;
        for (int pass = 0; pass < 3; pass++) {
            String before = value;
            value = decodeEntities(value);
            if (before.equals(value)) break;
        }
        return value;
    }

    /** 2.6: Matcher.replaceAll(Function) is only on Android 14 and newer (API 34), so on Android 7
     *  to 13 every entity decode threw NoSuchMethodError and a search came back with an error
     *  instead of titles. appendReplacement with a StringBuffer is on every Android version and
     *  does the same thing (the StringBuilder form is API 34 too). quoteReplacement keeps a decoded
     *  "$" or "\\" from being read as a group reference. */
    private static String decodeEntities(String value) {
        Matcher m = ENTITY.matcher(value);
        if (!m.find()) return value;
        StringBuffer out = new StringBuffer(value.length());
        do {
            m.appendReplacement(out, Matcher.quoteReplacement(decodeEntity(m.group(1))));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    private static String decodeEntity(String entity) {
        String lower = entity.toLowerCase(Locale.ROOT);
        if (lower.equals("amp")) return "&";
        if (lower.equals("quot")) return "\"";
        if (lower.equals("apos")) return "'";
        if (lower.equals("lt")) return "<";
        if (lower.equals("gt")) return ">";
        if (lower.equals("nbsp")) return " ";
        try {
            int code = lower.startsWith("#x") ? Integer.parseInt(lower.substring(2), 16)
                    : lower.startsWith("#") ? Integer.parseInt(lower.substring(1)) : -1;
            return code >= 0 && code <= Character.MAX_CODE_POINT ? new String(Character.toChars(code)) : "&" + entity + ";";
        } catch (Exception e) { return "&" + entity + ";"; }
    }

    private static List<Result> ytDlpSearch(Platform pf, Site site, String target) throws Exception {
        List<String> args = new ArrayList<>();
        java.util.Collections.addAll(args, "--flat-playlist", "--playlist-end", "10", "--dump-single-json",
                "--no-warnings", "--quiet", "--encoding", "utf-8", "--socket-timeout", "20", "--geo-bypass", "--user-agent", UA);
        java.io.File cookies = pf.cookiesFile();
        if (cookies != null && cookies.isFile() && cookies.length() > 0) { args.add(0, cookies.getAbsolutePath()); args.add(0, "--cookies"); }
        args.add(target);
        Platform.Result run = pf.runYtDlp(args);
        if (run.exitCode != 0 && (run.out == null || run.out.trim().isEmpty())) throw new Exception(YouTube.shortError(run.err));
        Object root = Json.parseComplete(run.out == null ? "" : run.out);
        Object entries = root instanceof java.util.Map ? ((java.util.Map<?, ?>) root).get("entries") : null;
        List<Result> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (entries instanceof List) for (Object entry : (List<?>) entries) {
            if (!(entry instanceof java.util.Map)) continue;
            String title = Json.str(entry, "title").trim();
            String url = Json.str(entry, "webpage_url");
            if (url.isEmpty()) url = Json.str(entry, "url");
            if (url.isEmpty()) continue;
            if (!url.matches("(?i)^https?://.*")) {
                if (url.startsWith("/")) url = "https://www." + site.domain + url;
                else if (url.startsWith("video-")) url = "https://www." + site.domain + "/" + url;
                else continue;
            }
            if (siteFor(url) != site || !seen.add(url)) continue;
            out.add(new Result(title.isEmpty() ? url : title, url));
            if (out.size() >= 10) break;
        }
        return out;
    }

    /** Resolve a selected/direct page using its site's muxed video formats and request headers. */
    static Track resolve(Platform pf, Site site, String query) throws Exception {
        String target = query.trim();
        Matcher search = Pattern.compile("(?is)^([a-z]+search\\d*:)(.*)$").matcher(target);
        if (search.matches()) {
            target = site == Site.PORNHUB
                    ? System.getProperty("parekoy.pornhub.fallbackTarget", "https://www.pornhub.com/video/search?search=") + URLEncoder.encode(search.group(2), "UTF-8")
                    : "xnxxsearch10:" + search.group(2);
        }
        Track t = YouTube.resolveSite(pf, target, site);
        String page = t.webpageUrl.isEmpty() ? target : t.webpageUrl;
        java.util.List<SiteFormat> chosen = java.util.Collections.singletonList(new SiteFormat(t.streamUrl, "m4a", "avc1", 0, "http", t.headers));
        SitePlayback playback = chooseSitePlayback(page, t.streamUrl, t.title, t.userAgent, t.headers, t.cookies, chosen);
        t.streamUrl = playback.url;
        t.userAgent = playback.userAgent;
        t.headers = playback.headers;
        t.cookies = playback.cookies;
        if (!t.title.isEmpty()) t.webpageUrl = page;
        return t;
    }

    static final class SitePlayback {
        final String url, title, userAgent, headers, cookies;
        SitePlayback(String url, String title, String userAgent, String headers, String cookies) {
            this.url = url; this.title = title; this.userAgent = userAgent; this.headers = headers; this.cookies = cookies;
        }
    }

    static SitePlayback chooseSitePlayback(String webpageUrl, String directUrl, String title, String userAgent,
                                            String responseHeaders, String cookies, List<SiteFormat> formats) {
        SiteFormat best = null;
        if (formats != null) for (SiteFormat f : formats) {
            if (f == null || f.url == null || f.url.isEmpty()) continue;
            if (f.acodec == null || "none".equals(f.acodec) || f.vcodec == null || "none".equals(f.vcodec)) continue;
            if (best == null || score(f) > score(best)) best = f;
        }
        String stream = best == null ? directUrl : best.url;
        if (stream == null || stream.equalsIgnoreCase(webpageUrl) || !stream.matches("(?i)^https?://.+")) throw new IllegalArgumentException("no playable muxed media format");
        String page = webpageUrl == null || webpageUrl.isEmpty() ? "" : webpageUrl;
        Site site = siteFor(page);
        String headers = mergeHeaders(responseHeaders, best == null ? null : best.headers);
        if (site != null) {
            headers = ensureSitePlaybackHeaders(headers, page, site);
            if (cookies != null && !cookies.isEmpty() && !hasHeader(headers, "Cookie")) headers = "Cookie: " + cookies + "\r\n" + headers;
        }
        String ua = userAgent == null || userAgent.isEmpty() ? UA : userAgent;
        if (site != null && !hasHeader(headers, "User-Agent")) headers = "User-Agent: " + ua + "\r\n" + headers;
        return new SitePlayback(stream, title == null ? "" : title, ua, headers == null ? "" : headers, cookies == null ? "" : cookies);
    }

    private static int score(SiteFormat f) {
        int h = Math.min(Math.max(f.height, 0), 2160);
        int q = f.quality == null ? 0 : f.quality.toLowerCase(Locale.ROOT).contains("hls") ? 1 : 0;
        return h * 10 + q;
    }

    private static String mergeHeaders(String base, String extra) {
        java.util.LinkedHashMap<String, String> map = new java.util.LinkedHashMap<>();
        for (String source : new String[]{base, extra}) if (source != null) for (String line : source.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && !line.substring(0, colon).equalsIgnoreCase("user-agent")) map.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) out.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        return out.toString();
    }

    static final class SiteFormat {
        final String url, acodec, vcodec, quality, headers;
        final int height;
        SiteFormat(String url, String acodec, String vcodec, int height, String quality, String headers) {
            this.url = url; this.acodec = acodec; this.vcodec = vcodec; this.height = height; this.quality = quality; this.headers = headers;
        }
    }

    static String ensureReferer(String headers, String pageUrl) {
        String h = headers == null ? "" : headers;
        Site site = siteFor(pageUrl);
        if (site == null || hasHeader(h, "Referer")) return h;
        return "Referer: " + site.referer + "\r\n" + h;
    }

    static String ensureSitePlaybackHeaders(String headers, String pageUrl, Site site) {
        String h = headers == null ? "" : headers;
        if (!hasHeader(h, "Referer")) h = "Referer: " + site.referer + "\r\n" + h;
        if (!hasHeader(h, "Origin")) h = "Origin: https://www." + site.domain + "\r\n" + h;
        return h;
    }

    private static boolean hasHeader(String headers, String name) {
        for (String l : headers.split("\\r?\\n")) if (l.regionMatches(true, 0, name + ":", 0, name.length() + 1)) return true;
        return false;
    }

    private static String shortError(Exception e) {
        String s = e.getMessage();
        return s == null || s.trim().isEmpty() ? e.getClass().getSimpleName() : s.trim();
    }
}
