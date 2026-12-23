package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 0.14: the bits of Python's urllib that the lyrics and AI code (copied from Python 3.3) rely on:
 * urllib.parse.quote, urllib.request.urlopen with headers and a timeout, str.strip(), and the
 * text Python puts in its error messages ("HTTP Error 403: Forbidden", "The read operation timed out").
 */
final class PyNet {
    private PyNet() { }

    /** An error with the text str(exception) has in Python. */
    static final class PyError extends IOException {
        final int code;
        PyError(String msg, int code) { super(msg); this.code = code; }
    }

    /** urllib.parse.quote(s, safe): UTF-8, letters, digits and "_.-~" are kept, so is anything in safe. */
    static String quote(String s, String safe) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 0xff;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '-' || c == '~' || (c < 128 && safe.indexOf(c) >= 0)) {
                b.append((char) c);
            } else {
                b.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                 .append(Character.toUpperCase(Character.forDigit(c & 15, 16)));
            }
        }
        return b.toString();
    }

    /** Python's str.isspace() for one character. */
    static boolean isSpace(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85 || (c >= 0x1c && c <= 0x1f);
    }

    /** Python's str.strip() with no argument. */
    static String strip(String s) {
        int a = 0, e = s.length();
        while (a < e && isSpace(s.charAt(a))) a++;
        while (e > a && isSpace(s.charAt(e - 1))) e--;
        return s.substring(a, e);
    }

    /** Python's len() (code points, not UTF-16 units). */
    static int len(String s) { return s.codePointCount(0, s.length()); }

    /**
     * urllib.request.urlopen(Request(url, headers=headers), timeout=timeout).read(). Redirects are
     * followed like urllib does; an HTTP error status throws "HTTP Error 404: Not Found".
     */
    static byte[] get(String url, Map<String, String> headers, int timeoutSeconds) throws IOException {
        String u = url;
        for (int hop = 0; hop < 10; hop++) {
            boolean connected = false;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(timeoutSeconds * 1000);
                c.setReadTimeout(timeoutSeconds * 1000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept-Encoding", "identity");
                for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
                c.connect();
                connected = true;
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc != null) {
                        u = new URL(new URL(u), loc).toString();
                        continue;
                    }
                }
                if (code >= 400) {
                    String msg = c.getResponseMessage();
                    if (msg == null || msg.isEmpty()) msg = reason(code);
                    throw new PyError("HTTP Error " + code + ": " + msg, code);
                }
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    return out.toByteArray();
                }
            } catch (PyError e) {
                throw e;
            } catch (SocketTimeoutException e) {
                // Python: a timeout while waiting for the answer is "The read operation timed out";
                // one while connecting comes wrapped in urlopen's URLError.
                throw new PyError(connected ? "The read operation timed out" : "<urlopen error timed out>", 0);
            } catch (UnknownHostException e) {
                throw new PyError("<urlopen error [Errno 11001] getaddrinfo failed>", 0);
            } catch (IOException e) {
                String m = e.getMessage();
                throw new PyError(connected ? (m == null ? e.toString() : m) : "<urlopen error " + (m == null ? e.toString() : m) + ">", 0);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new PyError("HTTP Error 310: The HTTP server returned a redirect error that would lead to an infinite loop.", 310);
    }

    /** http.HTTPStatus phrases, for servers (HTTP/2) that send none. */
    static String reason(int code) {
        switch (code) {
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 408: return "Request Timeout";
            case 410: return "Gone";
            case 429: return "Too Many Requests";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            case 503: return "Service Unavailable";
            case 504: return "Gateway Timeout";
            default: return "";
        }
    }
}
