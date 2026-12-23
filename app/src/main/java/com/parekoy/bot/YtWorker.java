package com.parekoy.bot;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One long-running Python with yt-dlp already loaded (ytworker.py), shared by every bot
 * in the app. Starting Python and importing yt-dlp for each song was a big part of the
 * wait before a song played; with the worker that cost is paid once, at Start.
 * When the worker can't run, YouTube falls back to running yt-dlp once per song.
 */
final class YtWorker {

    private static YtWorker shared;
    private static int users;

    /** A bot starts using the worker (it starts warming up now). */
    static synchronized void acquire(Platform pf) {
        users++;
        if (shared == null || shared.dead) {
            shared = new YtWorker(pf);
            shared.startAsync();
        }
    }

    /** A bot stopped; the last one out stops the worker. */
    static synchronized void release() {
        users = Math.max(0, users - 1);
        if (users == 0 && shared != null) {
            shared.close();
            shared = null;
        }
    }

    /** The app is exiting: stop the worker now, whoever still uses it. */
    static synchronized void shutdownAll() {
        users = 0;
        if (shared != null) {
            shared.close();
            shared = null;
        }
    }

    /** Whether the worker process is running (for tests and the exit check). */
    static synchronized boolean alive() {
        return shared != null && !shared.dead;
    }

    /**
     * yt-dlp was just updated: stop the worker that has the old yt-dlp loaded and start a
     * new one with the new file. Requests waiting on the old worker fall back to a one-off
     * yt-dlp run, which already uses the new file. Returns false when no bot is running
     * (the next Start loads the new yt-dlp anyway).
     */
    static synchronized boolean restart() {
        if (users == 0 || shared == null) return false;
        Platform pf = shared.pf;
        shared.replaced = true;
        shared.close();
        pf.log("Restarting the yt-dlp worker so it uses the updated yt-dlp");
        shared = new YtWorker(pf);
        shared.startAsync();
        return true;
    }

    private static long lastRevive;

    /** The worker, started again (at most once a minute) if it died while bots run. */
    static synchronized YtWorker get(Platform pf) {
        if (users > 0 && (shared == null || shared.dead)
                && System.currentTimeMillis() - lastRevive > 60000) {
            lastRevive = System.currentTimeMillis();
            pf.log("Starting the yt-dlp worker again");
            shared = new YtWorker(pf);
            shared.startAsync();
        }
        return shared;
    }

    // ------------------------------------------------------------------

