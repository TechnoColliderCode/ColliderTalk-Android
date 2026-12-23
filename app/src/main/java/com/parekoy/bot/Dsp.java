package com.parekoy.bot;

/**
 * 1.6: the audio building blocks. Everything here works in floats (1.0 = full scale) so nothing clips
 * between stages; the only conversion to 16-bit is the last step before TeamTalk ({@link Output}).
 */
final class Dsp {
    private Dsp() { }

    // ------------------------------------------------------------------ float blocks

    /** Internal blocks are interleaved 32-bit float, little endian (what ffmpeg's f32le gives). */
    static float getF(byte[] b, int i) {
        return Float.intBitsToFloat((b[i] & 0xff) | ((b[i + 1] & 0xff) << 8) | ((b[i + 2] & 0xff) << 16) | (b[i + 3] << 24));
    }

    static void putF(byte[] b, int i, float v) {
        int x = Float.floatToRawIntBits(v);
        b[i] = (byte) x; b[i + 1] = (byte) (x >> 8); b[i + 2] = (byte) (x >> 16); b[i + 3] = (byte) (x >> 24);
    }

    /** Splits an interleaved stereo float block into l and r. */
    static void split(byte[] b, int frames, float[] l, float[] r) {
        for (int f = 0, i = 0; f < frames; f++, i += 8) { l[f] = getF(b, i); r[f] = getF(b, i + 4); }
    }

    /** 1.8.1: splits an interleaved stereo 16-bit block (what goes to TeamTalk) into float l and r.
     *  frames is capped to what the block and the arrays really hold. Returns the frames read. */
    static int splitS16(byte[] b, int frames, float[] l, float[] r) {
        int n = Math.min(Math.min(frames, b.length / 4), Math.min(l.length, r.length));
        for (int f = 0, i = 0; f < n; f++, i += 4) {
            l[f] = (short) ((b[i] & 0xff) | (b[i + 1] << 8)) / 32768f;
            r[f] = (short) ((b[i + 2] & 0xff) | (b[i + 3] << 8)) / 32768f;
        }
        return n;
    }

    static void join(float[] l, float[] r, int frames, byte[] b) {
        for (int f = 0, i = 0; f < frames; f++, i += 8) { putF(b, i, l[f]); putF(b, i + 4, r[f]); }
    }

    static double dbToLin(double db) { return Math.pow(10, db / 20.0); }

    // ------------------------------------------------------------------ biquad

    /** RBJ cookbook biquad, transposed direct form II in double (low noise, no denormal trouble). */
    static final class Biquad {
        double b0 = 1, b1, b2, a1, a2;
        private double l1, l2, r1, r2;

        static final int PEAK = 0, LOWSHELF = 1, HIGHSHELF = 2, LOWPASS = 3, HIGHPASS = 4;

        Biquad set(int type, double f, double q, double gainDb, int rate) {
            double A = Math.pow(10, gainDb / 40.0);
            double w0 = 2 * Math.PI * Math.min(f, rate * 0.49) / rate;
            double cs = Math.cos(w0), sn = Math.sin(w0), alpha = sn / (2 * q);
            double B0, B1, B2, A0, A1, A2;
            switch (type) {
                case LOWSHELF: {
                    double s = 2 * Math.sqrt(A) * alpha;
                    B0 = A * ((A + 1) - (A - 1) * cs + s); B1 = 2 * A * ((A - 1) - (A + 1) * cs); B2 = A * ((A + 1) - (A - 1) * cs - s);
                    A0 = (A + 1) + (A - 1) * cs + s; A1 = -2 * ((A - 1) + (A + 1) * cs); A2 = (A + 1) + (A - 1) * cs - s;
                    break;
                }
                case HIGHSHELF: {
                    double s = 2 * Math.sqrt(A) * alpha;
                    B0 = A * ((A + 1) + (A - 1) * cs + s); B1 = -2 * A * ((A - 1) + (A + 1) * cs); B2 = A * ((A + 1) + (A - 1) * cs - s);
                    A0 = (A + 1) - (A - 1) * cs + s; A1 = 2 * ((A - 1) - (A + 1) * cs); A2 = (A + 1) - (A - 1) * cs - s;
                    break;
                }
                case LOWPASS:
                    B0 = (1 - cs) / 2; B1 = 1 - cs; B2 = (1 - cs) / 2; A0 = 1 + alpha; A1 = -2 * cs; A2 = 1 - alpha;
                    break;
                case HIGHPASS:
                    B0 = (1 + cs) / 2; B1 = -(1 + cs); B2 = (1 + cs) / 2; A0 = 1 + alpha; A1 = -2 * cs; A2 = 1 - alpha;
                    break;
                default:
                    B0 = 1 + alpha * A; B1 = -2 * cs; B2 = 1 - alpha * A; A0 = 1 + alpha / A; A1 = -2 * cs; A2 = 1 - alpha / A;
            }
            b0 = B0 / A0; b1 = B1 / A0; b2 = B2 / A0; a1 = A1 / A0; a2 = A2 / A0;
            return this;
        }

