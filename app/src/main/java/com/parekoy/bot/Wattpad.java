package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 0.13: the Wattpad downloader the Python bot's wp command uses (its wattpad_downloader folder,
 * which is the WattpadDownloader project's create_book code), in plain Java so it runs on the
 * phone and on Linux without Python:
 * - fetch_story: the story's details from Wattpad's v3 API, with the same fields.
 * - fetch_story_content_zip: the text of every part, as Wattpad's storytext zip.
 * - clean_tree: keeps each part's paragraphs, images and line breaks, as parser.py does.
 * - fetch_tree_images: the pictures in a part, three at a time.
 * - EPUBGenerator: the same EPUB layout ebooklib writes for the Python version.
 * - TXTGenerator: plain text.
 * - slugify: the file name, like Django's slugify.
 */
public final class Wattpad {
    private Wattpad() { }

    /** vars.py headers: Wattpad answers this browser's user agent. */
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/103.0.0.0 Safari/537.36";
    static final String API = System.getProperty("parekoy.wattpadApi", "https://www.wattpad.com");

    /** A story's details (models.Story, the fields the generators use). */
    public static final class Story {
        public long id;
        public String title = "", description = "", createDate = "", modifyDate = "", language = "";
        public String username = "", cover = "";
        public boolean mature, completed, paywalled;
        public final List<String> tags = new ArrayList<>();
        public final List<String[]> parts = new ArrayList<>(); // {id, title}
    }

    /** One part after clean_tree. */
    public static final class Part {
        public final String id, title;
        public final Node body; // the <section class="chapter-body"> children
        Part(String id, String title, Node body) { this.id = id; this.title = title; this.body = body; }
    }

    /** The finished book. */
    public static final class Result {
        public final File file;
        public final String fileName, title;
        public final int parts, images;
        Result(File file, String fileName, String title, int parts, int images) {
            this.file = file; this.fileName = fileName; this.title = title; this.parts = parts; this.images = images;
        }
    }

    /** Python process_wattpad: re.search(r'(?:story|[\d]+)\/(\d+)', url), then r'wattpad\.com\/(\d+)'. -1: none. */
    public static long storyId(String url) {
        Matcher m = Pattern.compile("(?:story|[\\d]+)/(\\d+)").matcher(url);
        if (!m.find()) {
            m = Pattern.compile("wattpad\\.com/(\\d+)").matcher(url);
            if (!m.find()) return -1;
        }
        try { return Long.parseLong(m.group(1)); } catch (NumberFormatException e) { return -1; }
    }

    /** A Wattpad error the user sees ("Error: " + message, as Python's reply). */
    public static final class WattpadException extends IOException {
        public WattpadException(String m) { super(m); }
    }

    // ------------------------------------------------------------------ fetching

    static HttpURLConnection open(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", UA);
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        try { while ((n = in.read(b)) > 0) o.write(b, 0, n); } finally { in.close(); }
        return o.toByteArray();
    }

    /** fetch_story: GET /api/v3/stories/{id} with the same fields as create_book.py. */
    public static Story fetchStory(long id) throws IOException {
        String url = API + "/api/v3/stories/" + id + "?fields=tags,id,title,createDate,modifyDate,language(name),"
                + "description,completed,mature,url,isPaywalled,user(username,avatar,description),parts(id,title),cover,copyright";
        HttpURLConnection c = open(url, 30000);
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        Object j;
        try { j = Json.parse(body); } catch (RuntimeException e) { j = null; }
        if (code == 400 && j instanceof Map && "1017".equals(Json.str(j, "error_code")))
            throw new WattpadException("Story not found."); // StoryNotFoundError
        if (code >= 400 || !(j instanceof Map)) {
            String msg = j instanceof Map ? Json.str(j, "message") : "";
            throw new WattpadException(code + ", message='" + (msg.isEmpty() ? c.getResponseMessage() : msg) + "', url='" + url + "'");
        }
        Map<?, ?> m = (Map<?, ?>) j;
        Story s = new Story();
        s.id = id;
        s.title = Json.str(m, "title");
        s.description = Json.str(m, "description");
        s.createDate = Json.str(m, "createDate");
        s.modifyDate = Json.str(m, "modifyDate");
        s.language = Json.str(m.get("language"), "name");
        s.username = Json.str(m.get("user"), "username");
        s.cover = Json.str(m, "cover");
        s.mature = Json.num(m, "mature") != 0;
        s.completed = Json.num(m, "completed") != 0;
        s.paywalled = Json.num(m, "isPaywalled") != 0;
        Object tags = m.get("tags");
        if (tags instanceof List) for (Object t : (List<?>) tags) s.tags.add(String.valueOf(t));
        Object parts = m.get("parts");
        if (parts instanceof List) for (Object p : (List<?>) parts)
            s.parts.add(new String[]{Json.str(p, "id"), Json.str(p, "title")});
        return s;
    }

