package com.technocollider.collidertalk;

import java.util.Random;

/**
 * Small real-time voice effects for the microphone stream (mono, 16-bit PCM).
 * The effect keys and labels match the TeamTalk X / ColliderTalk voice effect list.
 */
public class VoiceFx {

    public static final String NORMAL = "normal";

    public interface Unit {
        float process(float x);
    }

    public static boolean isNormal(String key) {
        return key == null || key.isEmpty() || NORMAL.equals(key);
    }

    public static String labelOf(String key) {
        for (int i = 0; i < SettingsStore.VOICE_EFFECT_KEYS.length; i++) {
            if (SettingsStore.VOICE_EFFECT_KEYS[i].equals(key)) {
                return SettingsStore.VOICE_EFFECT_LABELS[i];
            }
        }
        return "Normal";
    }

    public static Unit create(String key, int sampleRate, SettingsStore settings) {
        if (key == null) {
            key = NORMAL;
        }
        float echo = settings == null ? 1f
                : Math.max(0.1f, Math.min(1f, settings.voiceEchoLevel / 100f));
        float reverb = settings == null ? 1f
                : Math.max(0f, Math.min(1f, settings.voiceReverbLevel / 100f));
        Unit dry = x -> x;

        switch (key) {
            case "echo_reverb":
                return echo(echo(dry, sampleRate, 160f, 0.35f, 0.5f * echo),
                        sampleRate, 240f, 0.22f, 0.35f * reverb);
            case "deep_voice":
                return lowPass(pitch(dry, sampleRate, -4f), sampleRate, 3200f);
            case "chipmunk":
                return highPass(pitch(dry, sampleRate, 6f), sampleRate, 200f);
            case "robot":
                return bandPass(ringMod(softClip(dry, 1.4f), sampleRate, 85f, 0.95f),
                        sampleRate, 200f, 3600f, 1.1f);
            case "walkie_talkie":
                return softClip(bitCrush(bandPass(dry, sampleRate, 350f, 2800f, 1.3f), 3, 24),
                        2.2f);
            case "megaphone":
                return softClip(bandPass(dry, sampleRate, 500f, 4200f, 1.5f), 3.5f);
            case "monster":
                return lowPass(pitch(echo(dry, sampleRate, 110f, 0.25f, 0.3f * echo),
                        sampleRate, -7f), sampleRate, 2200f);
            case "alien":
                return tremolo(ringMod(pitch(dry, sampleRate, 7f), sampleRate, 38f, 0.5f),
                        sampleRate, 9f, 0.3f);
            case "underwater":
                return lowPass(tremolo(modDelay(dry, sampleRate, 3f, 2.5f, 0.8f, 0.6f),
                        sampleRate, 1.5f, 0.25f), sampleRate, 650f);
            case "chorus":
                return modDelay(dry, sampleRate, 18f, 6f, 0.6f, 0.55f);
            case "telephone":
                return softClip(bandPass(dry, sampleRate, 320f, 3300f, 1.5f), 1.8f);
            case "ghost":
                return lowPass(echo(highPass(modDelay(dry, sampleRate, 20f, 8f, 0.3f, 0.5f),
                        sampleRate, 250f), sampleRate, 280f, 0.45f, 0.7f * echo),
                        sampleRate, 2800f);
            case "whisper":
                return noise(tremolo(highPass(softClip(gain(dry, 0.8f), 2.5f),
                        sampleRate, 2200f), sampleRate, 6f, 0.25f), 0.02f);
            case "harmony": {
                PitchShift p = new PitchShift(semi(4f), sampleRate);
                return x -> 0.6f * p.process(x) + 0.4f * x;
            }
            case "vibrato":
                return modDelay(dry, sampleRate, 5f, 3f, 5.5f, 1f);
            case "flanger":
                return modDelay(dry, sampleRate, 2.5f, 2.0f, 0.35f, 0.5f);
            case "old_tape":
                return lowPass(noise(modDelay(softClip(dry, 1.3f),
                        sampleRate, 4f, 1.5f, 0.6f, 0.5f), 0.012f), sampleRate, 3200f);
            case "eight_bit":
                return softClip(bandPass(bitCrush(dry, 8, 8), sampleRate, 300f, 4500f, 1.3f),
                        1.5f);
            case "titan":
                return lowPass(echo(pitch(dry, sampleRate, -9f),
                        sampleRate, 140f, 0.3f, 0.4f * echo), sampleRate, 1800f);
            case "cyber_droid":
                return echo(ringMod(pitch(dry, sampleRate, 3f), sampleRate, 110f, 0.75f),
                        sampleRate, 120f, 0.2f, 0.25f * echo);
            case "crystal_fairy":
                return highPass(echo(modDelay(pitch(dry, sampleRate, 8f),
                        sampleRate, 6f, 3f, 4.5f, 0.9f), sampleRate, 260f, 0.35f, 0.5f * echo),
                        sampleRate, 300f);
            case "dark_choir":
                return lowPass(echo(pitch(dry, sampleRate, -5f),
                        sampleRate, 220f, 0.4f, 0.55f * echo), sampleRate, 2400f);
            case "space_comms":
                return echo(bandPass(ringMod(dry, sampleRate, 32f, 0.6f),
                        sampleRate, 250f, 2800f, 1.2f), sampleRate, 300f, 0.45f, 0.55f * echo);
            case "glitch": {
                Glitch g = new Glitch();
                Echo e = new Echo(sampleRate, 70f, 0.25f, 0.2f * echo);
                return x -> e.process(g.process(x));
            }
            default:
                return dry;
        }
    }

