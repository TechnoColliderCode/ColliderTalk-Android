package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 1.4: the Proxy setting (More options, Proxy), for listeners in countries that block YouTube.
 *
 * A small proxy on the phone itself (127.0.0.1, a free port) that yt-dlp and ffmpeg are pointed at.
 * YouTube's hosts go on to the user's proxy (HTTP with CONNECT, or SOCKS5, with an optional
 * username and password); everything else goes straight out as before. ffmpeg can't use a SOCKS
 * proxy at all, and can't log in to one, so going through this one proxy makes HTTP and SOCKS5
 * work the same for every part. TeamTalk never goes through it: its connection is its own.
 */
public final class ProxyBridge {

    /** The user's proxy. type is "http" or "socks5". */
    public static final class Settings {
        public final boolean on;
        public final String type, host, user, pass;
        public final int port;
        public Settings(boolean on, String type, String host, int port, String user, String pass) {
            this.on = on;
            this.type = "socks5".equalsIgnoreCase(type) ? "socks5" : "http";
            this.host = host == null ? "" : host.trim();
            this.port = port;
            this.user = user == null ? "" : user;
            this.pass = pass == null ? "" : pass;
        }
        public boolean usable() { return on && !host.isEmpty() && port > 0 && port < 65536; }
        public String describe() { return (type.equals("socks5") ? "SOCKS5 " : "HTTP ") + host + ":" + port + (user.isEmpty() ? "" : " (with login)"); }
    }

    private static volatile Settings settings = new Settings(false, "http", "", 0, "", "");
    private static ServerSocket server;
    private static volatile int localPort;
    private static final CopyOnWriteArrayList<Runnable> watchers = new CopyOnWriteArrayList<>();
    /** Logs (never the password). */
    public static volatile java.util.function.Consumer<String> log = s -> { };

    /** Linux tests only (-Dpxhosts=a,b): more hosts that go through the proxy, so the test can
     *  check the streaming path while YouTube itself is refusing the test machine. Empty on phones. */
    static final String[] TEST_HOSTS = System.getProperty("pxhosts", "").toLowerCase(Locale.ROOT).split(",");

    private ProxyBridge() { }

    /** Sets the user's proxy (from the saved setting, or Save on the Proxy screen). */
    public static synchronized void configure(Settings s) {
        Settings old = settings;
        settings = s == null ? new Settings(false, "http", "", 0, "", "") : s;
        if (settings.usable()) ensureServer();
        boolean changed = old.usable() != settings.usable() || !same(old, settings);
        if (changed) {
            log.accept(settings.usable() ? "Proxy on for YouTube: " + settings.describe() : "Proxy off");
            for (Runnable r : watchers) { try { r.run(); } catch (Throwable ignored) { } }
        }
    }

    private static boolean same(Settings a, Settings b) {
        return a.on == b.on && a.type.equals(b.type) && a.host.equals(b.host) && a.port == b.port
                && a.user.equals(b.user) && a.pass.equals(b.pass);
    }

    public static Settings settings() { return settings; }

    /** Called when the proxy is turned on, off or changed (the yt-dlp worker hears of it). */
    public static void watch(Runnable r) { watchers.add(r); }

    /** The proxy address for yt-dlp and ffmpeg ("http://127.0.0.1:port"), or "" when it's off. */
    public static String localUrl() {
        Settings s = settings;
        if (!s.usable()) return "";
        ensureServer();
        int p = localPort;
        return p > 0 ? "http://127.0.0.1:" + p : "";
    }

