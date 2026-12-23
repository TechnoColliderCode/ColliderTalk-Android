package com.parekoy.bot;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 0.13: how the Python bot sends a Wattpad file by email (send_email_file: SMTP, STARTTLS on port
 * 587, SSL on any other port) and by Telegram (send_telegram_file: the Bot API's sendDocument).
 * The settings are Python's, read from global_settings.json in the Parekoy folder.
 */
public final class Mailer {
    private Mailer() { }

    /** The global_settings.json keys Python reads for these (BotManager.load_settings). */
    public static final class Settings {
        public String gmailSender = "", gmailAppPassword = "", smtpHost = "", telegramBotToken = "";
        public int smtpPort = 465;

        public static Settings load(File f) {
            Settings s = new Settings();
            if (f == null || !f.isFile()) return s;
            try (InputStream in = new FileInputStream(f)) {
                Object j = Json.parse(new String(Wattpad.readAll(in), StandardCharsets.UTF_8));
                if (!(j instanceof Map)) return s;
                s.gmailSender = Json.str(j, "gmail_sender");
                s.gmailAppPassword = Json.str(j, "gmail_app_password");
                s.smtpHost = Json.str(j, "smtp_host");
                s.telegramBotToken = Json.str(j, "telegram_bot_token");
                String port = Json.str(j, "smtp_port").trim();
                if (!port.isEmpty()) s.smtpPort = (int) Double.parseDouble(port);
            } catch (Exception ignored) {
                // Python: a file it can't read leaves everything empty
                return new Settings();
            }
            return s;
        }
    }

    // ------------------------------------------------------------------ email

    public static void sendEmailFile(Settings g, String to, File file, String filename, String fmt) throws IOException {
        String sender = g.gmailSender.trim(), password = g.gmailAppPassword.trim(), host = g.smtpHost.trim();
        if (sender.isEmpty() || password.isEmpty())
            throw new IOException("Email credentials not configured. Please set gmail_sender and gmail_app_password in global_settings.json.");
        if (host.isEmpty())
            throw new IOException("SMTP host not configured. Please set smtp_host in global_settings.json.");
        String body = "Hello!\n\nHere is your requested Wattpad story.\n\nFile: " + filename + "\nFormat: " + fmt.toUpperCase(Locale.ROOT)
                + "\n\nEnjoy reading!\n\n\u2014 PareKoy Music Bot";
        send(g, to, "Your requested Wattpad story: " + filename, body, file, filename);
    }

    /**
     * 0.14: Python _deliver_lyrics_email. Unlike send_email_file it doesn't check the settings
     * first, so missing settings give smtplib's own error (no smtp_host: "please run connect() first").
     */
    public static void sendLyricsEmail(Settings g, String to, File file, String filename, String title) throws IOException {
        if (g.smtpHost.trim().isEmpty()) throw new IOException("please run connect() first");
        String body = "Hello!\n\nHere are the lyrics you requested.\n\nSong: " + title + "\n\nEnjoy!\n\n\u2014 PareKoy Music Bot";
        send(g, to, "Lyrics: " + title, body, file, filename);
    }

    private static void send(Settings g, String to, String subject, String body, File file, String filename) throws IOException {
        String sender = g.gmailSender.trim(), password = g.gmailAppPassword.trim(), host = g.smtpHost.trim();
        byte[] data;
        try (InputStream in = new FileInputStream(file)) { data = Wattpad.readAll(in); }
        String boundary = "===============" + Math.abs(new SecureRandom().nextLong()) + "==";
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US);
        StringBuilder m = new StringBuilder();
        m.append("Content-Type: multipart/mixed; boundary=\"").append(boundary).append("\"\r\n")
         .append("MIME-Version: 1.0\r\n")
         .append("From: PareKoy Bot <").append(sender).append(">\r\n")
         .append("To: ").append(to).append("\r\n")
         .append("Subject: ").append(header(subject)).append("\r\n")
         .append("Date: ").append(df.format(new java.util.Date())).append("\r\n")
         .append("Message-ID: <").append(System.currentTimeMillis()).append('.').append(Math.abs(new SecureRandom().nextInt()))
         .append('@').append(sender.contains("@") ? sender.substring(sender.indexOf('@') + 1) : "parekoy").append(">\r\n\r\n")
         .append("--").append(boundary).append("\r\n")
         .append("Content-Type: text/plain; charset=\"utf-8\"\r\nMIME-Version: 1.0\r\nContent-Transfer-Encoding: base64\r\n\r\n")
         .append(base64Lines(body.getBytes(StandardCharsets.UTF_8)))
         .append("--").append(boundary).append("\r\n")
         .append("Content-Type: application/octet-stream\r\nMIME-Version: 1.0\r\nContent-Transfer-Encoding: base64\r\n")
         .append("Content-Disposition: attachment; filename=\"").append(filename).append("\"\r\n\r\n")
         .append(base64Lines(data))
         .append("--").append(boundary).append("--\r\n");
        Smtp s = new Smtp(host, g.smtpPort);
        try {
            s.open();
            s.login(sender, password);
            s.send(sender, to, m.toString());
            s.quit();
        } finally {
            s.close();
        }
    }

    /** A header value; non-ASCII becomes =?utf-8?b?...?= like Python's email package. */
    static String header(String v) {
        for (int i = 0; i < v.length(); i++)
            if (v.charAt(i) > 126) return "=?utf-8?b?" + base64(v.getBytes(StandardCharsets.UTF_8)) + "?=";
        return v;
    }

    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    static String base64(byte[] d) {
        StringBuilder b = new StringBuilder((d.length + 2) / 3 * 4);
        for (int i = 0; i < d.length; i += 3) {
            int n = (d[i] & 0xFF) << 16 | (i + 1 < d.length ? (d[i + 1] & 0xFF) << 8 : 0) | (i + 2 < d.length ? d[i + 2] & 0xFF : 0);
            b.append(B64[n >> 18 & 63]).append(B64[n >> 12 & 63])
             .append(i + 1 < d.length ? B64[n >> 6 & 63] : '=').append(i + 2 < d.length ? B64[n & 63] : '=');
        }
        return b.toString();
    }

    /** Base64 in 76-character lines, as Python's encoders.encode_base64. */
    static String base64Lines(byte[] d) {
        String s = base64(d);
        StringBuilder b = new StringBuilder(s.length() + s.length() / 38 + 4);
        for (int i = 0; i < s.length(); i += 76) b.append(s, i, Math.min(s.length(), i + 76)).append("\r\n");
        return b.toString();
    }

    /** A small SMTP client: smtplib.SMTP + starttls on 587, smtplib.SMTP_SSL on any other port. */
    static final class Smtp {
        final String host;
        final int port;
        Socket sock;
        BufferedReader in;
        OutputStream out;
        String ehlo = "";

        Smtp(String host, int port) { this.host = host; this.port = port; }

        void open() throws IOException {
            if (port == 587) {
                sock = new Socket();
                sock.connect(new InetSocketAddress(host, port), 30000);
                sock.setSoTimeout(60000);
                streams();
                expect(220, read());
                ehlo();
                if (!ehlo.toUpperCase(Locale.ROOT).contains("STARTTLS")) throw new IOException("STARTTLS extension not supported by server.");
                cmd("STARTTLS", 220);
                sock = tls(sock);
                streams();
                ehlo();
            } else {
                Socket raw = new Socket();
                raw.connect(new InetSocketAddress(host, port), 30000);
                sock = tls(raw);
                sock.setSoTimeout(60000);
                streams();
                expect(220, read());
                ehlo();
            }
        }

        private Socket tls(Socket raw) throws IOException {
            SSLSocket s = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, raw.getPort(), true);
            SSLParameters p = s.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS"); // the certificate must be for this host, as ssl.create_default_context()
            s.setSSLParameters(p);
            s.startHandshake();
            // Android's own host name check as well (Java on a PC has no default one: the line above does it there).
            if (System.getProperty("java.vendor", "").toLowerCase(Locale.ROOT).contains("android")
                    && !javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                s.close();
                throw new IOException("hostname '" + host + "' doesn't match the server's certificate");
            }
            return s;
        }

        private void streams() throws IOException {
            in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            out = sock.getOutputStream();
        }

        private void ehlo() throws IOException {
            String local = "localhost";
            try { local = java.net.InetAddress.getLocalHost().getCanonicalHostName(); } catch (Exception ignored) { }
            write("EHLO " + local);
            String r = read();
            expect(250, r);
            ehlo = r;
        }

        void login(String user, String pass) throws IOException {
            String ext = ehlo.toUpperCase(Locale.ROOT);
            if (!ext.contains("AUTH")) throw new IOException("SMTP AUTH extension not supported by server.");
            if (ext.matches("(?s).*AUTH[ =][^\\n]*PLAIN.*")) {
                byte[] u = user.getBytes(StandardCharsets.UTF_8), p = pass.getBytes(StandardCharsets.UTF_8);
                byte[] a = new byte[u.length + p.length + 2];
                System.arraycopy(u, 0, a, 1, u.length);
                System.arraycopy(p, 0, a, u.length + 2, p.length);
                write("AUTH PLAIN " + base64(a));
                expect(235, read());
            } else {
                cmd("AUTH LOGIN", 334);
                cmd(base64(user.getBytes(StandardCharsets.UTF_8)), 334);
                write(base64(pass.getBytes(StandardCharsets.UTF_8)));
                expect(235, read());
            }
        }

        void send(String from, String to, String message) throws IOException {
            cmd("MAIL FROM:<" + from + ">", 250);
            write("RCPT TO:<" + to + ">");
            String r = read();
            if (code(r) != 250 && code(r) != 251) throw new IOException("{'" + to + "': " + pyErr(r) + "}");
            cmd("DATA", 354);
            StringBuilder b = new StringBuilder();
            for (String line : message.split("\r\n", -1)) b.append(line.startsWith(".") ? "." : "").append(line).append("\r\n");
            b.append(".\r\n");
            out.write(b.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            expect(250, read());
        }

        void quit() { try { write("QUIT"); read(); } catch (Exception ignored) { } }

        void close() { try { if (sock != null) sock.close(); } catch (Exception ignored) { } }

        private void cmd(String c, int want) throws IOException { write(c); expect(want, read()); }

        private void write(String s) throws IOException {
            out.write((s + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        /** One reply, all its lines ("250-..." until "250 ..."). */
        private String read() throws IOException {
            StringBuilder b = new StringBuilder();
            while (true) {
                String l = in.readLine();
                if (l == null) throw new IOException("Connection unexpectedly closed");
                b.append(l).append('\n');
                if (l.length() < 4 || l.charAt(3) != '-') break;
            }
            return b.toString();
        }

        private static int code(String r) {
            try { return Integer.parseInt(r.substring(0, 3)); } catch (Exception e) { return -1; }
        }

        /** Like smtplib's errors: (535, '5.7.8 Username and Password not accepted...'). */
        private static String pyErr(String r) {
            StringBuilder t = new StringBuilder();
            for (String l : r.split("\n")) if (l.length() > 4) t.append(t.length() > 0 ? "\n" : "").append(l.substring(4));
            return "(" + code(r) + ", '" + t + "')";
        }

        private static void expect(int want, String r) throws IOException {
            if (code(r) != want) throw new IOException(pyErr(r));
        }
    }

    // ------------------------------------------------------------------ Telegram

    static String telegramApi = System.getProperty("parekoy.telegramApi", "https://api.telegram.org");

    public static void sendTelegramFile(Settings g, String chatId, File file, String caption) throws IOException {
        String token = g.telegramBotToken.trim();
        if (token.isEmpty())
            throw new IOException("Telegram bot token not configured. Please add 'telegram_bot_token' to global_settings.json.");
        byte[] data;
        try (InputStream in = new FileInputStream(file)) { data = Wattpad.readAll(in); }
        byte[] rnd = new byte[16];
        new SecureRandom().nextBytes(rnd);
        StringBuilder hex = new StringBuilder();
        for (byte x : rnd) hex.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        String boundary = "----TgBotBoundary" + hex;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "chat_id", chatId);
        field(body, boundary, "caption", caption);
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"document\"; filename=\"" + file.getName()
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(data);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpURLConnection c = (HttpURLConnection) new URL(telegramApi + "/bot" + token + "/sendDocument").openConnection();
        c.setConnectTimeout(60000);
        c.setReadTimeout(60000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        c.setFixedLengthStreamingMode(body.size());
        try (OutputStream o = c.getOutputStream()) { body.writeTo(o); }
        int code = c.getResponseCode();
        if (code >= 400) {
            InputStream es = c.getErrorStream();
            String err = es == null ? "" : new String(Wattpad.readAll(es), StandardCharsets.UTF_8);
            if (err.trim().isEmpty()) err = c.getResponseMessage() == null ? "" : c.getResponseMessage();
            throw new IOException("Telegram HTTP " + code + ": " + err);
        }
        Object res = Json.parse(new String(Wattpad.readAll(c.getInputStream()), StandardCharsets.UTF_8));
        if (!(res instanceof Map) || !Boolean.TRUE.equals(((Map<?, ?>) res).get("ok"))) {
            String d = Json.str(res, "description");
            throw new IOException("Telegram API error: " + (d.isEmpty() ? "Unknown error" : d));
        }
    }

    private static void field(ByteArrayOutputStream b, String boundary, String name, String value) throws IOException {
        b.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