    // ---- Building blocks ----

    private static float semi(float semitones) {
        return (float) Math.pow(2.0, semitones / 12.0);
    }

    private static Unit gain(Unit in, float g) {
        return x -> in.process(x) * g;
    }

    private static Unit lowPass(Unit in, int sr, float freq) {
        Biquad b = new Biquad(Biquad.LOWPASS, sr, freq, 0.707f);
        return x -> b.process(in.process(x));
    }

    private static Unit highPass(Unit in, int sr, float freq) {
        Biquad b = new Biquad(Biquad.HIGH, sr, freq, 0.707f);
        return x -> b.process(in.process(x));
    }

    private static Unit bandPass(Unit in, int sr, float f1, float f2, float g) {
        Biquad hp = new Biquad(Biquad.HIGH, sr, f1, 0.707f);
        Biquad lp = new Biquad(Biquad.LOWPASS, sr, f2, 0.707f);
        return x -> g * lp.process(hp.process(in.process(x)));
    }

    private static Unit echo(Unit in, int sr, float ms, float feedback, float wet) {
        Echo e = new Echo(sr, ms, feedback, wet);
        return x -> e.process(in.process(x));
    }

    private static Unit pitch(Unit in, int sr, float semitones) {
        PitchShift p = new PitchShift(semi(semitones), sr);
        return x -> p.process(in.process(x));
    }

    private static Unit ringMod(Unit in, int sr, float freq, float depth) {
        RingMod r = new RingMod(sr, freq, depth);
        return x -> r.process(in.process(x));
    }

    private static Unit softClip(Unit in, float drive) {
        SoftClip s = new SoftClip(drive);
        return x -> s.process(in.process(x));
    }

    private static Unit bitCrush(Unit in, int hold, int levels) {
        BitCrush b = new BitCrush(hold, levels);
        return x -> b.process(in.process(x));
    }

    private static Unit modDelay(Unit in, int sr, float baseMs, float depthMs,
                                 float rateHz, float wet) {
        ModDelay m = new ModDelay(sr, baseMs, depthMs, rateHz, wet);
        return x -> m.process(in.process(x));
    }

    private static Unit tremolo(Unit in, int sr, float rateHz, float depth) {
        Tremolo t = new Tremolo(sr, rateHz, depth);
        return x -> t.process(in.process(x));
    }

    private static Unit noise(Unit in, float level) {
        Noise n = new Noise(level);
        return x -> n.process(in.process(x));
    }

    private static float clamp(float x) {
        return x < -1f ? -1f : (x > 1f ? 1f : x);
    }

    private static final class Biquad {
        static final int LOWPASS = 0;
        static final int HIGH = 1;
        private final float b0, b1, b2, a1, a2;
        private float x1, x2, y1, y2;

        Biquad(int type, int sr, float freq, float q) {
            double w0 = 2.0 * Math.PI
                    * Math.max(20.0, Math.min(freq, sr * 0.45)) / sr;
            double alpha = Math.sin(w0) / (2.0 * q);
            double cs = Math.cos(w0);
            double n0, n1, n2;
            if (type == LOWPASS) {
                n0 = (1 - cs) / 2;
                n1 = 1 - cs;
                n2 = (1 - cs) / 2;
            } else {
                n0 = (1 + cs) / 2;
                n1 = -(1 + cs);
                n2 = (1 + cs) / 2;
            }
            double d0 = 1 + alpha;
            double d1 = -2 * cs;
            double d2 = 1 - alpha;
            b0 = (float) (n0 / d0);
            b1 = (float) (n1 / d0);
            b2 = (float) (n2 / d0);
            a1 = (float) (d1 / d0);
            a2 = (float) (d2 / d0);
        }

        float process(float x) {
            float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            return y;
        }
    }

    /** Delay-line pitch shifter (speed = 2^(semitones/12)). */
    private static final class PitchShift {
        private final float[] buf;
        private final int size;
        private final float step;
        private int write = 0;
        private float phase = 0.5f;

        PitchShift(float speed, int sr) {
            size = Math.max(256, sr / 12);
            buf = new float[size];
            step = (1f - speed) / size;
        }

        float process(float x) {
            write++;
            if (write >= size) {
                write = 0;
            }
            buf[write] = x;
            phase += step;
            if (phase >= 1f) {
                phase -= 1f;
            } else if (phase < 0f) {
                phase += 1f;
            }
            float d1 = phase * size;
            float p2 = phase + 0.5f;
            if (p2 >= 1f) {
                p2 -= 1f;
            }
            float d2 = p2 * size;
            float g1 = 0.5f - 0.5f * (float) Math.cos(2.0 * Math.PI * phase);
            float s1 = read(write - d1);
            float s2 = read(write - d2);
            return s1 * g1 + s2 * (1f - g1);
        }

