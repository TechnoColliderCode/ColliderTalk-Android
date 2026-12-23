package com.parekoy.bot;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.14: lyrics, copied from Python 3.3 (_parse_artist_title, _fetch_lyrics_from_api,
 * _fetch_from_genius, _fetch_from_musixmatch, _fetch_from_lyricsovh): the same three sources in
 * the same order, the same links, headers, timeouts, patterns, clean-up and log lines.
 *
 * The base addresses can be changed with -Dparekoy.lyrics.genius / .musixmatch / .ovh, only so the
 * Linux tests can point them at a local stand-in; the app always uses the real sites.
 */
final class Lyrics {
    private Lyrics() { }

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    static String geniusBase() { return System.getProperty("parekoy.lyrics.genius", "https://genius.com"); }
    static String mxmBase() { return System.getProperty("parekoy.lyrics.musixmatch", "https://www.musixmatch.com"); }
    static String ovhBase() { return System.getProperty("parekoy.lyrics.ovh", "https://api.lyrics.ovh"); }

    // Python's re: DOTALL, $ only before a final \n, and \s for every Unicode space (spelled out,
    // because Java's \s is ASCII only and Android doesn't take UNICODE_CHARACTER_CLASS).
    static final String WS = "[\\s\\x{85}\\x{a0}\\x{1680}\\x{2000}-\\x{200a}\\x{2028}\\x{2029}\\x{202f}\\x{205f}\\x{3000}\\x{1c}-\\x{1f}]";
    private static final int F = Pattern.DOTALL | Pattern.UNIX_LINES;
    private static final Pattern BY = Pattern.compile("^(.+?)" + WS + "+by" + WS + "+(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNIX_LINES);
    private static final Pattern G_CONT = Pattern.compile("<div[^>]*data-lyrics-container=\"true\"[^>]*>(.*?)</div>" + WS + "*(?=<div|$)", F);
    private static final Pattern G_CONT2 = Pattern.compile("<div[^>]*class=\"[^\"]*Lyrics__Container[^\"]*\"[^>]*>(.*?)</div>", F);
    private static final Pattern BR = Pattern.compile("<br" + WS + "*/?>", F);
    private static final Pattern TAG = Pattern.compile("<[^>]+>", F);
    private static final Pattern M_LINK = Pattern.compile("href=\"(/lyrics/[^\"]+)\"", F);
    private static final Pattern M_SPAN = Pattern.compile("<span[^>]*class=\"[^\"]*lyrics__content[^\"]*\"[^>]*>(.*?)</span>", F);
    private static final Pattern M_P = Pattern.compile("<p[^>]*class=\"[^\"]*mxm-lyrics__content[^\"]*\"[^>]*>(.*?)</p>", F);

    /** Python _parse_artist_title: "Song by Artist" or "Artist - Song"; returns {artist, title}. */
    static String[] parseArtistTitle(String query) {
        query = PyNet.strip(query);
        Matcher m = BY.matcher(query);
        if (m.find()) return new String[]{PyNet.strip(m.group(2)), PyNet.strip(m.group(1))};
        int i = query.indexOf(" - ");
        if (i >= 0) return new String[]{PyNet.strip(query.substring(0, i)), PyNet.strip(query.substring(i + 3))};
        return new String[]{"", query};
    }

    /** Python _fetch_lyrics_from_api: every source that found lyrics, as {name, text}, Genius > Musixmatch > Lyrics.ovh. */
    static List<String[]> fetchAll(String artist, String title, Consumer<String> log) {
        List<String[]> found = new ArrayList<>();
        String l = genius(artist, title, log);
        if (l != null && !l.isEmpty()) found.add(new String[]{"Genius", l});
        String l2 = musixmatch(artist, title, log);
        if (l2 != null && !l2.isEmpty()) found.add(new String[]{"Musixmatch", l2});
        String l3 = lyricsOvh(artist, title, log);
        if (l3 != null && !l3.isEmpty()) found.add(new String[]{"Lyrics.ovh", l3});
        return found;
    }

    private static List<String> findAll(Pattern p, String s) {
        List<String> r = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) r.add(m.group(1));
        return r;
    }

