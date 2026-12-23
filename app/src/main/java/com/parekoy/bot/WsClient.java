package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 1.8: a small WebSocket client (RFC 6455) for Gemini Live, so the core needs no library on
 * Android 7 or on the Linux test. Text and binary messages both arrive as text (Gemini sends
 * its JSON in binary frames). wss:// checks the certificate and the host name.
 */
final class WsClient {

    interface Listener {
        void onMessage(String text);
        /** The connection closed: by the server (its close code and reason), or broken (code 1006). */
        void onClose(int code, String reason);
    }

    /** The server answered the opening request with something other than 101. */
    static final class HttpRefused extends IOException {
        final int status;
        final String body;
        HttpRefused(int status, String body) {
            super("HTTP " + status);
            this.status = status;
            this.body = body == null ? "" : body;
        }
    }

    private final Socket sock;
    private final InputStream in;
    private final OutputStream out;
    private final Listener listener;
    private final Object writeLock = new Object();
    private final SecureRandom rnd = new SecureRandom();
    private volatile boolean closed;
    private volatile boolean closeSent;
    private Thread reader;

    private WsClient(Socket s, InputStream in, OutputStream out, Listener l) {
        this.sock = s;
        this.in = in;
        this.out = out;
        this.listener = l;
    }

    /** Opens the connection; headers go on the opening request (the API key goes here, never in the link). */
    static WsClient connect(String url, Map<String, String> headers, int timeoutMs, Listener l) throws IOException {
        boolean tls;
        String rest;
        if (url.startsWith("wss://")) { tls = true; rest = url.substring(6); }
        else if (url.startsWith("ws://")) { tls = false; rest = url.substring(5); }
        else throw new IOException("not a ws:// or wss:// link");
        int slash = rest.indexOf('/');
        String hostPort = slash >= 0 ? rest.substring(0, slash) : rest;
        String path = slash >= 0 ? rest.substring(slash) : "/";
        String host = hostPort;
        int port = tls ? 443 : 80;
        int colon = hostPort.lastIndexOf(':');
        if (colon > 0 && hostPort.indexOf(']') < colon) {
            host = hostPort.substring(0, colon);
            port = Integer.parseInt(hostPort.substring(colon + 1));
        }
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), timeoutMs);
        raw.setTcpNoDelay(true);
        raw.setSoTimeout(timeoutMs);
        Socket s = raw;
        try {
            if (tls) {
                SSLSocket ss = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, port, true);
                ss.startHandshake();
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ss.getSession()))
                    throw new IOException("the server's certificate isn't for " + host);
                s = ss;
            }
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            byte[] keyBytes = new byte[16];
            new SecureRandom().nextBytes(keyBytes);
            String key = b64(keyBytes);
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n")
                    .append("Host: ").append(hostPort).append("\r\n")
                    .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    .append("Sec-WebSocket-Version: 13\r\n")
                    .append("User-Agent: Parekoy-Android\r\n");
            if (headers != null) for (Map.Entry<String, String> h : headers.entrySet())
                req.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
            req.append("\r\n");
            out.write(req.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            // the answer's head, up to the empty line
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int state = 0;
            while (state < 4) {
                int c = in.read();
                if (c < 0) throw new IOException("the server closed the connection");
                head.write(c);
                if (head.size() > 16384) throw new IOException("bad answer from the server");
                if ((state == 0 || state == 2) && c == '\r') state++;
                else if ((state == 1 || state == 3) && c == '\n') state++;
                else state = c == '\r' ? 1 : 0;
            }
            String[] lines = head.toString("UTF-8").split("\r\n");
            String[] sl = lines[0].split(" ", 3);
            int status = sl.length > 1 ? parseInt(sl[1]) : 0;
            String accept = "";
            int len = -1;
            for (String hl : lines) {
                int c = hl.indexOf(':');
                if (c <= 0) continue;
                String n = hl.substring(0, c).trim().toLowerCase(Locale.ROOT), v = hl.substring(c + 1).trim();
                if (n.equals("sec-websocket-accept")) accept = v;
                if (n.equals("content-length")) len = parseInt(v);
            }
            if (status != 101) {
                // read what the server says (Google answers with a JSON error)
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                try {
                    s.setSoTimeout(Math.min(timeoutMs, 3000));
                    byte[] buf = new byte[2048];
                    int max = len >= 0 ? Math.min(len, 16384) : 16384;
                    while (body.size() < max) {
                        int n = in.read(buf, 0, Math.min(buf.length, max - body.size()));
                        if (n < 0) break;
                        body.write(buf, 0, n);
                    }
                } catch (IOException ignored) { }
                throw new HttpRefused(status, body.toString("UTF-8"));
            }
            MessageDigest sha = MessageDigest.getInstance("SHA-1");
            String want = b64(sha.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            if (!want.equals(accept)) throw new IOException("bad WebSocket answer from the server");
            s.setSoTimeout(0);
            WsClient w = new WsClient(s, in, out, l);
            w.reader = new Thread(w::readLoop, "gemini-ws");
            w.reader.setDaemon(true);
            w.reader.start();
            return w;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) { }
            throw e;
        } catch (Exception e) {
            try { s.close(); } catch (IOException ignored) { }
            throw new IOException(e.toString());
        }
    }

    private static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    boolean isOpen() { return !closed; }

    void sendText(String text) throws IOException { send(0x1, text.getBytes(StandardCharsets.UTF_8)); }

    private void send(int opcode, byte[] payload) throws IOException {
        if (closed) throw new IOException("closed");
        int n = payload.length;
        byte[] mask = new byte[4];
        byte[] frame;
        synchronized (writeLock) {
            rnd.nextBytes(mask);
            int hl = n < 126 ? 2 : (n < 65536 ? 4 : 10);
            frame = new byte[hl + 4 + n];
            frame[0] = (byte) (0x80 | opcode);
            if (n < 126) frame[1] = (byte) (0x80 | n);
            else if (n < 65536) { frame[1] = (byte) (0x80 | 126); frame[2] = (byte) (n >> 8); frame[3] = (byte) n; }
            else {
                frame[1] = (byte) (0x80 | 127);
                for (int i = 0; i < 8; i++) frame[2 + i] = (byte) (((long) n) >>> (8 * (7 - i)));
            }
            System.arraycopy(mask, 0, frame, hl, 4);
            for (int i = 0; i < n; i++) frame[hl + 4 + i] = (byte) (payload[i] ^ mask[i & 3]);
            out.write(frame);
            out.flush();
        }
    }

    /** Says goodbye (1000) and closes; onClose isn't called for a close we asked for. */
    void close() {
        if (closed) return;
        closed = true;
        try {
            if (!closeSent) {
                closeSent = true;
                synchronized (writeLock) {
                    byte[] mask = new byte[4];
                    rnd.nextBytes(mask);
                    byte[] f = {(byte) 0x88, (byte) 0x82, mask[0], mask[1], mask[2], mask[3],
                            (byte) (0x03 ^ mask[0]), (byte) (0xE8 ^ mask[1])};
                    out.write(f);
                    out.flush();
                }
            }
        } catch (IOException ignored) { }
        try { sock.close(); } catch (IOException ignored) { }
    }

    private void readLoop() {
        int code = 1006;
        String reason = "connection lost";
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        try {
            while (!closed) {
                int b0 = in.read(), b1 = in.read();
                if (b0 < 0 || b1 < 0) break;
                boolean fin = (b0 & 0x80) != 0;
                int op = b0 & 0x0f;
                long len = b1 & 0x7f;
                if (len == 126) len = (readByte() << 8) | readByte();
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | readByte(); }
                byte[] mask = null;
                if ((b1 & 0x80) != 0) { mask = new byte[4]; readFully(mask); }
                if (len > 64L * 1024 * 1024) throw new IOException("message too big");
                byte[] p = new byte[(int) len];
                readFully(p);
                if (mask != null) for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];
                if (op == 0x8) {
                    code = p.length >= 2 ? ((p[0] & 0xff) << 8) | (p[1] & 0xff) : 1005;
                    reason = p.length > 2 ? new String(p, 2, p.length - 2, StandardCharsets.UTF_8) : "";
                    if (!closeSent) {
                        closeSent = true;
                        try {
                            synchronized (writeLock) {
                                byte[] mk = new byte[4];
                                rnd.nextBytes(mk);
                                byte[] f = {(byte) 0x88, (byte) 0x82, mk[0], mk[1], mk[2], mk[3],
                                        (byte) (p.length >= 2 ? p[0] ^ mk[0] : 0x03 ^ mk[0]),
                                        (byte) (p.length >= 2 ? p[1] ^ mk[1] : 0xE8 ^ mk[1])};
                                out.write(f);
                                out.flush();
                            }
                        } catch (IOException ignored) { }
                    }
                    break;
                } else if (op == 0x9) {
                    try { send(0xA, p); } catch (IOException ignored) { }
                } else if (op == 0xA) {
                    // pong: nothing to do
                } else if (op == 0x0 || op == 0x1 || op == 0x2) {
                    msg.write(p, 0, p.length);
                    if (fin) {
                        String text = msg.toString("UTF-8");
                        msg.reset();
                        try { listener.onMessage(text); } catch (Throwable ignored) { }
                    }
                }
            }
        } catch (IOException e) {
            if (!closed) reason = "connection lost (" + e.getMessage() + ")";
        }
        boolean wasClosed = closed;
        closed = true;
        try { sock.close(); } catch (IOException ignored) { }
        if (!wasClosed) try { listener.onClose(code, reason); } catch (Throwable ignored) { }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new IOException("the connection ended");
        return b;
    }

    private void readFully(byte[] b) throws IOException {
        int o = 0;
        while (o < b.length) {
            int n = in.read(b, o, b.length - o);
            if (n < 0) throw new IOException("the connection ended");
            o += n;
        }
    }

    // ------------------------------------------------------------------ Base64 (java.util.Base64 needs Android 8)

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64I = new int[128];
    static {
        java.util.Arrays.fill(B64I, -1);
        for (int i = 0; i < 64; i++) B64I[B64[i]] = i;
        B64I['-'] = 62; B64I['_'] = 63;   // the URL-safe letters too
    }

    static String b64(byte[] d) { return b64(d, 0, d.length); }

    static String b64(byte[] d, int off, int len) {
        StringBuilder sb = new StringBuilder((len + 2) / 3 * 4);
        int end = off + len, i = off;
        for (; i + 2 < end; i += 3) {
            int v = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8) | (d[i + 2] & 0xff);
            sb.append(B64[v >> 18]).append(B64[(v >> 12) & 63]).append(B64[(v >> 6) & 63]).append(B64[v & 63]);
        }
        if (end - i == 1) {
            int v = (d[i] & 0xff) << 16;
            sb.append(B64[v >> 18]).append(B64[(v >> 12) & 63]).append("==");
        } else if (end - i == 2) {
            int v = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8);
            sb.append(B64[v >> 18]).append(B64[(v >> 12) & 63]).append(B64[(v >> 6) & 63]).append('=');
        }
        return sb.toString();
    }

    static byte[] unb64(String s) {
        byte[] outb = new byte[s.length() * 3 / 4 + 3];
        int o = 0, acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            int v = c < 128 ? B64I[c] : -1;
            if (v < 0) continue;
            acc = (acc << 6) | v;
            bits += 6;
            if (bits >= 8) { bits -= 8; outb[o++] = (byte) (acc >> bits); }
        }
        return java.util.Arrays.copyOf(outb, o);
    }
}