        /** |H(f)|^2, for the loudness match. */
        double power(double f, int rate) {
            double w = 2 * Math.PI * f / rate;
            double c1 = Math.cos(w), s1 = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
            double nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2);
            double dr = 1 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
            return (nr * nr + ni * ni) / (dr * dr + di * di);
        }

        float l(float x) {
            double y = b0 * x + l1;
            l1 = b1 * x - a1 * y + l2;
            l2 = b2 * x - a2 * y;
            return (float) y;
        }

        float r(float x) {
            double y = b0 * x + r1;
            r1 = b1 * x - a1 * y + r2;
            r2 = b2 * x - a2 * y;
            return (float) y;
        }

        void process(float[] L, float[] R, int n) {
            double s1 = l1, s2 = l2;
            for (int i = 0; i < n; i++) { double x = L[i], y = b0 * x + s1; s1 = b1 * x - a1 * y + s2; s2 = b2 * x - a2 * y; L[i] = (float) y; }
            l1 = flush(s1); l2 = flush(s2);
            s1 = r1; s2 = r2;
            for (int i = 0; i < n; i++) { double x = R[i], y = b0 * x + s1; s1 = b1 * x - a1 * y + s2; s2 = b2 * x - a2 * y; R[i] = (float) y; }
            r1 = flush(s1); r2 = flush(s2);
        }

