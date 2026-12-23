package com.parekoy.bot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Captures a short-lived subprocess without making the caller wait on a pipe read. */
public final class ProcessCapture {
    private ProcessCapture() { }

    public static Platform.Result read(Process child, long timeoutMs, int maxOut, int maxErr)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        FutureTask<String> out = drain(child.getInputStream(), maxOut, false);
        FutureTask<String> err = drain(child.getErrorStream(), maxErr, true);
        boolean finished = false;
        try {
            start(out, "process-stdout");
            start(err, "process-stderr");
            String stdout = out.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            String stderr = err.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            while (true) {
                try {
                    int code = child.exitValue();
                    finished = true;
                    return new Platform.Result(code, stdout, stderr);
                } catch (IllegalThreadStateException running) {
                    if (System.nanoTime() >= deadline) throw new TimeoutException();
                    Thread.sleep(10);
                }
            }
        } catch (TimeoutException e) {
            throw new IOException("Process timed out after " + timeoutMs / 1000 + " s", e);
        } catch (ExecutionException e) {
            throw new IOException("Could not read process output: " + e.getCause().getMessage(), e.getCause());
        } finally {
            if (!finished) {
                out.cancel(true);
                err.cancel(true);
                stop(child);
            }
        }
    }

    static void stop(Process child) { start(() -> Player.killHard(child), "process-stop"); }

    private static FutureTask<String> drain(InputStream stream, int maxBytes, boolean discardExtra) {
        return new FutureTask<>(() -> {
            try (InputStream in = stream) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1;) {
                    int room = maxBytes - out.size();
                    if (!discardExtra && n > room) throw new IOException("Output exceeded its size limit");
                    out.write(buffer, 0, Math.min(n, room));
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        });
    }

    private static void start(Runnable work, String name) {
        Thread t = new Thread(work, name);
        t.setDaemon(true);
        t.start();
    }
}
