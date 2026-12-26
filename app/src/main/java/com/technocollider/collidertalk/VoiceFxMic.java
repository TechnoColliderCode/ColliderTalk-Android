package com.technocollider.collidertalk;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

/**
 * Captures the microphone with AudioRecord, applies the selected voice effect and sends
 * 16-bit mono PCM blocks to the TeamTalk SDK with insertAudioBlock().
 */
public class VoiceFxMic {

    public interface Sink {
        void onSamples(short[] data, int samples, int sampleRate);
    }

    private static final int[] RATES = {48000, 44100, 16000};

    private AudioRecord record;
    private Thread thread;
    private volatile boolean running = false;

    public boolean start(String effectKey, SettingsStore settings, Sink sink) {
        stop();
        for (int rate : RATES) {
            if (tryStart(rate, effectKey, settings, sink)) {
                return true;
            }
        }
        return false;
    }

    private boolean tryStart(int rate, String effectKey, SettingsStore settings, Sink sink) {
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            return false;
        }
        AudioRecord rec;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(min, rate / 5));
        } catch (Throwable t) {
            return false;
        }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            try {
                rec.release();
            } catch (Throwable ignored) {
            }
            return false;
        }
        final int blockSamples = Math.max(160, rate / 50); // 20 ms
        final VoiceFx.Unit fx = VoiceFx.create(effectKey, rate, settings);
        final short[] in = new short[blockSamples];
        final short[] out = new short[blockSamples];
        try {
            rec.startRecording();
        } catch (Throwable t) {
            try {
                rec.release();
            } catch (Throwable ignored) {
            }
            return false;
        }
        record = rec;
        running = true;
        thread = new Thread(() -> {
            while (running) {
                int n;
                try {
                    n = rec.read(in, 0, blockSamples);
                } catch (Throwable t) {
                    n = -1;
                }
                if (n <= 0) {
                    if (!running) {
                        break;
                    }
                    if (n < 0) {
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException e) {
                            break;
                        }
                    }
                    continue;
                }
                for (int i = 0; i < n; i++) {
                    float y = fx.process(in[i] / 32768f);
                    if (y > 1f) {
                        y = 1f;
                    } else if (y < -1f) {
                        y = -1f;
                    }
                    out[i] = (short) Math.round(y * 32767f);
                }
                sink.onSamples(out, n, rate);
            }
        }, "ct-voice-fx");
        thread.start();
        return true;
    }

    public void stop() {
        running = false;
        AudioRecord rec = record;
        record = null;
        if (rec != null) {
            try {
                rec.stop();
            } catch (Throwable ignored) {
            }
        }
        Thread t = thread;
        thread = null;
        if (t != null) {
            try {
                t.join(600);
            } catch (InterruptedException ignored) {
            }
        }
        if (rec != null) {
            try {
                rec.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