    private static String entities(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&#x27;", "'")
                .replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static String genius(String artist, String title, Consumer<String> log) {
        try {
            String query = PyNet.strip(artist + " " + title);
            String searchUrl = geniusBase() + "/api/search/multi?per_page=1&q=" + PyNet.quote(query, "/");
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", UA);
            headers.put("Accept", "application/json");
            Object data = Json.parse(new String(PyNet.get(searchUrl, headers, 10), StandardCharsets.UTF_8));
            String lyricsUrl = null;
            Object resp = data instanceof Map ? ((Map<?, ?>) data).get("response") : null;
            Object sections = resp instanceof Map ? ((Map<?, ?>) resp).get("sections") : null;
            if (sections instanceof List) {
                for (Object sec : (List<?>) sections) {
                    if (sec instanceof Map && "song".equals(((Map<?, ?>) sec).get("type"))) {
                        Object hits = ((Map<?, ?>) sec).get("hits");
                        if (hits instanceof List && !((List<?>) hits).isEmpty()) {
                            Object h0 = ((List<?>) hits).get(0);
                            Object res = h0 instanceof Map ? ((Map<?, ?>) h0).get("result") : null;
                            Object url = res instanceof Map ? ((Map<?, ?>) res).get("url") : null;
                            lyricsUrl = url == null ? null : String.valueOf(url);
                            break;
                        }
                    }
                }
            }
            if (lyricsUrl == null || lyricsUrl.isEmpty()) {
                log.accept("Genius: no song result found.");
                return null;
            }
            log.accept("Genius: fetching lyrics from " + lyricsUrl);
            sleep(500);
            Map<String, String> ph = new LinkedHashMap<>();
            ph.put("User-Agent", UA);
            ph.put("Accept-Language", "en-US,en;q=0.9");
            String html = new String(PyNet.get(lyricsUrl, ph, 10), StandardCharsets.UTF_8);
            List<String> containers = findAll(G_CONT, html);
            if (containers.isEmpty()) containers = findAll(G_CONT2, html);
            if (containers.isEmpty()) {
                log.accept("Genius: could not find lyrics container.");
                return null;
            }
            List<String> lines = new ArrayList<>();
            for (String block : containers) {
                block = BR.matcher(block).replaceAll("\n");
                block = TAG.matcher(block).replaceAll("");
                lines.add(PyNet.strip(entities(block)));
            }
            StringBuilder b = new StringBuilder();
            for (String l : lines) {
                if (l.isEmpty()) continue;
                if (b.length() > 0) b.append("\n\n");
                b.append(l);
            }
            String lyrics = PyNet.strip(b.toString());
            if (PyNet.len(lyrics) < 50) {
                log.accept("Genius: extracted lyrics too short.");
                return null;
            }
            log.accept("Genius: successfully fetched lyrics (" + PyNet.len(lyrics) + " chars).");
            return lyrics;
        } catch (Exception e) {
            log.accept("Genius fetch error: " + msg(e));
            return null;
        }
    }

    static String musixmatch(String artist, String title, Consumer<String> log) {
        try {
            String query = PyNet.strip(artist + " " + title);
            String searchUrl = mxmBase() + "/search/" + PyNet.quote(query, "/");
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", UA);
            headers.put("Accept-Language", "en-US,en;q=0.9");
            headers.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            headers.put("Referer", "https://www.musixmatch.com/");
            String html = new String(PyNet.get(searchUrl, headers, 10), StandardCharsets.UTF_8);
            Matcher m = M_LINK.matcher(html);
            if (!m.find()) {
                log.accept("Musixmatch: no lyrics link found in search results.");
                return null;
            }
            String lyricsUrl = mxmBase() + m.group(1);
            log.accept("Musixmatch: fetching lyrics from " + lyricsUrl);
            sleep(1000);
            String html2 = new String(PyNet.get(lyricsUrl, headers, 10), StandardCharsets.UTF_8);
            List<String> spans = findAll(M_SPAN, html2);
            if (spans.isEmpty()) spans = findAll(M_P, html2);
            if (spans.isEmpty()) {
                log.accept("Musixmatch: could not extract lyrics from page (bot protection likely).");
                return null;
            }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < spans.size(); i++) {
                if (i > 0) b.append('\n');
                b.append(PyNet.strip(entities(TAG.matcher(spans.get(i)).replaceAll(""))));
            }
            String lyrics = PyNet.strip(b.toString());
            if (PyNet.len(lyrics) < 50) {
                log.accept("Musixmatch: extracted lyrics too short, likely incomplete.");
                return null;
            }
            log.accept("Musixmatch: successfully fetched lyrics (" + PyNet.len(lyrics) + " chars).");
            return lyrics;
        } catch (Exception e) {
            log.accept("Musixmatch fetch error: " + msg(e));
            return null;
        }
    }

    static String lyricsOvh(String artist, String title, Consumer<String> log) {
        try {
            String url = !artist.isEmpty()
                    ? ovhBase() + "/v1/" + PyNet.quote(artist, "/") + "/" + PyNet.quote(title, "/")
                    : ovhBase() + "/v1/_/" + PyNet.quote(title, "/");
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", "Mozilla/5.0");
            Object data = Json.parse(new String(PyNet.get(url, headers, 10), StandardCharsets.UTF_8));
            String lyrics = PyNet.strip(Json.str(data, "lyrics"));
            return lyrics.isEmpty() ? null : lyrics;
        } catch (Exception e) {
            log.accept("Lyrics.ovh fetch error: " + msg(e));
            return null;
        }
    }

    static String msg(Exception e) {
        if (e instanceof PyNet.PyError) return e.getMessage();
        if (e instanceof IllegalArgumentException || e instanceof IndexOutOfBoundsException || e instanceof ClassCastException
                || e instanceof NumberFormatException)
            return "Expecting value: line 1 column 1 (char 0)"; // Python's json error for an answer that isn't JSON
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }
}