    private final Platform pf;
    private volatile Process proc;
    private volatile OutputStream stdin;
    private volatile boolean dead;
    /** Closed by restart(): don't log it as a failure. */
    private volatile boolean replaced;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile boolean readyOk;
    private final Map<String, Pending> pending = new HashMap<>();
    private int nextId = 1;
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(32), r -> {
                Thread t = new Thread(r, "parekoy-ytworker-write");
                t.setDaemon(true);
                return t;
            });

    private static final class Pending {
        final CountDownLatch done = new CountDownLatch(1);
        Map<String, String> reply;
    }

    private YtWorker(Platform pf) { this.pf = pf; }

    private void startAsync() {
        Thread t = new Thread(this::startAndRead, "parekoy-ytworker");
        t.setDaemon(true);
        // 1.9.2: restart() runs on the app's low-priority start-up thread after the yt-dlp update;
        // a thread (and the yt-dlp process it starts) took that low priority, so on some phones
        // (Samsung) every song lookup was slow for the rest of the session.
        t.setPriority(Thread.NORM_PRIORITY);
        t.start();
    }

    private void startAndRead() {
        long t0 = System.currentTimeMillis();
        try {
            String script = readResource("ytworker.py");
            Process p = pf.startYtWorker(script);
            if (p == null) throw new IOException("not available on this device");
            synchronized (this) {
                if (dead) { ProcessCapture.stop(p); return; }
                proc = p;
                stdin = p.getOutputStream();
            }
            final InputStream es = p.getErrorStream();
            Thread errT = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(es, StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = br.readLine()) != null) {
                        l = l.trim();
                        if (!l.isEmpty() && !l.startsWith("WARNING")) pf.log("yt-dlp worker: " + cut(l, 300));
                    }
                } catch (IOException ignored) { }
            }, "parekoy-ytworker-err");
            errT.setDaemon(true);
            errT.setPriority(Thread.NORM_PRIORITY);
            errT.start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (!line.startsWith("{")) continue;
                Map<String, String> m;
                try { m = YouTube.parseFlatJson(line); } catch (Exception e) { continue; }
                String id = m.get("id");
                if ("ready".equals(id)) {
                    readyOk = true;
                    pf.log("yt-dlp ready in " + (System.currentTimeMillis() - t0) + " ms (yt-dlp "
                            + m.get("version") + ", Python " + m.get("python") + ")");
                    ready.countDown();
                    continue;
                }
                Pending pd;
                synchronized (pending) { pd = pending.remove(id); }
                if (pd != null) { pd.reply = m; pd.done.countDown(); }
            }
            if (!replaced) pf.log("yt-dlp worker output closed; songs will use one-off yt-dlp runs");
        } catch (Exception e) {
            if (!replaced) pf.log("yt-dlp worker could not start: " + e.getMessage() + "; songs will use one-off yt-dlp runs");
        } finally { close(); }
    }

    boolean usable(long waitMs) throws InterruptedException {
        if (dead) return false;
        ready.await(waitMs, TimeUnit.MILLISECONDS);
        return readyOk && !dead;
    }

    /**
     * Sends one request and waits for the reply. Returns null when the worker is gone
     * or doesn't answer in time (the caller then falls back to a one-off yt-dlp run).
     */
    Map<String, String> call(Map<String, String> req, long timeoutMs) throws InterruptedException {
        if (!usable(20000)) return null;
        Pending pd = new Pending();
        String id;
        synchronized (pending) {
            id = String.valueOf(nextId++);
            pending.put(id, pd);
        }
        StringBuilder sb = new StringBuilder("{\"id\":").append(json(id));
        // 1.4 Proxy setting: with every request, so on/off takes effect on the next song
        sb.append(",\"proxy\":").append(json(ProxyBridge.localUrl()));
        for (Map.Entry<String, String> e : req.entrySet())
            sb.append(',').append(json(e.getKey())).append(':').append(json(e.getValue()));
        sb.append("}\n");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        FutureTask<Void> send = new FutureTask<>(() -> {
            byte[] request = sb.toString().getBytes(StandardCharsets.UTF_8);
            stdin.write(request);
            stdin.flush();
            return null;
        });
        try {
            writer.execute(send);
            send.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (!pd.done.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                pf.log("yt-dlp worker took over " + timeoutMs / 1000 + " s; trying a one-off run");
                return null;
            }
            return pd.reply;
        } catch (TimeoutException e) {
            // A queued request can simply be removed. A write already in progress may be blocked
            // in the pipe, or may have written only half a request, so retire that worker.
            if (!writer.remove(send)) close();
            pf.log("yt-dlp worker could not send the request in time; trying a one-off run");
            return null;
        } catch (InterruptedException e) {
            writer.remove(send);
            // Keep the shared worker alive: an in-flight send can finish for other bots.
            throw e;
        } catch (ExecutionException e) {
            close();
            return null;
        } catch (RejectedExecutionException | CancellationException e) {
            return null;
        } finally {
            synchronized (pending) { pending.remove(id); }
        }
    }

    synchronized void close() {
        if (dead) return;
        dead = true;
        ready.countDown();
        for (Runnable task : writer.shutdownNow()) ((FutureTask<?>) task).cancel(false);
        synchronized (pending) {
            for (Pending pd : pending.values()) pd.done.countDown();
            pending.clear();
        }
        Process p = proc;
        if (p != null) ProcessCapture.stop(p);
    }

    static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) + "..." : s; }

    static String readResource(String name) throws IOException {
        try (InputStream in = YtWorker.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("missing " + name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return out.toString("UTF-8");
        }
    }
}