        private float read(float pos) {
            while (pos < 0f) {
                pos += size;
            }
            int i0 = (int) pos;
            if (i0 >= size) {
                i0 -= size;
            }
            int i1 = i0 + 1;
            if (i1 >= size) {
                i1 = 0;
            }
            float frac = pos - (int) pos;
            return buf[i0] + (buf[i1] - buf[i0]) * frac;
        }
    }

    private static final class Echo {
        private final float[] buf;
        private final int size;
        private final float feedback, wet;
        private int pos = 0;

        Echo(int sr, float ms, float feedback, float wet) {
            size = Math.max(1, (int) (sr * ms / 1000f));
            buf = new float[size];
            this.feedback = feedback;
            this.wet = Math.max(0f, Math.min(0.9f, wet));
        }

        float process(float x) {
            float d = buf[pos];
            float y = clamp(x + d * wet);
            buf[pos] = clamp(x + d * feedback);
            if (++pos >= size) {
                pos = 0;
            }
            return y;
        }
    }

    private static final class RingMod {
        private final float inc, depth;
        private float phase = 0f;

        RingMod(int sr, float freq, float depth) {
            inc = (float) (2.0 * Math.PI * freq / sr);
            this.depth = depth;
        }

        float process(float x) {
            float m = (float) Math.sin(phase);
            phase += inc;
            if (phase > 2f * (float) Math.PI) {
                phase -= 2f * (float) Math.PI;
            }
            return x * ((1f - depth) + depth * m);
        }
    }

    private static final class SoftClip {
        private final float drive;

        SoftClip(float drive) {
            this.drive = drive;
        }

        float process(float x) {
            float v = x * drive;
            return v / (1f + Math.abs(v));
        }
    }

    private static final class BitCrush {
        private final int hold, levels;
        private int count = 0;
        private float held = 0f;

        BitCrush(int hold, int levels) {
            this.hold = Math.max(1, hold);
            this.levels = Math.max(2, levels);
        }

        float process(float x) {
            if (count <= 0) {
                held = Math.round(x * (levels - 1)) / (float) (levels - 1);
                count = hold;
            }
            count--;
            return held;
        }
    }

    private static final class ModDelay {
        private final float[] buf;
        private final int size;
        private final float baseSamples, depthSamples, inc, wet;
        private int write = 0;
        private float phase = 0f;

        ModDelay(int sr, float baseMs, float depthMs, float rateHz, float wet) {
            baseSamples = sr * baseMs / 1000f;
            depthSamples = sr * depthMs / 1000f;
            size = (int) (baseSamples + depthSamples + 4f);
            buf = new float[size];
            inc = (float) (2.0 * Math.PI * rateHz / sr);
            this.wet = wet;
        }

        float process(float x) {
            buf[write] = x;
            float delay = baseSamples + depthSamples * (float) Math.sin(phase);
            phase += inc;
            if (phase > 2f * (float) Math.PI) {
                phase -= 2f * (float) Math.PI;
            }
            float pos = write - delay;
            while (pos < 0f) {
                pos += size;
            }
            int i0 = (int) pos;
            if (i0 >= size) {
                i0 -= size;
            }
            int i1 = i0 + 1;
            if (i1 >= size) {
                i1 = 0;
            }
            float frac = pos - (int) pos;
            float d = buf[i0] + (buf[i1] - buf[i0]) * frac;
            write++;
            if (write >= size) {
                write = 0;
            }
            return x * (1f - wet) + d * wet;
        }
    }

    private static final class Tremolo {
        private final float inc, depth;
        private float phase = 0f;

        Tremolo(int sr, float rateHz, float depth) {
            inc = (float) (2.0 * Math.PI * rateHz / sr);
            this.depth = depth;
        }

        float process(float x) {
            float g = 1f - depth * (0.5f + 0.5f * (float) Math.sin(phase));
            phase += inc;
            if (phase > 2f * (float) Math.PI) {
                phase -= 2f * (float) Math.PI;
            }
            return x * g;
        }
    }

    private static final class Noise {
        private final Random rnd = new Random(1234);
        private final float level;

        Noise(float level) {
            this.level = level;
        }

        float process(float x) {
            return clamp(x + (rnd.nextFloat() * 2f - 1f) * level);
        }
    }

    private static final class Glitch {
        private final Random rnd = new Random(7);
        private int counter = 0;
        private float held = 0f;
        private float sign = 1f;

        float process(float x) {
            if (counter <= 0) {
                counter = 60 + rnd.nextInt(600);
                held = Math.round(x * 6f) / 6f;
                if (rnd.nextInt(4) == 0) {
                    sign = rnd.nextBoolean() ? 1f : -1f;
                }
            }
            counter--;
            return held * sign;
        }
    }
}
