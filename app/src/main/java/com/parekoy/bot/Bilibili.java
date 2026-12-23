package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * il: Python's Bilibili.tv search (get_url_info with prefix "bilibilisearch:"). It reads
 * bilibili.tv's search page and takes up to 10 videos, then yt-dlp plays the first one.
 */
public final class Bilibili {
    private Bilibili() { }

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern RESULT = Pattern.compile(
            "href=\"//www\\.bilibili\\.tv/en/video/(\\d+).*?alt=\"(.+?)\"", Pattern.DOTALL);
    private static final Pattern TV_LINK = Pattern.compile(
            "(?:https?://)?(?:www\\.|m\\.)?bilibili\\.tv/\\w+/video/(\\d+)");
    private static final Pattern COM_LINK = Pattern.compile(
            "(?:https?://)?(?:www\\.|m\\.)?bilibili\\.com/video/(BV\\w+)");

    public static final class Result {
        public final String title, url;
        Result(String title, String url) { this.title = title; this.url = url; }
    }

    /** A Bilibili link the user pasted, made plain like Python's get_shareable_url; null if it isn't one. */
    public static String link(String q) {
        Matcher m = TV_LINK.matcher(q);
        if (m.find()) return "https://www.bilibili.tv/en/video/" + m.group(1);
        m = COM_LINK.matcher(q);
        if (m.find()) return "https://www.bilibili.com/video/" + m.group(1);
        if (q.matches("(?i)https?://(www\\.|m\\.)?(bilibili\\.(tv|com)|b23\\.tv)/.*")) return q.trim();
        return null;
    }

    /** Up to 10 results from bilibili.tv's search page, in its order. */
    public static List<Result> search(String query) throws Exception {
        String url = "https://www.bilibili.tv/en/search-result?q=" + URLEncoder.encode(query, "UTF-8").replace("+", "%20");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", UA);
        String html;
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new Exception("HTTP Error " + code + ": " + c.getResponseMessage());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                html = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
        List<Result> out = new ArrayList<>();
        Matcher m = RESULT.matcher(html);
        while (m.find() && out.size() < 10) {
            String t = m.group(2).replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&");
            out.add(new Result(t, "https://www.bilibili.tv/en/video/" + m.group(1)));
        }
        return out;
    }
}
