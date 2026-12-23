package com.parekoy.android;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Reads a short local clip without letting a stalled decoder block the caller. */
final class DjDecode {
    private DjDecode() { }

    static short[] read(Process p, long timeoutMs, int maxBytes) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        FutureTask<byte[]> pcm = new FutureTask<>(() -> {
            try (InputStream in = p.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (n > maxBytes - out.size()) return null;
                    out.write(buffer, 0, n);
                }
                return out.toByteArray();
            }
        });
        FutureTask<Boolean> ended = new FutureTask<>(() -> {
            boolean end = false;
            try (BufferedReader err = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = err.readLine()) != null;) end |= line.equals("progress=end");
            }
            return end;
        });
        try {
            start(pcm, "dj-ffmpeg-out");
            start(ended, "dj-ffmpeg-err");
            byte[] bytes = pcm.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (bytes == null || bytes.length == 0 || bytes.length % 4 != 0) return null;
            boolean finished = ended.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            int code;
            while (true) {
                try { code = p.exitValue(); break; }
                catch (IllegalThreadStateException running) {
                    if (System.nanoTime() >= deadline) return null;
                    Thread.sleep(10);
                }
            }
            // The bundled decoder can crash during shutdown after producing all audio.
            if (code != 0 && !(finished && (code == 11 || code == 139))) return null;
            short[] samples = new short[bytes.length / 2];
            for (int i = 0; i < samples.length; i++) samples[i] = (short) ((bytes[2 * i] & 255) | (bytes[2 * i + 1] << 8));
            return samples;
        } catch (java.util.concurrent.TimeoutException e) {
            return null;
        } finally {
            pcm.cancel(true);
            ended.cancel(true);
            try { p.exitValue(); }
            catch (IllegalThreadStateException running) {
                try { Process.class.getMethod("destroyForcibly").invoke(p); }
                catch (ReflectiveOperationException e) { p.destroy(); }
            }
        }
    }

    private static void start(Runnable r, String name) {
        Thread thread = new Thread(r, name);
        thread.setDaemon(true);
        thread.start();
    }
}
