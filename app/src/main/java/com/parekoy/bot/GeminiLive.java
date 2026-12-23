package com.parekoy.bot;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 1.8: a Gemini Live voice chat in the bot's channel (gm / gemini).
 *
 * Everyone in the bot's channel is heard. Each person's TeamTalk voice is turned into 16 kHz
 * mono, and the voices are mixed into the one microphone stream the Live API takes (people who
 * talk over each other are heard together, the way a room microphone would hear them). When a
 * new person starts talking, Gemini gets a short note with their name, so it can answer them by
 * name. Gemini's answer (24 kHz) is turned into 48 kHz and played through the bot's clean output
 * (see GeminiVoice), and the music goes down while the chat is on.
 *
 * Google's Live API: wss://generativelanguage.googleapis.com/ws/
 *   google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent, the key in the
 * x-goog-api-key header (never in the link, so it can't end up in a log). Sessions last about 10
 * minutes per connection: Google sends goAway first, and the chat carries on in a new connection
 * with the session resumption handle; the sliding context window lets it run past 15 minutes.
 */
public final class GeminiLive {

    /** Google's address; the tests point it at the local stand-in. */
    static volatile String endpoint = System.getProperty("parekoy.gemini.url",
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent");
    /** Gemini 3.8 Live, Google's current Live model (Nov 2026). */
    static volatile String model = System.getProperty("parekoy.gemini.model", "gemini-3.8-live");
    /** The chat ends after this long with nobody talking and Gemini quiet. */
    static volatile long silenceMs = Long.getLong("parekoy.gemini.silence", 120_000L);

    static final int IN_RATE = 16000, OUT_RATE = 24000;
    private static final int TICK_MS = 40, TICK_SAMPLES = IN_RATE * TICK_MS / 1000;   // 640
    private static final int PREBUFFER = IN_RATE * 120 / 1000;   // 120 ms per person, against network jitter
    private static final int USER_MAX = IN_RATE * 2;              // keep at most 2 s per person
    private static final double TALK_RMS = 330;                   // about -40 dBFS: someone is really talking
    private static final int LABEL_TICKS = 8;                     // 320 ms of talking before the name note

    interface Host {
        void log(String line);
        /** A channel message from the bot. */
        void say(String text);
        /** Gemini's voice, 24 kHz mono. */
        void audio(short[] pcm24k);
        /** Gemini was interrupted: drop what it hasn't said yet. */
        void interrupted();
        /** True while Gemini's voice is still being played. */
        boolean speaking();
        /** The chat is over (once), after the message for the channel was sent. */
        void ended();
    }

    private final String apiKey;
    private final Host host;
    final String startedBy;
    private final long startedAt = System.currentTimeMillis();

    private final Object lock = new Object();
    private volatile Conn conn;          // the connection audio goes to
    private volatile boolean ending;
    private volatile boolean muted;
    private volatile String voiceName = "Puck";
    private volatile boolean ready;      // setupComplete seen at least once
    private volatile String handle;      // session resumption handle
    private volatile long goAwayAt;      // reconnect before this
    private volatile boolean resuming;
    private int resumeFails;
    private final List<String> heldWhileResuming = new ArrayList<>();
    private int heldSamples;

    private final ConcurrentHashMap<Integer, UserIn> users = new ConcurrentHashMap<>();
    private volatile long lastVoice = System.currentTimeMillis();
    private volatile long geminiUntil;
    private int oddByte = -1; // 1.8.1: the spare byte of an odd-sized audio chunk

    /** 1.8.1: Gemini's 16-bit audio from one chunk. An odd-sized chunk keeps its last byte for the
     *  next one, so the samples stay lined up instead of turning into noise. */
    short[] pcmOf(byte[] b) {
        if (b == null) b = new byte[0];
        if (oddByte >= 0) {
            byte[] nb = new byte[b.length + 1];
            nb[0] = (byte) oddByte;
            System.arraycopy(b, 0, nb, 1, b.length);
            b = nb;
            oddByte = -1;
        }
        if ((b.length & 1) == 1) oddByte = b[b.length - 1] & 0xff;
        short[] pcm = new short[b.length / 2];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) ((b[2 * i] & 0xff) | (b[2 * i + 1] << 8));
        return pcm;
    }
    private Thread mixer;
    private Set<String> lastLabel = new LinkedHashSet<>();

    // counts, for the tests and the log
    volatile long sentAudioMs, gotAudioMs, labelsSent, streamEnds, resumes, gotChunks, interruptions;

    GeminiLive(String apiKey, String startedBy, String voiceName, Host host) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.startedBy = startedBy;
        this.voiceName=voiceName==null?"Puck":voiceName;
        this.host = host;
    }

    boolean isReady() { return ready && !ending; }
    boolean isEnding() { return ending; }
    public synchronized void setMuted(boolean value) { muted=value; if(value) { users.clear(); host.interrupted(); } }
    public synchronized boolean muted() { return muted; }
    synchronized void setVoiceName(String value) { if(value!=null && value.matches("[A-Za-z0-9_-]{1,32}")) voiceName=value; }
    synchronized String voiceName() { return voiceName; }
    long ageMs() { return System.currentTimeMillis() - startedAt; }

    // ------------------------------------------------------------------ start and end

    void start() {
        Thread t = new Thread(() -> {
            try {
                Conn c = open(null);
                synchronized (lock) { if (ending) { c.ws.close(); return; } conn = c; oddByte = -1; }
                ready = true;
                lastVoice = System.currentTimeMillis();
                host.log("Gemini: session started (" + model + ")");
                host.say("Gemini is listening. Everyone in this channel can talk to it. Type gm stop to end the chat.");
                mixer = new Thread(this::mixLoop, "gemini-mix");
                mixer.setDaemon(true);
                mixer.start();
            } catch (Refused r) {
                finish(r.userMessage, "could not start: " + r.logMessage);
            }
        }, "gemini-start");
        t.setDaemon(true);
        t.start();
    }

    /** gm stop, the channel emptied, the bot left: ends quietly or with a message. */
    void stop(String message, String why) { finish(message, why); }

    private void finish(String message, String why) {
        Conn c;
        synchronized (lock) {
            if (ending) return;
            ending = true;
            c = conn;
            conn = null;
        }
        if (c != null) {
            try { c.ws.sendText("{\"realtimeInput\":{\"audioStreamEnd\":true}}"); } catch (IOException ignored) { }
            c.ws.close();
        }
        host.log("Gemini: session ended (" + why + ") after " + (ageMs() / 1000) + " s; sent " + sentAudioMs
                + " ms of voice, got " + gotAudioMs + " ms back, " + resumes + " reconnects");
        if (message != null && !message.isEmpty()) host.say(message);
        host.ended();
    }

    // ------------------------------------------------------------------ the connection

    /** Why a chat couldn't start or go on: the plain words for the channel, and the detail for the log. */
    static final class Refused extends Exception {
        final String userMessage, logMessage;
        final boolean fatal;   // no point trying again (key, quota, country, model)
        Refused(String user, String log, boolean fatal) { super(log); userMessage = user; logMessage = log; this.fatal = fatal; }
    }

    private final class Conn implements WsClient.Listener {
        WsClient ws;
        final CountDownLatch setup = new CountDownLatch(1);
        volatile int closeCode = -1;
        volatile String closeReason = "";

        @Override public void onMessage(String text) { handleMessage(this, text); }

        @Override public void onClose(int code, String reason) {
            closeCode = code;
            closeReason = reason == null ? "" : reason;
            setup.countDown();
            connectionClosed(this, code, closeReason);
        }
    }

    private Conn open(String resumeHandle) throws Refused {
        if (apiKey.isEmpty()) throw new Refused(noKeyMessage(), "no API key", true);
        Conn c = new Conn();
        Map<String, String> h = new HashMap<>();
        h.put("x-goog-api-key", apiKey);
        try {
            c.ws = WsClient.connect(endpoint, h, 15000, c);
        } catch (WsClient.HttpRefused e) {
            throw classify(e.status, e.body);
        } catch (UnknownHostException e) {
            throw new Refused("Gemini couldn't be reached: the phone can't find Google's server. Check the phone's internet.", "unknown host " + e.getMessage(), false);
        } catch (SocketTimeoutException e) {
            throw new Refused("Gemini couldn't be reached: Google's server didn't answer in time. Check the phone's internet and try again.", "timeout", false);
        } catch (IOException e) {
            throw new Refused("Gemini couldn't be reached. Check the phone's internet and try again.", String.valueOf(e.getMessage()), false);
        }
        try {
            c.ws.sendText(setupJson(resumeHandle));
            if (!c.setup.await(15, TimeUnit.SECONDS)) {
                c.ws.close();
                throw new Refused("Gemini didn't answer in time. Try again in a moment.", "no setupComplete in 15 s", false);
            }
        } catch (InterruptedException e) {
            c.ws.close();
            throw new Refused("", "interrupted", true);
        } catch (IOException e) {
            throw new Refused("Gemini couldn't be reached. Check the phone's internet and try again.", String.valueOf(e.getMessage()), false);
        }
        if (c.closeCode >= 0) throw classify(c.closeCode, c.closeReason);
        return c;
    }

    /** The app's Test key button: asks Google about the Live model with the key (no chat, nothing used up).
     *  Plain words back; the key is sent in the x-goog-api-key header only. */
    public static String testKey(String key) {
        key = key == null ? "" : key.trim();
        if (key.isEmpty()) return "Paste a key first.";
        String base = System.getProperty("parekoy.gemini.rest", "https://generativelanguage.googleapis.com/v1beta/models/");
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(base + model).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            if (code == 200) return "Google accepted the key. Type gm in a channel with the bot to talk to Gemini.";
            java.io.InputStream es = c.getErrorStream();
            String body = "";
            if (es != null) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = es.read(buf)) > 0 && bo.size() < 16384) bo.write(buf, 0, n);
                body = bo.toString("UTF-8");
            }
            return classify(code, body).userMessage;
        } catch (UnknownHostException e) {
            return "Google couldn't be reached. Check the phone's internet.";
        } catch (IOException e) {
            return "Google couldn't be reached (" + e.getMessage() + "). Check the phone's internet.";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static String noKeyMessage() {
        return "Gemini needs a Google AI (Gemini) API key first. The bot's owner can add one in the Parekoy app: More options, Gemini API key. Type h for help.";
    }

    /** Google's refusals in plain words: an HTTP status and its JSON, or a WebSocket close code and reason. */
    static Refused classify(int code, String detail) {
        String d = detail == null ? "" : detail;
        String low = d.toLowerCase(Locale.ROOT);
        String log = "code " + code + ": " + shorten(d, 300);
        if (code == 429 || low.contains("resource_exhausted") || low.contains("quota") || low.contains("rate limit")
                || low.contains("exceeded your") || low.contains("too many requests"))
            return new Refused("Gemini's free limit is used up for now, try again later. (Google says this API key has reached its limit.)", log, true);
        if (low.contains("location") || low.contains("region") || low.contains("country") || low.contains("not available in your"))
            return new Refused("Google doesn't offer Gemini where this phone is connecting from, so it refused the chat. A VPN on the phone may help.", log, true);
        if (low.contains("api key") || low.contains("api_key") || low.contains("unauthenticated") || code == 401
                || (code == 400 && low.contains("key")))
            return new Refused("Google didn't accept the Gemini API key. The bot's owner can check it in the Parekoy app: More options, Gemini API key.", log, true);
        if (code == 403 || low.contains("permission_denied") || low.contains("permission denied"))
            return new Refused("Google refused this Gemini API key (permission denied). The bot's owner can check that the key is for the Gemini API.", log, true);
        if (code == 404 || low.contains("not found") || low.contains("is not supported for"))
            return new Refused("Google doesn't offer the Gemini Live model to this API key.", log, true);
        if (code == 1000 || code == 1001 || code == 1006 || code == 1011 || code == 1012 || code == 1013 || code >= 500 && code < 600)
            return new Refused("Gemini's connection dropped. Try again in a moment.", log, false);
        return new Refused("Gemini stopped: " + shorten(d.isEmpty() ? ("error " + code) : d, 120), log, true);
    }

    private static String shorten(String s, int n) {
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }

    static String systemText() {
        return "You are Gemini, a friendly voice assistant in a TeamTalk voice channel, talking with a group of people "
                + "through a music bot called Parekoy. Keep your answers short and natural, like spoken conversation: "
                + "usually one to three sentences, unless someone asks for more. Always reply in the language the person "
                + "is speaking (for example Tagalog, English or Persian). Several people can talk to you. When someone new "
                + "starts talking you get a short note like [Elle is speaking]; use their name when it helps, and never read "
                + "these notes aloud. If you can't make out what was said, ask them to say it again.";
    }

    private String setupJson(String resumeHandle) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"setup\":{\"model\":\"models/").append(esc(model)).append("\",")
                .append("\"generationConfig\":{\"responseModalities\":[\"AUDIO\"],\"speechConfig\":{\"voiceConfig\":{\"prebuiltVoiceConfig\":{\"voiceName\":\"").append(esc(voiceName)).append("\"}}}},")

                .append("\"systemInstruction\":{\"parts\":[{\"text\":\"").append(esc(systemText())).append("\"}]},")
                .append("\"contextWindowCompression\":{\"slidingWindow\":{}},")
                .append("\"sessionResumption\":{");
        if (resumeHandle != null) sb.append("\"handle\":\"").append(esc(resumeHandle)).append('"');
        sb.append("}}}");
        return sb.toString();
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ what Google sends

    @SuppressWarnings("unchecked")
    private void handleMessage(Conn c, String text) {
        Object o;
        try { o = Json.parse(text); } catch (Exception e) { return; }
        if (!(o instanceof Map)) return;
        Map<String, Object> m = (Map<String, Object>) o;
        if (m.containsKey("setupComplete")) { c.setup.countDown(); return; }
        Object sc = m.get("serverContent");
        if (sc instanceof Map) {
            Map<String, Object> s = (Map<String, Object>) sc;
            if (Boolean.TRUE.equals(s.get("interrupted"))) {
                interruptions++;
                if (c == conn) host.interrupted();
            }
            Object mt = s.get("modelTurn");
            if (mt instanceof Map && c == conn) {
                Object parts = ((Map<String, Object>) mt).get("parts");
                if (parts instanceof List) for (Object p : (List<Object>) parts) {
                    if (!(p instanceof Map)) continue;
                    Object inl = ((Map<String, Object>) p).get("inlineData");
                    if (!(inl instanceof Map)) continue;
                    String mime = Json.str(inl, "mimeType");
                    if (!mime.startsWith("audio/pcm")) continue;
                    byte[] b = WsClient.unb64(Json.str(inl, "data"));
                    short[] pcm = pcmOf(b); // 1.8.1
                    if (pcm.length == 0) continue;
                    long ms = pcm.length * 1000L / OUT_RATE;
                    gotAudioMs += ms;
                    gotChunks++;
                    long now = System.currentTimeMillis();
                    geminiUntil = Math.max(geminiUntil, now) + ms;
                    if (!muted) host.audio(pcm);
                }
            }
            return;
        }
        Object ru = m.get("sessionResumptionUpdate");
        if (ru instanceof Map) {
            String nh = Json.str(ru, "newHandle");
            Object res = ((Map<String, Object>) ru).get("resumable");
            if (!nh.isEmpty() && !Boolean.FALSE.equals(res)) handle = nh;
            return;
        }
        Object ga = m.get("goAway");
        if (ga instanceof Map) {
            long left = parseDuration(Json.str(ga, "timeLeft"));
            host.log("Gemini: Google will end this connection in " + left + " ms; carrying on in a new one");
            if (c == conn) {
                goAwayAt = System.currentTimeMillis() + Math.max(0, left);
                resumeSoon("goAway");
            }
        }
    }

    /** "9.5s" (protobuf Duration) to milliseconds. */
    static long parseDuration(String s) {
        try {
            s = s.trim();
            if (s.endsWith("s")) s = s.substring(0, s.length() - 1);
            return (long) (Double.parseDouble(s) * 1000);
        } catch (Exception e) { return 0; }
    }

    private void connectionClosed(Conn c, int code, String reason) {
        if (ending || c != conn) return;
        Refused r = classify(code, reason);
        host.log("Gemini: connection closed, " + r.logMessage);
        if (r.fatal || handle == null) { finish(r.userMessage, "closed: " + r.logMessage); return; }
        resumeSoon("closed " + code);
    }

    /** Opens a new connection with the resumption handle and moves the chat over, without a gap. */
    private void resumeSoon(String why) {
        synchronized (lock) {
            if (resuming || ending) return;
            resuming = true;
        }
        Thread t = new Thread(() -> {
            long backoff = 500;
            while (!ending) {
                String h = handle;
                if (h == null) { finish("Gemini's connection ended. Type gm to start a new chat.", "no resumption handle (" + why + ")"); break; }
                try {
                    Conn nc = open(h);
                    Conn old;
                    List<String> held;
                    synchronized (lock) {
                        if (ending) { nc.ws.close(); break; }
                        old = conn;
                        conn = nc;
                        held = new ArrayList<>(heldWhileResuming);
                        heldWhileResuming.clear();
                        heldSamples = 0;
                        resuming = false;
                        resumeFails = 0;
                        goAwayAt = 0;   // the goAway was the old connection's: the new one is fine
                    }
                    for (String msg : held) try { nc.ws.sendText(msg); } catch (IOException ignored) { }
                    resumes++;
                    host.log("Gemini: carried on in a new connection (" + why + ")");
                    if (old != null) old.ws.close();
                    return;
                } catch (Refused r) {
                    host.log("Gemini: reconnect failed, " + r.logMessage);
                    if (r.fatal || ++resumeFails >= 4) { finish(r.userMessage, "reconnect failed: " + r.logMessage); break; }
                    try { Thread.sleep(backoff); } catch (InterruptedException e) { break; }
                    backoff *= 2;
                }
            }
            synchronized (lock) { resuming = false; }
        }, "gemini-resume");
        t.setDaemon(true);
        t.start();
    }

    private void send(String json, int samples) {
        Conn c;
        synchronized (lock) {
            if (ending) return;
            if (resuming) {
                // keep up to 8 s while the new connection opens; the oldest goes first
                heldWhileResuming.add(json);
                heldSamples += samples;
                while (heldSamples > IN_RATE * 8 && heldWhileResuming.size() > 1) {
                    heldWhileResuming.remove(0);
                    heldSamples -= TICK_SAMPLES;
                }
                return;
            }
            c = conn;
        }
        if (c == null) return;
        try { c.ws.sendText(json); } catch (IOException e) { /* onClose takes care of it */ }
    }

    // ------------------------------------------------------------------ voices from the channel

    /** One person's voice, already 16 kHz mono, waiting for the mixer. */
    private static final class UserIn {
        final String nick;
        final short[] buf = new short[USER_MAX];
        int r, n;
        boolean playing;
        long lastBlock;
        int talkTicks;
        final Down3 down = new Down3();
        UserIn(String nick) { this.nick = nick; }

        void put(short[] s, int len) {
            for (int i = 0; i < len; i++) {
                if (n == buf.length) { r = (r + 1) % buf.length; n--; }   // too far behind: drop the oldest
                buf[(r + n) % buf.length] = s[i];
                n++;
            }
        }
    }

    /** Bot thread: a TeamTalk voice block (16-bit PCM) from someone in the bot's channel. */
    void userAudio(int uid, String nick, byte[] pcm, int channels, int rate) {
        if (!ready || ending || pcm == null || channels <= 0) return;
        UserIn u = users.get(uid);
        if (u == null || !u.nick.equals(nick)) { u = new UserIn(nick); users.put(uid, u); }
        int frames = pcm.length / (2 * channels);
        float[] mono = new float[frames];
        for (int f = 0; f < frames; f++) {
            float sum = 0;
            for (int ch = 0; ch < channels; ch++) {
                int i = 2 * (f * channels + ch);
                sum += (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            }
            mono[f] = sum / channels;
        }
        float[] at48 = rate == 48000 ? mono : resampleLinear(mono, rate, 48000);
        synchronized (u) {
            // 1.9.23: muted only holds back Gemini's own voice (host.audio is skipped below); the
            // voices still go up, as the mute reply promises ("It keeps listening").
            short[] out = u.down.process(at48);
            u.put(out, out.length);
            u.lastBlock = System.currentTimeMillis();
        }
    }

    /** Someone left the channel: their unsent voice goes. */
    void userGone(int uid) { users.remove(uid); }

    private void mixLoop() {
        long next = System.currentTimeMillis();
        boolean streaming = false;
        long lastSent = 0;
        int[] acc = new int[TICK_SAMPLES];
        byte[] bytes = new byte[TICK_SAMPLES * 2];
        while (!ending) {
            next += TICK_MS;
            long wait = next - System.currentTimeMillis();
            if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { break; }
            else if (wait < -1000) next = System.currentTimeMillis();   // the phone slept: don't rush to catch up
            long now = System.currentTimeMillis();
            java.util.Arrays.fill(acc, 0);
            boolean any = false;
            Set<String> talkers = new LinkedHashSet<>();
            for (UserIn u : users.values()) {
                synchronized (u) {
                    if (!u.playing && u.n >= PREBUFFER) u.playing = true;
                    if (!u.playing) continue;
                    int take = Math.min(u.n, TICK_SAMPLES);
                    double e = 0;
                    for (int i = 0; i < take; i++) {
                        short s = u.buf[(u.r + i) % u.buf.length];
                        acc[i] += s;
                        e += (double) s * s;
                    }
                    u.r = (u.r + take) % u.buf.length;
                    u.n -= take;
                    if (take > 0) any = true;
                    boolean talking = take > 0 && Math.sqrt(e / TICK_SAMPLES) > TALK_RMS;
                    if (talking) { u.talkTicks++; lastVoice = now; }
                    if (u.talkTicks >= LABEL_TICKS) talkers.add(u.nick);
                    if (u.n == 0 && now - u.lastBlock > 300) { u.playing = false; u.talkTicks = 0; }
                }
            }
            if (any) {
                // the voices together; a loud moment is turned down as a whole, never clipped
                int peak = 0;
                for (int v : acc) { int a = Math.abs(v); if (a > peak) peak = a; }
                float g = peak > 32000 ? 32000f / peak : 1f;
                for (int i = 0; i < TICK_SAMPLES; i++) {
                    int v = Math.round(acc[i] * g);
                    bytes[2 * i] = (byte) v;
                    bytes[2 * i + 1] = (byte) (v >> 8);
                }
                if (!talkers.isEmpty() && !lastLabel.containsAll(talkers)) {
                    lastLabel = talkers;
                    String names = joinNames(talkers);
                    labelsSent++;
                    send("{\"clientContent\":{\"turns\":[{\"role\":\"user\",\"parts\":[{\"text\":\"["
                            + esc(names) + (talkers.size() == 1 ? " is" : " are") + " speaking]\"}]}],\"turnComplete\":false}}", 0);
                }
                send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\""
                        + WsClient.b64(bytes) + "\"}}}", TICK_SAMPLES);
                sentAudioMs += TICK_MS;
                streaming = true;
                lastSent = now;
            } else if (streaming && now - lastSent > 500) {
                // nobody is sending: tell Gemini the microphone is off, so it answers now and
                // no silence is sent (silence would use up the key's allowance)
                send("{\"realtimeInput\":{\"audioStreamEnd\":true}}", 0);
                streamEnds++;
                streaming = false;
            }
            // silence from everyone, and Gemini quiet: the chat ends
            long quietSince = Math.max(lastVoice, geminiUntil);
            if (host.speaking()) quietSince = now;
            if (now - quietSince > silenceMs) {
                finish("Gemini chat ended: nobody talked for " + (silenceMs >= 60000 ? (silenceMs / 60000) + " minutes" : (silenceMs / 1000) + " seconds") + ". Type gm to start again.", "silence");
                return;
            }
            // a goAway that wasn't acted on yet (resume failed to start): try again
            if (goAwayAt > 0 && !resuming && conn != null && now > goAwayAt - 2000 && now < goAwayAt) resumeSoon("goAway again");
        }
    }

    private static String joinNames(Set<String> names) {
        List<String> l = new ArrayList<>(names);
        if (l.size() == 1) return l.get(0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) b.append(i == l.size() - 1 ? " and " : ", ");
            b.append(l.get(i));
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ sample rates

    static float[] resampleLinear(float[] in, int from, int to) {
        if (from <= 0 || in.length == 0) return in;
        int n = (int) ((long) in.length * to / from);
        float[] out = new float[n];
        double step = (double) from / to;
        for (int i = 0; i < n; i++) {
            double p = i * step;
            int a = (int) p;
            double f = p - a;
            float x0 = in[Math.min(a, in.length - 1)], x1 = in[Math.min(a + 1, in.length - 1)];
            out[i] = (float) (x0 + (x1 - x0) * f);
        }
        return out;
    }

    /** Windowed-sinc low-pass taps (Blackman), gain 1 at DC. */
    static float[] lowpass(int taps, double cutoffHz, double rate) {
        float[] h = new float[taps];
        double fc = cutoffHz / rate, sum = 0, mid = (taps - 1) / 2.0;
        for (int i = 0; i < taps; i++) {
            double x = i - mid;
            double sinc = x == 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * x) / (Math.PI * x);
            double w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (taps - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (taps - 1));
            h[i] = (float) (sinc * w);
            sum += h[i];
        }
        for (int i = 0; i < taps; i++) h[i] /= sum;
        return h;
    }

    /** 48 kHz to 16 kHz: a 7 kHz low-pass first, so nothing above 8 kHz folds back as hiss. */
    static final class Down3 {
        private static final float[] H = lowpass(63, 7000, 48000);
        private final float[] hist = new float[H.length];
        private int pos, phase;

        short[] process(float[] in) {
            short[] out = new short[(in.length + 2 - phase) / 3 + 1];
            int o = 0;
            for (float x : in) {
                hist[pos] = x;
                pos = (pos + 1) % hist.length;
                if (phase == 0) {
                    double acc = 0;
                    int idx = pos;
                    for (float h : H) { acc += h * hist[idx]; idx = (idx + 1) % hist.length; }
                    int v = (int) Math.round(acc);
                    out[o++] = (short) Math.max(-32768, Math.min(32767, v));
                }
                phase = (phase + 1) % 3;
            }
            return java.util.Arrays.copyOf(out, o);
        }
    }

    /** 24 kHz to 48 kHz: each sample becomes two, and a half-band low-pass removes the mirror image
     *  above 12 kHz (a plain copy would add a metallic ring). Floats in, floats out (1.0 = full scale). */
    static final class Up2 {
        private static final float[] H = lowpass(48, 11000, 48000);
        private static final float[] EVEN = new float[H.length / 2], ODD = new float[H.length / 2];
        static {
            for (int i = 0; i < H.length / 2; i++) { EVEN[i] = 2 * H[2 * i]; ODD[i] = 2 * H[2 * i + 1]; }
        }
        private final float[] hist = new float[H.length / 2];
        private int pos;

        float[] process(short[] in) {
            float[] out = new float[in.length * 2];
            int n = hist.length;
            for (int k = 0; k < in.length; k++) {
                hist[pos] = in[k] / 32768f;
                pos = (pos + 1) % n;
                double a = 0, b = 0;
                // newest sample first
                for (int j = 0; j < n; j++) {
                    float x = hist[(pos - 1 - j + 2 * n) % n];
                    a += EVEN[j] * x;
                    b += ODD[j] * x;
                }
                out[2 * k] = (float) a;
                out[2 * k + 1] = (float) b;
            }
            return out;
        }

        void reset() { java.util.Arrays.fill(hist, 0); }
    }
}