    /** YouTube's own hosts, the only ones that go through the user's proxy. */
    public static boolean isYouTubeHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        String[] ends = {"youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "ggpht.com",
                "youtube-nocookie.com", "youtubei.googleapis.com", "youtube.googleapis.com", "googleusercontent.com"};
        for (String e : ends) if (h.equals(e) || h.endsWith("." + e)) return true;
        for (String e : TEST_HOSTS) if (!e.isEmpty() && (h.equals(e) || h.endsWith("." + e))) return true;
        return false;
    }

    /** True when a link is YouTube's and the proxy is on. */
    public static boolean forUrl(String url) {
        if (!settings.usable() || url == null) return false;
        try { return isYouTubeHost(new java.net.URI(url).getHost()); } catch (Exception e) { return false; }
    }

    private static synchronized void ensureServer() {
        if (server != null && !server.isClosed()) return;
        try {
            ServerSocket ss = new ServerSocket();
            ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 50);
            server = ss;
            localPort = ss.getLocalPort();
            Thread t = new Thread(() -> acceptLoop(ss), "parekoy-proxy");
            t.setDaemon(true);
            t.start();
        } catch (IOException e) {
            localPort = 0;
            log.accept("Proxy: could not open the local proxy: " + e.getMessage());
        }
    }

    private static void acceptLoop(ServerSocket ss) {
        while (!ss.isClosed()) {
            try {
                Socket c = ss.accept();
                Thread t = new Thread(() -> handle(c), "parekoy-proxy-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (ss.isClosed()) return;
            }
        }
    }

    /** One client connection: CONNECT host:port (https), or a plain http request with a full URL. */
    private static void handle(Socket client) {
        Socket up = null;
        try {
            client.setSoTimeout(30000);
            InputStream cin = client.getInputStream();
            OutputStream cout = client.getOutputStream();
            String head = readHead(cin);
            if (head == null) { client.close(); return; }
            String first = head.split("\r\n", 2)[0];
            String[] parts = first.split(" ");
            if (parts.length < 3) { client.close(); return; }
            String method = parts[0], target = parts[1];
            String host; int port;
            byte[] forward = null;
            if (method.equalsIgnoreCase("CONNECT")) {
                int c = target.lastIndexOf(':');
                host = c > 0 ? target.substring(0, c) : target;
                port = c > 0 ? Integer.parseInt(target.substring(c + 1)) : 443;
            } else {
                java.net.URI u = new java.net.URI(target);
                host = u.getHost();
                port = u.getPort() > 0 ? u.getPort() : 80;
                // send on as an origin request: "GET /path HTTP/1.1", without our proxy headers
                String path = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath())
                        + (u.getRawQuery() != null ? "?" + u.getRawQuery() : "");
                StringBuilder sb = new StringBuilder(method + " " + path + " " + parts[2] + "\r\n");
                String[] lines = head.split("\r\n");
                for (int i = 1; i < lines.length; i++) {
                    String l = lines[i];
                    if (l.isEmpty()) continue;
                    String lk = l.toLowerCase(Locale.ROOT);
                    if (lk.startsWith("proxy-")) continue;
                    sb.append(l).append("\r\n");
                }
                sb.append("\r\n");
                forward = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
            }
            Settings s = settings;
            boolean viaUser = s.usable() && isYouTubeHost(host);
            up = viaUser ? openThrough(s, host, port) : new Socket();
            if (!viaUser) up.connect(new InetSocketAddress(host, port), 15000);
            up.setSoTimeout(0);
            client.setSoTimeout(0);
            if (forward == null) cout.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            else up.getOutputStream().write(forward);
            cout.flush();
            pipe(client, up);
        } catch (Exception e) {
            try {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                client.getOutputStream().write(("HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\nproxy: " + msg + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
            closeQuiet(client);
            closeQuiet(up);
        }
    }

    /** A socket to host:port through the user's proxy. Throws with a plain reason. */
    public static Socket openThrough(Settings s, String host, int port) throws IOException {
        Socket up = new Socket();
        try {
            up.connect(new InetSocketAddress(s.host, s.port), 15000);
        } catch (IOException e) {
            closeQuiet(up);
            throw new IOException("can't reach the proxy " + s.host + ":" + s.port + " (" + e.getMessage() + ")");
        }
        up.setSoTimeout(20000);
        InputStream in = up.getInputStream();
        OutputStream out = up.getOutputStream();
        try {
            if (s.type.equals("socks5")) socks5(in, out, s, host, port);
            else httpConnect(in, out, s, host, port);
        } catch (IOException e) {
            closeQuiet(up);
            throw e;
        }
        return up;
    }

    private static void httpConnect(InputStream in, OutputStream out, Settings s, String host, int port) throws IOException {
        StringBuilder sb = new StringBuilder("CONNECT " + host + ":" + port + " HTTP/1.1\r\nHost: " + host + ":" + port + "\r\n");
        if (!s.user.isEmpty()) {
            String tok = b64((s.user + ":" + s.pass).getBytes(StandardCharsets.UTF_8));
            sb.append("Proxy-Authorization: Basic ").append(tok).append("\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        String head = readHead(in);
        if (head == null) throw new IOException("the proxy closed the connection");
        String first = head.split("\r\n", 2)[0];
        String[] p = first.split(" ", 3);
        int code = p.length > 1 ? parseInt(p[1]) : 0;
        if (code == 407) throw new IOException("the proxy wants a username and password, or the ones given are wrong (407)");
        if (code < 200 || code >= 300) throw new IOException("the proxy refused: " + first);
    }

    private static void socks5(InputStream in, OutputStream out, Settings s, String host, int port) throws IOException {
        boolean auth = !s.user.isEmpty();
        out.write(auth ? new byte[]{5, 2, 0, 2} : new byte[]{5, 1, 0});
        out.flush();
        int ver = in.read(), method = in.read();
        if (ver != 5) throw new IOException("that isn't a SOCKS5 proxy");
        if (method == 2) {
            if (!auth) throw new IOException("the proxy wants a username and password");
            byte[] u = s.user.getBytes(StandardCharsets.UTF_8), pw = s.pass.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(1); b.write(u.length); b.write(u, 0, u.length); b.write(pw.length); b.write(pw, 0, pw.length);
            out.write(b.toByteArray());
            out.flush();
            in.read();
            if (in.read() != 0) throw new IOException("the proxy didn't accept the username and password");
        } else if (method != 0) {
            throw new IOException(auth ? "the proxy didn't accept the login method" : "the proxy wants a username and password");
        }
        byte[] h = host.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(5); b.write(1); b.write(0); b.write(3); b.write(h.length); b.write(h, 0, h.length);
        b.write((port >> 8) & 0xff); b.write(port & 0xff);
        out.write(b.toByteArray());
        out.flush();
        int v = in.read(), rep = in.read();
        in.read();
        int atyp = in.read();
        if (v != 5) throw new IOException("the proxy gave a wrong answer");
        if (rep != 0) {
            String[] why = {"", "general failure", "not allowed", "network unreachable", "host unreachable",
                    "connection refused", "TTL expired", "command not supported", "address type not supported"};
            throw new IOException("the proxy couldn't reach " + host + ": " + (rep > 0 && rep < why.length ? why[rep] : "error " + rep));
        }
        int skip = atyp == 1 ? 4 : atyp == 4 ? 16 : atyp == 3 ? in.read() : 0;
        for (int i = 0; i < skip + 2; i++) in.read();
    }

    /** "Test proxy": reaches YouTube through the given proxy; returns a plain line either way. */
    public static String test(Settings s) {
        if (s == null || s.host.isEmpty() || s.port <= 0) return "Enter the proxy's host and port first.";
        long t0 = System.currentTimeMillis();
        try (Socket up = openThrough(s, "www.youtube.com", 443)) {
            javax.net.ssl.SSLSocketFactory f = (javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault();
            try (javax.net.ssl.SSLSocket tls = (javax.net.ssl.SSLSocket) f.createSocket(up, "www.youtube.com", 443, true)) {
                tls.setSoTimeout(15000);
                tls.startHandshake();
                OutputStream o = tls.getOutputStream();
                o.write("GET /generate_204 HTTP/1.1\r\nHost: www.youtube.com\r\nConnection: close\r\nUser-Agent: Mozilla/5.0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                o.flush();
                String head = readHead(tls.getInputStream());
                String first = head == null ? "" : head.split("\r\n", 2)[0];
                long ms = System.currentTimeMillis() - t0;
                if (first.contains(" 204") || first.contains(" 200"))
                    return "Works: YouTube answered through the proxy in " + ms + " ms.";
                return "The proxy connected, but YouTube answered: " + (first.isEmpty() ? "nothing" : first);
            }
        } catch (java.net.SocketTimeoutException e) {
            return "Doesn't work: the proxy didn't answer in time. Check that the type (HTTP or SOCKS5) is the right one for it.";
        } catch (Exception e) {
            return "Doesn't work: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static void pipe(Socket a, Socket b) {
        Thread t = new Thread(() -> copy(a, b), "parekoy-proxy-up");
        t.setDaemon(true);
        t.start();
        copy(b, a);
        try { t.join(2000); } catch (InterruptedException ignored) { }
        closeQuiet(a);
        closeQuiet(b);
    }

    private static void copy(Socket from, Socket to) {
        byte[] buf = new byte[32768];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) { out.write(buf, 0, n); out.flush(); }
        } catch (IOException ignored) {
        } finally {
            try { to.shutdownOutput(); } catch (Exception ignored) { }
        }
    }

    /** Reads up to the blank line after the headers, byte by byte (nothing more is read). */
    static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int st = 0, c;
        while ((c = in.read()) >= 0) {
            b.write(c);
            if (b.size() > 65536) throw new IOException("headers too long");
            st = (c == '\r' && (st == 0 || st == 2)) ? st + 1 : (c == '\n' && (st == 1 || st == 3)) ? st + 1 : 0;
            if (st == 4) return b.toString("ISO-8859-1");
        }
        return b.size() == 0 ? null : b.toString("ISO-8859-1");
    }

    /** Base64 by hand: java.util.Base64 needs Android 8, and the app runs on Android 7. */
    static String b64(byte[] d) {
        String t = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d.length; i += 3) {
            int n = (d[i] & 0xff) << 16 | (i + 1 < d.length ? (d[i + 1] & 0xff) << 8 : 0) | (i + 2 < d.length ? d[i + 2] & 0xff : 0);
            b.append(t.charAt(n >> 18 & 63)).append(t.charAt(n >> 12 & 63))
             .append(i + 1 < d.length ? t.charAt(n >> 6 & 63) : '=').append(i + 2 < d.length ? t.charAt(n & 63) : '=');
        }
        return b.toString();
    }

    private static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    private static void closeQuiet(Socket s) { if (s != null) try { s.close(); } catch (Exception ignored) { } }
}