    /** fetch_story_content_zip: every part's HTML, by part id, in the archive's order. Python retries
     *  for up to 15 seconds (backoff.expo) when Wattpad answers with an error. */
    public static LinkedHashMap<String, String> fetchStoryZip(long id) throws IOException {
        String url = API + "/apiv2/?m=storytext&group_id=" + id + "&output=zip";
        long until = System.currentTimeMillis() + 15000;
        long wait = 1000;
        while (true) {
            HttpURLConnection c = open(url, 60000);
            int code = c.getResponseCode();
            if (code < 400) {
                LinkedHashMap<String, String> out = new LinkedHashMap<>();
                try (ZipInputStream z = new ZipInputStream(c.getInputStream())) {
                    ZipEntry e;
                    byte[] b = new byte[16384];
                    while ((e = z.getNextEntry()) != null) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream();
                        int n;
                        while ((n = z.read(b)) > 0) o.write(b, 0, n);
                        out.put(e.getName(), new String(o.toByteArray(), StandardCharsets.UTF_8));
                    }
                }
                return out;
            }
            if (System.currentTimeMillis() + wait > until)
                throw new WattpadException(code + ", message='" + c.getResponseMessage() + "', url='" + url + "'");
            try { Thread.sleep(wait); } catch (InterruptedException ie) { throw new IOException("interrupted"); }
            wait *= 2;
        }
    }

    /** fetch_image: the bytes, or null when Wattpad doesn't send them. */
    public static byte[] fetchImage(String url) {
        try {
            HttpURLConnection c = open(url, 30000);
            if (c.getResponseCode() >= 400) return null;
            return readAll(c.getInputStream());
        } catch (Exception e) {
            return null;
        }
    }

    /** fetch_tree_images: the pictures of every img with a full URL, three at a time. */
    static List<byte[]> fetchTreeImages(Node tree) throws IOException {
        List<String> urls = new ArrayList<>();
        for (Node img : tree.findAll("img")) {
            String src = img.attr("src");
            try {
                URI u = new URI(src);
                if (u.getScheme() != null && u.getHost() != null) urls.add(src);
            } catch (Exception ignored) { }
        }
        List<byte[]> out = new ArrayList<>();
        if (urls.isEmpty()) return out;
        ExecutorService ex = Executors.newFixedThreadPool(3);
        try {
            for (int i = 0; i < urls.size(); i += 3) {
                List<Future<byte[]>> chunk = new ArrayList<>();
                for (int k = i; k < Math.min(i + 3, urls.size()); k++) {
                    final String u = urls.get(k);
                    chunk.add(ex.submit(() -> fetchImage(u)));
                }
                for (Future<byte[]> f : chunk) {
                    try { out.add(f.get()); } catch (Exception e) { out.add(null); }
                }
            }
        } finally {
            ex.shutdownNow();
        }
        return out;
    }

    // ------------------------------------------------------------------ the bot's process_wattpad

    /**
     * What process_wattpad does before the delivery: details, cover (EPUB), every part, images
     * (EPUB with images), then the TXT or EPUB file, named slugify(title).txt or .epub, in dir.
     */
    public static Result build(String url, String fmt, boolean includeImages, File dir, java.util.function.Consumer<String> log) throws IOException {
        long id = storyId(url);
        if (id < 0) throw new WattpadException("Could not parse Story ID from URL.");
        Story s = fetchStory(id);
        if (log != null) log.accept("Fetched metadata for: " + s.title);
        byte[] cover = null;
        boolean epub = "epub".equals(fmt);
        if (epub && !s.cover.isEmpty()) cover = fetchImage(s.cover.replace("-256-", "-512-"));
        LinkedHashMap<String, String> zip = fetchStoryZip(id);
        Map<String, String> titles = new LinkedHashMap<>();
        for (String[] p : s.parts) titles.put(p[0], p[1]);
        // Python keeps the archive's order and skips files that aren't one of the story's parts.
        List<Part> parts = new ArrayList<>();
        for (Map.Entry<String, String> e : zip.entrySet()) {
            if (!titles.containsKey(e.getKey())) continue;
            parts.add(cleanTree(titles.get(e.getKey()), e.getKey(), e.getValue()));
        }
        if (parts.isEmpty()) throw new WattpadException("This story has no parts that can be read.");
        List<List<byte[]>> images = new ArrayList<>();
        int imageCount = 0;
        if (epub && includeImages) {
            for (Part p : parts) {
                List<byte[]> im = fetchTreeImages(p.body);
                for (byte[] b : im) if (b != null) imageCount++;
                images.add(im);
            }
        }
        if (epub && !includeImages) {
            // Python leaves Wattpad's picture links in; readers can't show them offline and EPUB checkers
            // reject them (RSC-006), so \"No\" leaves the pictures out.
            for (Part p : parts) dropImages(p.body);
        }
        byte[] data = epub ? epub(s, parts, cover, images) : txt(s, parts);
        String name = slugify(s.title);
        if (name.isEmpty()) name = String.valueOf(id);
        String fileName = name + "." + fmt;
        dir.mkdirs();
        File f = new File(dir, fileName);
        try (OutputStream o = new FileOutputStream(f)) { o.write(data); }
        return new Result(f, fileName, s.title, parts.size(), imageCount);
    }

    static void dropImages(Node n) {
        for (int i = n.children.size() - 1; i >= 0; i--) {
            Node c = n.children.get(i);
            if ("img".equals(c.name)) n.children.remove(i); else dropImages(c);
        }
    }

    /** utils.slugify (Django's, allow_unicode=False). */
    public static String slugify(String value) {
        String v = Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKD);
        StringBuilder a = new StringBuilder();
        for (int i = 0; i < v.length(); i++) { char ch = v.charAt(i); if (ch < 128) a.append(ch); }
        v = a.toString().toLowerCase(Locale.ROOT).replaceAll("[^\\w\\s-]", "");
        v = v.replaceAll("[-\\s]+", "-");
        return v.replaceAll("^[-_]+|[-_]+$", "");
    }

    // ------------------------------------------------------------------ HTML

    /** A small HTML tree: element (name != null) or text (name == null). */
    public static final class Node {
        public final String name;
        public String text;
        public final LinkedHashMap<String, String> attrs = new LinkedHashMap<>();
        public final List<Node> children = new ArrayList<>();
        Node parent;
        Node(String name) { this.name = name; }
        static Node text(String t) { Node n = new Node(null); n.text = t; return n; }
        String attr(String k) { String v = attrs.get(k); return v == null ? "" : v; }
        void add(Node c) { c.parent = this; children.add(c); }
        List<Node> findAll(String tag) { List<Node> out = new ArrayList<>(); collect(this, tag, out); return out; }
        private static void collect(Node n, String tag, List<Node> out) {
            for (Node c : n.children) { if (tag.equals(c.name)) out.add(c); collect(c, tag, out); }
        }
    }

    private static final java.util.Set<String> VOID = new java.util.HashSet<>(java.util.Arrays.asList(
            "br", "img", "hr", "wbr", "input", "meta", "link", "area", "base", "col", "embed", "source", "track"));
    private static final java.util.Set<String> BLOCK = new java.util.HashSet<>(java.util.Arrays.asList(
            "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "table", "blockquote", "pre", "hr", "section"));
    private static final Pattern ATTR = Pattern.compile("([^\\s=/>]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+)))?");

    /** Parses a fragment the way lxml puts it in a body: an open p closes when a block starts. */
    static Node parse(String html) {
        Node root = new Node("body");
        Node cur = root;
        int i = 0, n = html.length();
        while (i < n) {
            int lt = html.indexOf('<', i);
            if (lt < 0) lt = n;
            if (lt > i) cur.add(Node.text(unescape(html.substring(i, lt))));
            if (lt >= n) break;
            if (html.startsWith("<!--", lt)) {
                int e = html.indexOf("-->", lt + 4);
                i = e < 0 ? n : e + 3;
                continue;
            }
            int gt = html.indexOf('>', lt);
            if (gt < 0) { cur.add(Node.text(unescape(html.substring(lt)))); break; }
            String tag = html.substring(lt + 1, gt);
            i = gt + 1;
            if (tag.startsWith("!") || tag.startsWith("?")) continue;
            if (tag.startsWith("/")) {
                String name = tag.substring(1).trim().toLowerCase(Locale.ROOT);
                for (Node k = cur; k != null && k != root; k = k.parent) {
                    if (name.equals(k.name)) { cur = k.parent; break; }
                }
                continue;
            }
            boolean selfClose = tag.endsWith("/");
            if (selfClose) tag = tag.substring(0, tag.length() - 1);
            int sp = 0;
            while (sp < tag.length() && !Character.isWhitespace(tag.charAt(sp))) sp++;
            String name = tag.substring(0, sp).toLowerCase(Locale.ROOT);
            if (name.isEmpty() || !Character.isLetter(name.charAt(0))) { cur.add(Node.text(unescape("<" + tag + ">"))); continue; }
            Node el = new Node(name);
            Matcher m = ATTR.matcher(tag.substring(sp));
            while (m.find()) {
                String k = m.group(1).toLowerCase(Locale.ROOT);
                String v = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : "";
                if (!el.attrs.containsKey(k)) el.attrs.put(k, unescape(v));
            }
            if (BLOCK.contains(name)) {
                for (Node k = cur; k != null && k != root; k = k.parent) {
                    if ("p".equals(k.name)) { cur = k.parent; break; }
                }
            }
            cur.add(el);
            if (!VOID.contains(name) && !selfClose) cur = el;
        }
        return root;
    }

    private static final Map<String, String> ENT = new java.util.HashMap<>();
    static {
        String[] e = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", "\u00A0",
                "hellip", "\u2026", "mdash", "\u2014", "ndash", "\u2013", "lsquo", "\u2018", "rsquo", "\u2019",
                "ldquo", "\u201C", "rdquo", "\u201D", "copy", "\u00A9", "reg", "\u00AE", "trade", "\u2122",
                "laquo", "\u00AB", "raquo", "\u00BB", "bull", "\u2022", "middot", "\u00B7", "deg", "\u00B0"};
        for (int i = 0; i < e.length; i += 2) ENT.put(e[i], e[i + 1]);
    }
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);");

    static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String g = m.group(1), r = null;
            try {
                if (g.startsWith("#x") || g.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(g.substring(2), 16)));
                else if (g.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(g.substring(1))));
                else r = ENT.get(g);
            } catch (RuntimeException ignored) { }
            m.appendReplacement(b, Matcher.quoteReplacement(r == null ? m.group() : r));
        }
        m.appendTail(b);
        return b.toString();
    }

    /** Text for XML: no control characters XML can't hold. */
    static String esc(String s, boolean attr) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': if (attr) b.append("&quot;"); else b.append(c); break;
                default:
                    if (c < 0x20 && c != '\n' && c != '\t' && c != '\r') break;
                    if (c == 0xFFFE || c == 0xFFFF) break;
                    b.append(c);
            }
        }
        return b.toString();
    }

    /** parser.clean_tree: the h1 title, and the section with each p's text, image or break. */
    static Part cleanTree(String title, String id, String body) {
        Node original = parse(body);
        Node section = new Node("section");
        section.attrs.put("class", "chapter-body");
        for (Node tag : original.children) {
            if (!"p".equals(tag.name)) continue;
            String style = tag.attrs.get("style");
            for (Node child : tag.children) {
                String cn = child.name;
                if (cn == null || cn.equals("b") || cn.equals("i") || cn.equals("u") || cn.equals("strong") || cn.equals("em")) {
                    // text (maybe bold, italic or underlined): the whole p goes in, with only its style
                    tag.attrs.clear();
                    if (style != null) tag.attrs.put("style", style);
                    section.add(tag);
                    break;
                } else if (cn.equals("img")) {
                    Node img = new Node("img");
                    if (child.attrs.containsKey("data-original-height")) img.attrs.put("height", child.attrs.get("data-original-height"));
                    if (child.attrs.containsKey("data-original-width")) img.attrs.put("width", child.attrs.get("data-original-width"));
                    img.attrs.put("src", child.attr("src"));
                    if (style != null) img.attrs.put("style", style);
                    section.add(img);
                } else if (cn.equals("br")) {
                    Node br = new Node("br");
                    if (style != null) br.attrs.put("style", style);
                    section.add(br);
                }
            }
        }
        return new Part(id, title, section);
    }

    static void html(Node n, StringBuilder b, int depth) {
        if (n.name == null) { b.append(esc(n.text, false)); return; }
        b.append('<').append(n.name);
        for (Map.Entry<String, String> a : n.attrs.entrySet()) {
            String k = a.getKey();
            if (!k.matches("[a-zA-Z_:][-a-zA-Z0-9_:.]*")) continue; // not a valid XML name
            b.append(' ').append(k).append("=\"").append(esc(a.getValue(), true)).append('"');
        }
        if (VOID.contains(n.name)) { b.append("/>"); return; }
        b.append('>');
        for (Node c : n.children) html(c, b, depth + 1);
        b.append("</").append(n.name).append('>');
    }

    /** The text of a node: br gives a new line. */
    static void text(Node n, StringBuilder b) {
        if (n.name == null) { b.append(n.text.replace('\u00A0', ' ')); return; }
        if (n.name.equals("br")) { b.append('\n'); return; }
        for (Node c : n.children) text(c, b);
    }

    // ------------------------------------------------------------------ TXTGenerator

    /** Plain text: the title, author and description, then each part's title and its paragraphs. */
    static byte[] txt(Story s, List<Part> parts) {
        StringBuilder b = new StringBuilder();
        String rule = "========================================";
        b.append(s.title).append("\r\n");
        if (!s.username.isEmpty()) b.append("by ").append(s.username).append("\r\n");
        if (!s.description.trim().isEmpty()) b.append("\r\n").append(s.description.trim().replace("\r\n", "\n").replace("\n", "\r\n")).append("\r\n");
        for (Part p : parts) {
            b.append("\r\n\r\n").append(rule).append("\r\n").append(p.title.replaceAll("[\\x00-\\x1F\\x7F]", "").trim())
                    .append("\r\n").append(rule).append("\r\n");
            for (Node c : p.body.children) {
                if (!"p".equals(c.name)) continue; // images and empty breaks have no text
                StringBuilder t = new StringBuilder();
                text(c, t);
                String para = t.toString().replaceAll("[ \\t]+\n", "\n").replaceAll("^[ \\t]+|\\s+$", "");
                if (para.isEmpty()) continue;
                b.append("\r\n").append(para.replace("\n", "\r\n")).append("\r\n");
            }
        }
        // UTF-8 with a byte order mark, so Notepad on older Windows shows accents and quotes right
        byte[] text = b.toString().getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[text.length + 3];
        out[0] = (byte) 0xEF; out[1] = (byte) 0xBB; out[2] = (byte) 0xBF;
        System.arraycopy(text, 0, out, 3, text.length);
        return out;
    }

    // ------------------------------------------------------------------ EPUBGenerator (ebooklib's layout)

    private static final String XHTML_HEAD = "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
            + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" "
            + "epub:prefix=\"z3998: http://www.daisy.org/z3998/2012/vocab/structure/#\" lang=\"en\" xml:lang=\"en\">\n";

    static byte[] epub(Story s, List<Part> parts, byte[] cover, List<List<byte[]>> images) throws IOException {
        String uid = UUID.randomUUID().toString();
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String now = iso.format(new java.util.Date());
        StringBuilder manifest = new StringBuilder();
        StringBuilder spine = new StringBuilder("    <itemref idref=\"nav\"/>\n");
        StringBuilder ncx = new StringBuilder();
        StringBuilder nav = new StringBuilder();
        Map<String, byte[]> files = new LinkedHashMap<>();

        boolean hasCover = cover != null && cover.length > 0;
        if (hasCover) {
            manifest.append("    <item href=\"cover.jpg\" id=\"cover-img\" media-type=\"image/jpeg\" properties=\"cover-image\"/>\n");
            manifest.append("    <item href=\"cover.xhtml\" id=\"cover\" media-type=\"application/xhtml+xml\"/>\n");
            manifest.append("    <item href=\"titlepage.xhtml\" id=\"chapter_0\" media-type=\"application/xhtml+xml\"/>\n");
            files.put("EPUB/cover.jpg", cover);
            files.put("EPUB/cover.xhtml", (XHTML_HEAD + "  <head>\n    <title>Cover</title>\n  </head>\n  <body><img src=\"cover.jpg\" alt=\"Cover\"/>\n </body>\n</html>").getBytes(StandardCharsets.UTF_8));
            files.put("EPUB/titlepage.xhtml", (XHTML_HEAD + "  <head>\n    <title>Cover</title>\n  </head>\n  <body>\n    <img src=\"cover.jpg\" alt=\"Cover\"/>\n  </body>\n</html>").getBytes(StandardCharsets.UTF_8));
        }
        int imageId = 0;
        for (int idx = 0; idx < parts.size(); idx++) {
            Part p = parts.get(idx);
            String base = idx + "_" + p.id;
            String chapterId = "chapter_" + (idx + 1);
            if (!images.isEmpty()) {
                List<byte[]> im = idx < images.size() ? images.get(idx) : new ArrayList<byte[]>();
                List<Node> tags = p.body.findAll("img");
                for (int k = 0; k < Math.min(im.size(), tags.size()); k++) {
                    byte[] data = im.get(k);
                    if (data == null) continue; // Wattpad didn't send it: the link stays
                    String[] type = imageType(data);
                    String path = "static/" + base + "/" + k + "." + type[0];
                    manifest.append("    <item href=\"").append(path).append("\" id=\"image_").append(imageId++).append("\" media-type=\"").append(type[1]).append("\"/>\n");
                    files.put("EPUB/" + path, data);
                    tags.get(k).attrs.put("src", path);
                }
            }
            String title = p.title.replaceAll("[\\x00-\\x1F\\x7F]", "");
            StringBuilder c = new StringBuilder(XHTML_HEAD);
            c.append("  <head>\n    <title>").append(esc(title, false)).append("</title>\n  </head>\n");
            c.append("  <body><h1 class=\"chapter-title\" id=\"").append(esc(p.id, true)).append("\">\n ")
                    .append(esc(p.title, false)).append("\n</h1>\n<section class=\"chapter-body\">\n");
            for (Node n : p.body.children) { c.append(' '); html(n, c, 1); c.append('\n'); }
            c.append("</section>\n</body>\n</html>");
            files.put("EPUB/" + base + ".xhtml", c.toString().getBytes(StandardCharsets.UTF_8));
            manifest.append("    <item href=\"").append(base).append(".xhtml\" id=\"").append(chapterId).append("\" media-type=\"application/xhtml+xml\"/>\n");
            spine.append("    <itemref idref=\"").append(chapterId).append("\"/>\n");
            ncx.append("    <navPoint id=\"").append(chapterId).append("\">\n      <navLabel>\n        <text>").append(esc(title, false))
                    .append("</text>\n      </navLabel>\n      <content src=\"").append(base).append(".xhtml\"/>\n    </navPoint>\n");
            nav.append("        <li>\n          <a href=\"").append(base).append(".xhtml\">").append(esc(title, false)).append("</a>\n        </li>\n");
        }
        manifest.append("    <item href=\"toc.ncx\" id=\"ncx\" media-type=\"application/x-dtbncx+xml\"/>\n");
        manifest.append("    <item href=\"nav.xhtml\" id=\"nav\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n");

        StringBuilder opf = new StringBuilder();
        opf.append("<?xml version='1.0' encoding='utf-8'?>\n")
           .append("<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"id\" version=\"3.0\" prefix=\"rendition: http://www.idpf.org/vocab/rendition/#\">\n")
           .append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:opf=\"http://www.idpf.org/2007/opf\">\n")
           .append("    <meta property=\"dcterms:modified\">").append(now).append("</meta>\n")
           .append("    <meta name=\"generator\" content=\"Parekoy Android ").append(ParekoyBot.VERSION).append("\"/>\n")
           .append("    <dc:identifier id=\"id\">").append(uid).append("</dc:identifier>\n")
           .append("    <dc:creator id=\"creator\">").append(esc(s.username, false)).append("</dc:creator>\n")
           .append("    <dc:title>").append(esc(s.title, false)).append("</dc:title>\n")
           .append("    <dc:description>").append(esc(s.description, false)).append("</dc:description>\n")
           .append("    <dc:date>").append(esc(s.createDate, false)).append("</dc:date>\n")
           .append("    <meta name=\"modified\" content=\"").append(esc(s.modifyDate, true)).append("\"></meta>\n")
           .append("    <dc:language>").append(esc(s.language, false)).append("</dc:language>\n")
           .append("    <meta name=\"tags\" content=\"").append(esc(String.join(", ", s.tags), true)).append("\"></meta>\n")
           .append("    <meta name=\"mature\" content=\"").append(s.mature ? 1 : 0).append("\"></meta>\n")
           .append("    <meta name=\"completed\" content=\"").append(s.completed ? 1 : 0).append("\"></meta>\n");
        if (hasCover) opf.append("    <meta name=\"cover\" content=\"cover-img\"></meta>\n");
        opf.append("  </metadata>\n  <manifest>\n").append(manifest).append("  </manifest>\n  <spine toc=\"ncx\">\n").append(spine)
           .append("  </spine>\n</package>\n");

        String toc = "<?xml version='1.0' encoding='utf-8'?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n"
                + "  <head>\n    <meta content=\"" + uid + "\" name=\"dtb:uid\"/>\n    <meta content=\"0\" name=\"dtb:depth\"/>\n"
                + "    <meta content=\"0\" name=\"dtb:totalPageCount\"/>\n    <meta content=\"0\" name=\"dtb:maxPageNumber\"/>\n  </head>\n"
                + "  <docTitle>\n    <text>" + esc(s.title, false) + "</text>\n  </docTitle>\n  <navMap>\n" + ncx + "  </navMap>\n</ncx>\n";
        String navx = "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\" xml:lang=\"en\">\n"
                + "  <head>\n    <title>" + esc(s.title, false) + "</title>\n  </head>\n  <body>\n    <nav epub:type=\"toc\" id=\"id\" role=\"doc-toc\">\n"
                + "      <h2>" + esc(s.title, false) + "</h2>\n      <ol>\n" + nav + "      </ol>\n    </nav>\n  </body>\n</html>\n";

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            byte[] mt = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry e = new ZipEntry("mimetype");
            e.setMethod(ZipEntry.STORED);
            e.setSize(mt.length);
            e.setCompressedSize(mt.length);
            CRC32 crc = new CRC32();
            crc.update(mt);
            e.setCrc(crc.getValue());
            z.putNextEntry(e);
            z.write(mt);
            z.closeEntry();
            put(z, "META-INF/container.xml", ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\" version=\"1.0\">\n"
                    + "  <rootfiles>\n    <rootfile media-type=\"application/oebps-package+xml\" full-path=\"EPUB/content.opf\"/>\n  </rootfiles>\n</container>\n").getBytes(StandardCharsets.UTF_8));
            put(z, "EPUB/content.opf", opf.toString().getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> f : files.entrySet()) put(z, f.getKey(), f.getValue());
            put(z, "EPUB/toc.ncx", toc.getBytes(StandardCharsets.UTF_8));
            put(z, "EPUB/nav.xhtml", navx.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    /** Python names every picture .jpeg; Wattpad also sends GIF, PNG and WebP, so the name and type follow the bytes. */
    static String[] imageType(byte[] d) {
        if (d.length > 3 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return new String[]{"gif", "image/gif"};
        if (d.length > 4 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return new String[]{"png", "image/png"};
        if (d.length > 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P')
            return new String[]{"webp", "image/webp"};
        return new String[]{"jpeg", "image/jpeg"};
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }
}