        private static double flush(double v) { return Math.abs(v) < 1e-25 ? 0 : v; }
    }

    // ------------------------------------------------------------------ true-peak lookahead limiter

    /**
     * Transparent true-peak limiter: peaks are found at 4x oversampling (so the peaks between samples
     * count too), the gain starts going down LOOKAHEAD frames before a peak with a smooth ramp, and comes
     * back up with a release that's faster after short peaks and slower when the music stays loud (no
     * pumping). Ceiling -1 dBTP. The output is LOOKAHEAD frames late.
     */
    static final class Limiter {
        static final int LOOKAHEAD = 144;            // 3 ms at 48 kHz
        static final float CEILING = 0.891f;         // -1 dBTP
        static double REL_FAST = Double.parseDouble(System.getProperty("parekoy.relFast", "0.090"));
        static double REL_SLOW = Double.parseDouble(System.getProperty("parekoy.relSlow", "0.800"));
        private static final int TAPS = 12;          // per phase of the 4x interpolator
        private static final float[][] PH = new float[3][TAPS];
        static {
            // windowed sinc for phases 1/4, 2/4, 3/4 (phase 0 is the sample itself)
            for (int p = 1; p <= 3; p++) {
                double sum = 0;
                for (int k = 0; k < TAPS; k++) {
                    double t = (k - TAPS / 2 + 1) - p / 4.0;   // taps at -5..6 minus the fraction
                    double x = Math.PI * t;
                    double sinc = Math.abs(t) < 1e-9 ? 1 : Math.sin(x) / x;
                    double win = 0.42 + 0.5 * Math.cos(Math.PI * t / (TAPS / 2.0 + 0.5)) + 0.08 * Math.cos(2 * Math.PI * t / (TAPS / 2.0 + 0.5));
                    PH[p - 1][k] = (float) (sinc * Math.max(0, win));
                    sum += PH[p - 1][k];
                }
                for (int k = 0; k < TAPS; k++) PH[p - 1][k] /= (float) sum;
            }
        }

        private static final int BOX = LOOKAHEAD - 8;   // the smoothing ramp: ends on the peak
        private final float[] hl = new float[2 * TAPS], hr = new float[2 * TAPS];   // interpolator history, doubled
        private int hp;
        private final float[] dl = new float[LOOKAHEAD + 1], dr = new float[LOOKAHEAD + 1];   // the delay
        // the lowest required gain over the last LOOKAHEAD+1 frames: a monotonic queue
        private final float[] qv = new float[LOOKAHEAD + 2];
        private final long[] qt = new long[LOOKAHEAD + 2];
        private int qh, qn;
        private final double[] box = new double[BOX];
        private double boxSum = BOX;
        private int dp, bp;
        private float fast = 1, slow = 1;
        private final float relFast, relSlow, attSlow;
        long reducedFrames, frames;
        float maxReductionDb;
        /** 1.6.1 light path, for a phone that can't keep up: sample peaks only (no 4x search), with
         *  the ceiling lowered 1 dB to cover the peaks between samples. */
        volatile boolean light;
        private static final float LIGHT_CEILING = 0.794f;   // -2 dBFS sample peak
        /** How much the gain moves (dB per second, measured every 10 ms): low = no pumping. */
        double moveDb;
        private float lastDb;
        private int moveTick;

        Limiter(int rate) {
            relFast = (float) (1 - Math.exp(-1.0 / (REL_FAST * rate)));
            relSlow = (float) (1 - Math.exp(-1.0 / (REL_SLOW * rate)));
            attSlow = (float) (1 - Math.exp(-1.0 / (0.080 * rate)));
            reset(0, 0);
        }

        /** Starts over (a new TeamTalk stream): the delay is filled with this frame, so no click. */
        void reset(float l0, float r0) {
            java.util.Arrays.fill(hl, l0); java.util.Arrays.fill(hr, r0);
            java.util.Arrays.fill(dl, l0); java.util.Arrays.fill(dr, r0);
            java.util.Arrays.fill(box, 1.0);
            boxSum = BOX; dp = 0; bp = 0; hp = 0; fast = 1; slow = 1; qh = 0; qn = 0;
        }

        private static float truePeak(float[] h, int o) {
            float m = Math.abs(h[o + TAPS / 2 - 1]), m2 = Math.abs(h[o + TAPS / 2]);
            if (m2 > m) m = m2;
            for (int p = 0; p < 3; p++) {
                float[] c = PH[p];
                float s = 0;
                for (int k = 0; k < TAPS; k++) s += c[k] * h[o + k];
                if (s < 0) s = -s;
                if (s > m) m = s;
            }
            return m;
        }

        /** In place over n frames; the output is LOOKAHEAD frames behind the input. */
        void process(float[] L, float[] R, int n) {
            final int cap = qv.length;
            for (int i = 0; i < n; i++) {
                float xl = L[i], xr = R[i];
                hl[hp] = xl; hl[hp + TAPS] = xl; hr[hp] = xr; hr[hp + TAPS] = xr;
                hp = (hp + 1) % TAPS;
                float pk, g;
                if (light) {
                    pk = Math.max(Math.abs(xl), Math.abs(xr));
                    g = pk > LIGHT_CEILING ? LIGHT_CEILING / pk : 1f;
                } else {
                    pk = Math.max(truePeak(hl, hp), truePeak(hr, hp));
                    g = pk > CEILING ? CEILING / pk : 1f;
                }
                long t = frames;
                // push g, drop the larger ones behind it, drop what's left the window
                while (qn > 0 && qv[(qh + qn - 1) % cap] >= g) qn--;
                qv[(qh + qn) % cap] = g; qt[(qh + qn) % cap] = t; qn++;
                while (qt[qh] < t - LOOKAHEAD) { qh = (qh + 1) % cap; qn--; }
                float h = qv[qh];
                // release: fast after a short peak, slow while it stays loud (no pumping)
                if (h < slow) slow += (h - slow) * attSlow; else slow += (h - slow) * relSlow;
                if (h < fast) fast = h; else fast += (Math.min(h, Math.max(slow, fast)) - fast) * relFast;
                boxSum += fast - box[bp];
                box[bp] = fast;
                if (++bp == BOX) bp = 0;
                float gain = (float) Math.min(1.0, boxSum / BOX);
                int out = dp + 1 == LOOKAHEAD + 1 ? 0 : dp + 1;   // the oldest
                float ol = dl[out], or = dr[out];
                dl[dp] = xl; dr[dp] = xr;
                dp = out;
                L[i] = ol * gain; R[i] = or * gain;
                frames++;
                if (gain < 0.999f) {
                    reducedFrames++;
                    float db = (float) (-20 * Math.log10(gain));
                    if (db > maxReductionDb) maxReductionDb = db;
                }
                if (++moveTick == 480) {
                    moveTick = 0;
                    float db = (float) (-20 * Math.log10(gain));
                    moveDb += Math.abs(db - lastDb);
                    lastDb = db;
                }
            }
        }
    }

    // ------------------------------------------------------------------ the last step

    /** Float to 16-bit with TPDF dither (and a hard stop at full scale that the limiter never reaches). */
    static final class Output {
        private int seed = 0x2545F491;
        long clipped;

        private float rnd() {   // xorshift, uniform 0..1
            seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
            return (seed >>> 8) * (1f / 16777216f);
        }

        void toS16(float[] L, float[] R, int n, byte[] out) {
            for (int f = 0, i = 0; f < n; f++, i += 4) {
                int a = q(L[f] * 32767f + rnd() - rnd()), b = q(R[f] * 32767f + rnd() - rnd());
                out[i] = (byte) a; out[i + 1] = (byte) (a >> 8);
                out[i + 2] = (byte) b; out[i + 3] = (byte) (b >> 8);
            }
        }

        private int q(float v) {
            int x = Math.round(v);
            if (x > 32767) { clipped++; return 32767; }
            if (x < -32768) { clipped++; return -32768; }
            return x;
        }
    }
}
