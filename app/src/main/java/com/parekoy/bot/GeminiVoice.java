package com.parekoy.bot;

import java.util.ArrayDeque;

/**
 * 1.8: Gemini's voice in the bot's output, and the music going down for it.
 *
 * Gemini's 24 kHz voice is turned into 48 kHz (GeminiLive.Up2) and added to the music after the
 * volume and before the peak limiter, so it goes through the same clean path as the songs (one
 * pass per piece, the limiter, dither) and is heard on the music's own TeamTalk stream; a
 * crossfade carries on underneath it. While a chat is on, the music sits 8 dB lower, and 18 dB
 * lower while Gemini talks; it comes back up gently (about half a second) when Gemini stops
 * and over about 1.5 s after gm stop.
 */
final class GeminiVoice {
    private static final float DUCK_CHAT = (float) Math.pow(10, -8 / 20.0);
    private static final float DUCK_SPEAK = (float) Math.pow(10, -18 / 20.0);
    private static final float VOICE_GAIN = (float) Math.pow(10, -1 / 20.0);
    private static final int RATE = 48000;
    private static final int HOLD = RATE * 6 / 10;          // keep the music down 0.6 s after a sentence
    private static final float ATTACK = (float) (1 - Math.exp(-1.0 / (0.12 * RATE)));
    private static final float RELEASE = (float) (1 - Math.exp(-1.0 / (0.45 * RATE)));
    private static final float RELEASE_END = (float) (1 - Math.exp(-1.0 / (0.50 * RATE)));
    private static final int CUT = RATE / 100;               // a 10 ms fade when Gemini is cut off

    private final ArrayDeque<float[]> q = new ArrayDeque<>();
    private float[] cur;
    private int curPos;
    private long queued;     // frames waiting
    private int cutLeft = -1;
    private final GeminiLive.Up2 up = new GeminiLive.Up2();
    private volatile boolean on;
    private volatile boolean muted;
    private float duck = 1f;
    private int hold;
    long playedFrames;
    float peak;

    void setOn(boolean v) { on = v; if (!v) cutOff(); }
    void setMuted(boolean v) { muted=v; if(v) cutOff(); }
    boolean isOn() { return on && !muted; }

    /** Gemini's voice (24 kHz mono) to play next. */
    void add(short[] pcm24) {
        if (pcm24 == null || pcm24.length == 0) return; // 1.8.1: an empty chunk would sit in the queue as a 0-length piece
        synchronized (this) {
            if (!on || muted) return;
        }
        float[] f = up.process(pcm24);
        synchronized (this) {
            if (!on || muted) return;
            q.add(f);
            queued += f.length;
        }
    }

    /** Gemini was interrupted (or the chat ended): what it hasn't said yet goes, with a short fade. */
    synchronized void cutOff() {
        if (cur == null && q.isEmpty()) return;
        cutLeft = CUT;
    }

    /** Voice waiting to be played, or the music still ducked: the output must keep running. */
    synchronized boolean active() { return queued > 0 || hold > 0 || (duck < 0.999f && on && !muted); }

    synchronized boolean speaking() { return !muted && (queued > 0 || hold > 0); }
    synchronized boolean muted() { return muted; }

    synchronized boolean hasVoice() { return !muted && queued > 0; }

    /** Output thread, once per piece: lowers the music and adds the voice (floats, 1.0 = full scale). */
    synchronized void mix(float[] L, float[] R, int frames, boolean duckMusic) {
        frames = Math.min(frames, Math.min(L.length, R.length)); // 1.8.1
        if ((!on || muted) && queued == 0 && duck >= 0.999f && hold == 0) { duck = 1f; return; }
        float d = duck;
        float pk = peak;
        for (int f = 0; f < frames; f++) {
            float v = 0;
            // 1.8.1: skip any empty piece, so the read below is always inside cur
            while (cur == null || curPos >= cur.length) { cur = q.poll(); curPos = 0; if (cur == null) break; }
            if (muted && cur != null) { cur = null; curPos = 0; q.clear(); queued = 0; cutLeft = -1; up.reset(); }
            if (cur != null && !muted) {
                v = cur[curPos++] * VOICE_GAIN;
                queued--;
                playedFrames++;
                if (cutLeft >= 0) {
                    v *= cutLeft / (float) CUT;
                    if (--cutLeft <= 0) { q.clear(); cur = null; queued = 0; cutLeft = -1; up.reset(); }
                }
                hold = HOLD;
            } else if (hold > 0) hold--;
            float target = (!on || muted) ? 1f : (hold > 0 ? DUCK_SPEAK : DUCK_CHAT);
            d += (target - d) * (target < d ? ATTACK : (on ? RELEASE : RELEASE_END));
            if (duckMusic) { L[f] *= d; R[f] *= d; }
            L[f] += v;
            R[f] += v;
            float a = Math.abs(v);
            if (a > pk) pk = a;
        }
        if (queued < 0) queued = 0;
        duck = d;
        peak = pk;
    }
}
