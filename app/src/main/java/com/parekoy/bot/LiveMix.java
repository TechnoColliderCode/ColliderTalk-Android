package com.parekoy.bot;

/**
 * 0.21: live sound that goes out over the music (or on its own when nothing plays): the phone's
 * microphone (Python's Mic Talk-Through) and the other server's channel (Python's Merge Server).
 * 48 kHz stereo 16-bit, a short ring buffer; the oldest sound is dropped if nobody takes it.
 */
public final class LiveMix {
    static final int CH = Player.CHANNELS;
    private static final int CAP = Player.SAMPLE_RATE * CH; // 1 second
    private static final int KEEP = Player.SAMPLE_RATE * CH * 3 / 10; // more than 300 ms behind: catch up
    private final short[] ring = new short[CAP];
    private int rd, count;
    private volatile float gain = 1f;
    private volatile boolean on;
    private volatile long lastWrite;
    public final String name;

    public LiveMix(String name) { this.name = name; }

    public void setGain(float g) { gain = Math.max(0f, g); }
    public float gain() { return gain; }

    public void setOn(boolean v) {
        on = v;
        if (!v) synchronized (this) { rd = 0; count = 0; }
    }

    public boolean isOn() { return on; }

    /** True while sound is coming in (so it is sent even with no song playing). */
    public boolean active() { return on && System.currentTimeMillis() - lastWrite < 500; }

    public synchronized int available() { return count; }

    /** Adds interleaved stereo samples (mono is spread to both sides). */
    public void write(short[] pcm, int n, int channels) {
        if (!on || pcm == null || n <= 0) return;
        synchronized (this) {
            if (channels == 1) {
                for (int i = 0; i < n; i++) { put(pcm[i]); put(pcm[i]); }
            } else {
                for (int i = 0; i < n; i++) put(pcm[i]);
            }
            if (count > KEEP) { int drop = count - KEEP / 2; drop -= drop % CH; rd = (rd + drop) % CAP; count -= drop; }
        }
        lastWrite = System.currentTimeMillis();
    }

    /** Little-endian 16-bit bytes, as TeamTalk's audio blocks come. */
    public void writeBytes(byte[] b, int channels, int sampleRate) {
        if (!on || b == null || b.length < 2) return;
        int n = b.length / 2;
        short[] s = new short[n];
        for (int i = 0; i < n; i++) s[i] = (short) ((b[2 * i] & 0xff) | (b[2 * i + 1] << 8));
        if (sampleRate != Player.SAMPLE_RATE && sampleRate > 0) s = resample(s, channels, sampleRate);
        write(s, s.length, channels);
    }

    private static short[] resample(short[] in, int ch, int rate) {
        int frames = in.length / ch;
        int outFrames = (int) ((long) frames * Player.SAMPLE_RATE / rate);
        short[] out = new short[outFrames * ch];
        for (int f = 0; f < outFrames; f++) {
            int src = (int) ((long) f * rate / Player.SAMPLE_RATE);
            if (src >= frames) src = frames - 1;
            for (int c = 0; c < ch; c++) out[f * ch + c] = in[src * ch + c];
        }
        return out;
    }

    private void put(short v) {
        int wr = (rd + count) % CAP;
        ring[wr] = v;
        if (count < CAP) count++;
        else rd = (rd + 1) % CAP;
    }

    /** Adds the next samples onto a block (16-bit little endian stereo); returns how many it used. */
    public int mixInto(byte[] out, int frames) {
        if (!on) return 0;
        float g = gain;
        synchronized (this) {
            int n = Math.min(frames * CH, count);
            for (int i = 0; i < n; i++) {
                int lo = out[2 * i] & 0xff, hi = out[2 * i + 1];
                float m = (short) ((hi << 8) | lo) + ring[rd] * g;
                rd = (rd + 1) % CAP;
                int v = Math.round(Math.max(-32768f, Math.min(32767f, m)));
                out[2 * i] = (byte) v;
                out[2 * i + 1] = (byte) (v >> 8);
            }
            count -= n;
            return n;
        }
    }

    /** Python's listen volume: SDK volume 32000 * (ui/100)^3, where 1000 is normal (ui 1..100). */
    public static float listenGain(int ui) {
        int v = Math.max(1, Math.min(100, ui));
        double x = v / 100.0;
        return (float) (32.0 * x * x * x);
    }

    /** Python's _mic_gain_from_ui: 0..500%, 100 = normal; (ui/100)^3 below, 5^((ui-100)/400) above. */
    public static float micGain(int ui) {
        int v = Math.max(0, Math.min(500, ui));
        if (v <= 100) { double x = v / 100.0; return (float) (x * x * x); }
        return (float) Math.pow(5.0, (v - 100) / 400.0);
    }
}
