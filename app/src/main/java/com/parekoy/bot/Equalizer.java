package com.parekoy.bot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 0.12: the Setup Equalizer of the Python version (3.3, yt_streamer.pyw: EQ_PRESETS, PRESET_REVERB,
 * build_custom_room_reverb, _build_af_string, _atmos_chain), done in Java on the PCM that goes to TeamTalk.
 *
 * Python hands mpv an ffmpeg filter chain ("equalizer=...,aecho=...,extrastereo=...,alimiter=..."). Android
 * has no mpv, so this class builds the same chain, with the same numbers, and runs each ffmpeg filter's
 * math itself: equalizer/highpass/bass/treble (the RBJ biquads ffmpeg uses, direct form I), aecho,
 * extrastereo and alimiter. {@link #filterString} gives the exact string Python would build, so the Linux
 * test can run it through ffmpeg and compare.
 *
 * Like Python, the settings are global: one set for every bot, applied to each song (both songs during a
 * crossfade), before the volume.
 */
public final class Equalizer {
    private Equalizer() { }

    public static final double[] FREQS = {31.25, 62.5, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final String[] LABELS = {"31Hz", "62Hz", "125Hz", "250Hz", "500Hz", "1kHz", "2kHz", "4kHz", "8kHz", "16kHz"};
    public static final int BANDS = 10;
    public static final int MIN_DB = -24, MAX_DB = 12;

    /** Python's EQ_PRESETS, in its order (the order of the Preset list). Custom has no levels of its own. */
    public static final String[] PRESET_NAMES = {"Custom", "Flat", "Small Room", "Big Room", "Concert Hall",
            "Home Theater", "Outdoor", "TV", "In-Car", "Studio", "Cinema", "Bass Boost", "Treble Boost", "Vocal",
            "Electronic", "Rock"};
    /** 1.6: re-tuned from Python's levels for the new filters: no boost in the 250 Hz "mud" zone on the
     *  bass presets, no harsh 2-4 kHz peaks on the bright ones, softer top shelves (no fizz). Each preset
     *  is also brought back to Flat's loudness automatically (see design()). */
    private static final double[][] PRESET_LEVELS = {
            null,
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},                          // Flat
            {-1.5, -1.0, 0.0, 0.5, 1.0, 1.5, 1.5, 1.5, 1.0, 0.5},    // Small Room
            {0.5, 1.0, 1.0, 0.5, 0.0, 0.5, 1.0, 1.5, 2.0, 2.0},      // Big Room
            {1.5, 2.0, 1.5, 0.5, 0.0, -0.5, 0.0, 1.0, 1.5, 2.0},     // Concert Hall
            {2.0, 3.0, 1.5, 0.0, -0.5, 0.5, 1.5, 2.0, 2.0, 1.5},     // Home Theater
            {-1.5, -1.0, -0.5, 0.0, 0.0, 0.5, 1.0, 1.5, 2.0, 2.0},   // Outdoor
            {-1.0, -0.5, 0.0, 1.0, 1.5, 2.0, 1.5, 1.0, 0.0, -1.0},   // TV
            {2.5, 3.5, 2.0, 0.5, 0.0, 0.0, 0.0, -0.5, -1.0, -1.5},   // In-Car
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},                          // Studio (reference: flat, no room)
            {1.5, 2.0, 1.0, 0.0, 0.0, 1.0, 1.5, 1.5, 1.0, 0.5},      // Cinema
            {4.0, 5.5, 3.5, 1.0, -0.5, 0.0, 0.0, 0.0, 0.0, 0.0},     // Bass Boost
            {0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 1.5, 2.5, 3.5, 4.0},      // Treble Boost
            {-1.0, -0.5, 0.0, 1.0, 2.0, 2.5, 2.0, 1.0, 0.0, 0.0},    // Vocal
            {3.5, 4.0, 1.5, 0.0, -1.0, -0.5, 1.0, 2.0, 3.0, 3.5},    // Electronic
            {3.0, 3.0, 1.5, 0.5, -0.5, 0.5, 2.0, 3.0, 3.0, 3.0},     // Rock
    };

    /** A room: Python's PRESET_REVERB entry (early reflections, tail, stereo width, dry level). */
    public static final class Room {
        public final int[] earlyMs, tailMs;
        public final double[] early, tail;
        public final double width, dry;
        Room(int[] earlyMs, double[] early, int[] tailMs, double[] tail, double width, double dry) {
            this.earlyMs = earlyMs; this.early = early; this.tailMs = tailMs; this.tail = tail;
            this.width = width; this.dry = dry;
        }
    }

    private static final Map<String, Room> PRESET_REVERB = new HashMap<>();
    static {
        PRESET_REVERB.put("Small Room", new Room(new int[]{13, 18, 25, 34, 47, 63}, new double[]{0.030, 0.025, 0.020, 0.015, 0.011, 0.008},
                new int[]{88, 130}, new double[]{0.028, 0.015}, 0.6, 0.95));
        PRESET_REVERB.put("Big Room", new Room(new int[]{16, 24, 35, 50, 70}, new double[]{0.045, 0.038, 0.030, 0.024, 0.018},
                new int[]{130, 200, 290, 400}, new double[]{0.025, 0.019, 0.014, 0.009}, 1.3, 0.93));
        PRESET_REVERB.put("Concert Hall", new Room(new int[]{22, 34, 50, 72, 100, 135}, new double[]{0.060, 0.050, 0.040, 0.030, 0.024, 0.016},
                new int[]{180, 310, 480, 700, 980, 1250}, new double[]{0.028, 0.022, 0.017, 0.012, 0.008, 0.005}, 1.5, 0.92));
        PRESET_REVERB.put("Home Theater", new Room(new int[]{11, 18, 28, 42, 60}, new double[]{0.050, 0.042, 0.033, 0.026, 0.019},
                new int[]{110, 180, 270, 390}, new double[]{0.028, 0.021, 0.015, 0.010}, 1.8, 0.93));
        PRESET_REVERB.put("Outdoor", new Room(new int[]{28, 50, 82}, new double[]{0.040, 0.033, 0.027},
                new int[]{240, 430, 700, 1000}, new double[]{0.024, 0.018, 0.013, 0.009}, 1.2, 0.94));
        PRESET_REVERB.put("In-Car", new Room(new int[]{8, 13, 20, 29, 41}, new double[]{0.040, 0.032, 0.025, 0.019, 0.014},
                new int[]{62, 95}, new double[]{0.034, 0.017}, 0.5, 0.96));
        PRESET_REVERB.put("TV", new Room(new int[]{12, 22, 36}, new double[]{0.018, 0.013, 0.009},
                new int[]{70}, new double[]{0.020}, 0.3, 0.98));
        PRESET_REVERB.put("Cinema", new Room(new int[]{14, 21, 31, 45, 64}, new double[]{0.045, 0.038, 0.030, 0.023, 0.017},
                new int[]{115, 190, 290, 420}, new double[]{0.026, 0.019, 0.013, 0.008}, 1.4, 0.94));
    }
    private static final int[] CUSTOM_EARLY_MS = {15, 22, 32, 46, 64};
    private static final double[] CUSTOM_EARLY = {0.045, 0.036, 0.028, 0.021, 0.015};
    private static final int[] CUSTOM_TAIL_MS = {110, 180, 270, 390};
    private static final double[] CUSTOM_TAIL = {0.026, 0.018, 0.012, 0.008};

    public static int presetIndex(String name) {
        for (int i = 0; i < PRESET_NAMES.length; i++) if (PRESET_NAMES[i].equals(name)) return i;
        return -1;
    }

    /** The levels of a built-in preset (a copy), or null for Custom or an unknown name. */
    public static double[] presetLevels(String name) {
        int i = presetIndex(name);
        return i <= 0 ? null : PRESET_LEVELS[i].clone();
    }

    /** Python's build_custom_room_reverb(amount, width): null when the amount is 0. */
    public static Room customRoom(int amount, int width) {
        amount = Math.max(0, Math.min(100, amount));
        if (amount <= 0) return null;
        width = Math.max(0, Math.min(100, width));
        double scale = amount / 100.0;
        double[] e = new double[CUSTOM_EARLY.length], t = new double[CUSTOM_TAIL.length];
        for (int i = 0; i < e.length; i++) e[i] = round(CUSTOM_EARLY[i] * scale, 4);
        for (int i = 0; i < t.length; i++) t[i] = round(CUSTOM_TAIL[i] * scale, 4);
        return new Room(CUSTOM_EARLY_MS, e, CUSTOM_TAIL_MS, t, (width / 100.0) * 2.0, 0.97 - (0.06 * scale));
    }

    // ------------------------------------------------------------------ settings

    /** What Python keeps on the manager and saves in global_settings.json, with the same keys and defaults. */
    public static final class Settings {
        /** global_eq: the Custom levels; switching presets never changes them. */
        public double[] customLevels = new double[BANDS];
        /** eq_preset */
        public String preset = "Custom";
        public boolean atmosEnabled = false;
        public int atmosLevel = 50, atmosSpatial = 50, atmosReverb = 50;
        public int customReverbAmount = 0, customReverbWidth = 50;

        public Settings copy() {
            Settings s = new Settings();
            s.customLevels = customLevels.clone();
            s.preset = preset;
            s.atmosEnabled = atmosEnabled;
            s.atmosLevel = atmosLevel; s.atmosSpatial = atmosSpatial; s.atmosReverb = atmosReverb;
            s.customReverbAmount = customReverbAmount; s.customReverbWidth = customReverbWidth;
            return s;
        }

        /** The levels that really play: the preset's, or the Custom ones. */
        public double[] activeLevels() {
            double[] p = presetLevels(preset);
            return p != null ? p : customLevels.clone();
        }

        /** Python's get_active_reverb(): the preset's room, the user's Custom room, or none. */
        public Room activeRoom() {
            if (!"Custom".equals(preset)) return PRESET_REVERB.get(preset);
            return customRoom(customReverbAmount, customReverbWidth);
        }

        public String toJson() {
            StringBuilder b = new StringBuilder("{\"global_eq\": [");
            for (int i = 0; i < BANDS; i++) b.append(i > 0 ? ", " : "").append(pyFloat(customLevels[i]));
            b.append("], \"eq_preset\": ").append(quote(preset))
                    .append(", \"dolby_atmos_enabled\": ").append(atmosEnabled)
                    .append(", \"dolby_atmos_level\": ").append(atmosLevel)
                    .append(", \"dolby_atmos_spatial\": ").append(atmosSpatial)
                    .append(", \"dolby_atmos_reverb\": ").append(atmosReverb)
                    .append(", \"custom_reverb_amount\": ").append(customReverbAmount)
                    .append(", \"custom_reverb_width\": ").append(customReverbWidth)
                    .append("}");
            return b.toString();
        }

        /** Reads Python's keys from a parsed JSON object; anything missing keeps Python's default. */
        @SuppressWarnings("unchecked")
        public static Settings fromJson(String text) {
            Settings s = new Settings();
            if (text == null || text.trim().isEmpty()) return s;
            Object o;
            try { o = Json.parse(text); } catch (RuntimeException e) { return s; }
            if (!(o instanceof Map)) return s;
            Map<String, Object> m = (Map<String, Object>) o;
            Object eq = m.get("global_eq");
            if (eq instanceof List) {
                List<Object> l = (List<Object>) eq;
                for (int i = 0; i < BANDS && i < l.size(); i++) {
                    if (l.get(i) instanceof Number) s.customLevels[i] = ((Number) l.get(i)).doubleValue();
                }
            }
            Object p = m.get("eq_preset");
            if (p instanceof String && presetIndex((String) p) >= 0) s.preset = (String) p;
            Object a = m.get("dolby_atmos_enabled");
            if (a instanceof Boolean) s.atmosEnabled = (Boolean) a;
            s.atmosLevel = intOr(m.get("dolby_atmos_level"), 50);
            s.atmosSpatial = intOr(m.get("dolby_atmos_spatial"), 50);
            s.atmosReverb = intOr(m.get("dolby_atmos_reverb"), 50);
            s.customReverbAmount = intOr(m.get("custom_reverb_amount"), 0);
            s.customReverbWidth = intOr(m.get("custom_reverb_width"), 50);
            return s;
        }

        private static int intOr(Object o, int d) {
            return o instanceof Number ? Math.max(0, Math.min(100, ((Number) o).intValue())) : d;
        }
    }

    private static volatile Settings current = new Settings();

    /** A copy of the settings every bot uses now. */
    public static Settings get() { return current.copy(); }

    /** Applies new settings to every bot at once, like Python's on_eq does for each bot (live). */
    public static void set(Settings s) { current = s.copy(); }

    static Settings live() { return current; }

    // ------------------------------------------------------------------ the chain

    /** One ffmpeg filter of the chain, with the numbers it gets after Python's formatting. */
    static final class Stage {
        final String slot;   // where it sits, so its state carries over when the settings change
        final String kind;   // peq_o, peq_q, hp, lowshelf, highshelf, echo, xstereo, limit
        final double f, w, g;
        final double inGain, outGain;
        final int[] delaysMs;
        final double[] decays;
        final String text;   // the ffmpeg filter, as Python writes it
        Stage(String slot, String kind, double f, double w, double g, String text) {
            this.slot = slot; this.kind = kind; this.f = f; this.w = w; this.g = g; this.text = text;
            this.inGain = 0; this.outGain = 0; this.delaysMs = null; this.decays = null;
        }
        Stage(String slot, double inGain, double outGain, int[] delaysMs, double[] decays, String text) {
            this.slot = slot; this.kind = "echo"; this.f = 0; this.w = 0; this.g = 0; this.text = text;
            this.inGain = inGain; this.outGain = outGain; this.delaysMs = delaysMs; this.decays = decays;
        }
    }

    /** ffmpeg's bass/treble at their default width (0.5) measure as a Q of 1/sqrt(2) shelf (ffmpeg 8). */
    private static final double SHELF_Q = Math.sqrt(0.5);

    /** Python's _build_af_string(), as stages. */
    static List<Stage> chain(Settings s) {
        List<Stage> parts = new ArrayList<>();
        double[] lv = s.activeLevels();
        for (int i = 0; i < BANDS; i++) {
            parts.add(new Stage("eq" + i, "peq_o", FREQS[i], 1, lv[i],
                    "equalizer=f=" + pyFloat(FREQS[i]).replace(".0", "") + ":width_type=o:width=1:g=" + pyFloat(lv[i])));
        }
        Room room = s.activeRoom();
        if (room != null) {
            double dry = round(room.dry, 2);
            if (room.earlyMs.length > 0) parts.add(echo("room.early", 1.0, dry, String.format(Locale.ROOT, "%.2f", dry), room.earlyMs, room.early));
            if (room.tailMs.length > 0) parts.add(echo("room.tail", 1.0, 0.92, "0.92", room.tailMs, room.tail));
        }
        if (s.atmosEnabled) {
            int L = clamp100(s.atmosLevel), S = clamp100(s.atmosSpatial), R = clamp100(s.atmosReverb);
            parts.add(new Stage("atmos.hp", "hp", 35, 0.707, 0, "highpass=f=35"));
            double m = round((S / 100.0) * 2.6, 2);
            parts.add(new Stage("atmos.xs", "xstereo", 0, 0, m, "extrastereo=m=" + f2(m)));
            if (R > 0) {
                double rfrac = Math.pow(R / 100.0, 0.55);
                double a = 0.16 * rfrac;
                parts.add(echo("atmos.height", 1.0, 0.93, "0.93", new int[]{6, 11, 17, 24},
                        new double[]{a, a * 0.80, a * 0.61, a * 0.44}));
                double b = 0.24 * rfrac;
                int[] taps = {35, 64, 102, 150, 250, 350, 480, 650};
                double[] ratios = {1.00, 0.78, 0.60, 0.46, 0.35, 0.27, 0.20, 0.15};
                double[] dec = new double[taps.length];
                for (int i = 0; i < taps.length; i++) dec[i] = b * ratios[i];
                parts.add(echo("atmos.tail", 1.0, 0.90, "0.90", taps, dec));
            }
            double gp = round((L / 100.0) * 1.6, 2);
            parts.add(new Stage("atmos.presence", "peq_q", 3200, 1, gp, "equalizer=f=3200:t=q:w=1:g=" + f2(gp)));
            double gt = round((L / 100.0) * 2.5, 2);
            parts.add(new Stage("atmos.bass", "lowshelf", 100, SHELF_Q, gt, "bass=g=" + f2(gt)));
            parts.add(new Stage("atmos.treble", "highshelf", 3000, SHELF_Q, gt, "treble=g=" + f2(gt)));
            parts.add(new Stage("atmos.air", "highshelf", 11000, SHELF_Q, -1.0, "treble=g=-1.0:f=11000"));
        } else {
            double width = room != null ? room.width : 0.0;
            if (width > 0.01) {
                double m = round(width, 2);
                parts.add(new Stage("room.xs", "xstereo", 0, 0, m, "extrastereo=m=" + f2(m)));
            }
        }
        parts.add(new Stage("limit", "limit", 0, 0, 0, "alimiter=limit=0.95:attack=5:release=150"));
        return parts;
    }

    private static Stage echo(String slot, double in, double out, String outText, int[] ms, double[] decays) {
        double[] d = new double[decays.length];
        StringBuilder dl = new StringBuilder(), dc = new StringBuilder();
        for (int i = 0; i < ms.length; i++) {
            String t = fmtDecay(decays[i]);
            d[i] = Double.parseDouble(t);
            dl.append(i > 0 ? "|" : "").append(ms[i]);
            dc.append(i > 0 ? "|" : "").append(t);
        }
        return new Stage(slot, in, out, ms.clone(), d, "aecho=1.0:" + outText + ":" + dl + ":" + dc);
    }

    /** The ffmpeg filter chain Python's _build_af_string() gives for these settings. */
    public static String filterString(Settings s) {
        StringBuilder b = new StringBuilder();
        for (Stage st : chain(s)) b.append(b.length() > 0 ? "," : "").append(st.text);
        return b.toString();
    }

    /** True when the chain changes nothing (Flat or Custom at 0, no room, no Atmos): then Android skips it. */
    public static boolean isNeutral(Settings s) {
        if (s.atmosEnabled || s.activeRoom() != null) return false;
        for (double v : s.activeLevels()) if (v != 0) return false;
        return true;
    }

    /** A short line for the log. */
    public static String describe(Settings s) {
        StringBuilder b = new StringBuilder("preset=").append(s.preset);
        if ("Custom".equals(s.preset)) {
            b.append(" levels=[");
            for (int i = 0; i < BANDS; i++) b.append(i > 0 ? "," : "").append(fmtDb(s.customLevels[i]));
            b.append("] room=").append(s.customReverbAmount).append("%/").append(s.customReverbWidth).append("%");
        }
        b.append(" atmos=").append(s.atmosEnabled ? "on " + s.atmosLevel + "/" + s.atmosSpatial + "/" + s.atmosReverb : "off");
        return b.toString();
    }

    /** "3", "1.5", "-24": a dB value without a needless ".0". */
    public static String fmtDb(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    // ------------------------------------------------------------------ Python's number formatting

    private static int clamp100(int v) { return Math.max(0, Math.min(100, v)); }

    /** Python's round(x, n) / "%.nf": the exact binary value, ties to even. */
    static double round(double v, int places) {
        return new BigDecimal(v).setScale(places, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static String f2(double v) {
        return new BigDecimal(v).setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }

    /** Python's _fmt_decay(): between 0.001 and 1, three decimals. */
    static String fmtDecay(double v) {
        if (v < 0.001) v = 0.001;
        else if (v > 1.0) v = 1.0;
        return new BigDecimal(v).setScale(3, RoundingMode.HALF_EVEN).toPlainString();
    }

    /** Python's repr() of a float that holds a short decimal: 0.0, 1.5, 31.25, -24.0. */
    static String pyFloat(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return (v == 0 ? "0" : String.valueOf((long) v)) + ".0";
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.append('"').toString();
    }

    // ------------------------------------------------------------------ the processor (1.6)

    /** 1.6: the octave bands as real filters: a low shelf for 31 Hz, peaks for 62 Hz to 8 kHz, a high
     *  shelf for 16 kHz ("air"), a little wider than an octave so neighbouring bands blend smoothly. */
    static final double BAND_Q = 1.40, SHELF_Q6 = 0.70;

    static Dsp.Biquad bandFilter(int i, double g, int rate) {
        if (i == 0) return new Dsp.Biquad().set(Dsp.Biquad.LOWSHELF, 40, SHELF_Q6, g, rate);
        if (i == BANDS - 1) return new Dsp.Biquad().set(Dsp.Biquad.HIGHSHELF, 12000, SHELF_Q6, g, rate);
        return new Dsp.Biquad().set(Dsp.Biquad.PEAK, FREQS[i], BAND_Q, g, rate);
    }

    /** Music as people hear it, per third of an octave: a pop/OPM master's spectrum (flat from
     *  60 Hz to 4 kHz, falling outside) weighted the way the ear and LUFS weigh loudness (less bass,
     *  a little more presence). Used to keep every preset as loud as Flat. */
    private static final double[] GRID = new double[31];
    private static final double[] WEIGHT = new double[31];
    static {
        double sum = 0;
        for (int i = 0; i < GRID.length; i++) {
            double f = 25 * Math.pow(2, i / 3.0);
            GRID[i] = f;
            double music = 1;
            if (f < 60) music = Math.pow(f / 60, 1.0);
            if (f > 4000) music = Math.pow(4000 / f, 2.0);
            double k = 1 / (1 + Math.pow(60 / f, 4));                 // the ear's bass roll-off (K-weighting)
            k *= 1 + 0.58 * (1 / (1 + Math.pow(1500 / f, 2)));         // +2 dB presence shelf
            WEIGHT[i] = music * k;
            sum += WEIGHT[i];
        }
        for (int i = 0; i < WEIGHT.length; i++) WEIGHT[i] /= sum;
    }

    /** The loudness change (as a power ratio) of a set of filters, on music. */
    static double loudnessRatio(List<Dsp.Biquad> fs, int rate) {
        double p = 0;
        for (int i = 0; i < GRID.length; i++) {
            double h = 1;
            for (Dsp.Biquad b : fs) h *= b.power(GRID[i], rate);
            p += WEIGHT[i] * h;
        }
        return p;
    }

    /** What one setting turns into: the filters, the room, the Atmos-style stage and the make-up gain. */
    static final class Design {
        final List<Dsp.Biquad> eq = new ArrayList<>();
        Room room;
        boolean atmos;
        double atmosLevel, atmosWidth, atmosAmb;
        float makeup = 1f;
    }

    /** Measured on loud and quiet songs: the extra loudness of the room and Atmos stages (dB), taken off. */
    static double ROOM_TRIM_DB = 0.0, ATMOS_TRIM_DB = 0.0;

    static Design design(Settings s, int rate) {
        Design d = new Design();
        double[] lv = s.activeLevels();
        boolean bass = false;
        double maxBoost = 0;
        for (int i = 0; i < BANDS; i++) {
            double g = Math.max(MIN_DB, Math.min(MAX_DB, lv[i]));
            if (g == 0) continue;
            d.eq.add(bandFilter(i, g, rate));
            if (i <= 2 && g > 0) bass = true;
            maxBoost = Math.max(maxBoost, g);
        }
        // any bass boost: a 25 Hz high-pass keeps the low end tight (no rumble, no wasted headroom)
        if (bass) d.eq.add(0, new Dsp.Biquad().set(Dsp.Biquad.HIGHPASS, 28, 0.707, 0, rate));
        double ratio = loudnessRatio(d.eq, rate);
        d.room = s.activeRoom();
        double trim = 0;
        if (d.room != null) {
            double wet = 0;
            for (double v : d.room.early) wet += v * v;
            for (double v : d.room.tail) wet += v * v;
            ratio *= d.room.dry * d.room.dry * (1 + wet);
            trim += ROOM_TRIM_DB;
        }
        if (s.atmosEnabled) {
            d.atmos = true;
            double L = clamp100(s.atmosLevel), S = clamp100(s.atmosSpatial), R = clamp100(s.atmosReverb);
            d.atmosLevel = 0.4 + 0.012 * L;        // 1.0 at the default 50
            d.atmosWidth = S / 100.0;
            d.atmosAmb = R / 100.0;
            ratio *= loudnessRatio(atmosContour(d.atmosLevel, rate), rate);
            trim += ATMOS_TRIM_DB;
        }
        double db = -10 * Math.log10(ratio) - trim;
        // measured: a preset with strong boosts loses about half a dB more in the limiter than Flat
        if (maxBoost >= 3 || s.atmosEnabled) db += 0.5;
        // bring louder settings down fully; lift quieter ones a little (the limiter would pay for more)
        db = Math.max(-12, Math.min(2.5, db));
        d.makeup = (float) Dsp.dbToLin(db);
        return d;
    }

    /** The Atmos-style tone: tight sub-bass, a fuller low end, less mud, a slight scoop, open air. */
    static List<Dsp.Biquad> atmosContour(double l, int rate) {
        List<Dsp.Biquad> c = new ArrayList<>();
        c.add(new Dsp.Biquad().set(Dsp.Biquad.HIGHPASS, 24, 0.707, 0, rate));
        c.add(new Dsp.Biquad().set(Dsp.Biquad.LOWSHELF, 75, 0.71, 3.2 * l, rate));
        c.add(new Dsp.Biquad().set(Dsp.Biquad.PEAK, 300, 0.9, -2.0 * l, rate));
        c.add(new Dsp.Biquad().set(Dsp.Biquad.PEAK, 2500, 1.0, -0.7 * l, rate));
        c.add(new Dsp.Biquad().set(Dsp.Biquad.HIGHSHELF, 10000, 0.71, 2.6 * l, rate));
        c.add(new Dsp.Biquad().set(Dsp.Biquad.PEAK, 6800, 2.5, -0.8 * l, rate));   // keeps the air from fizzing
        return c;
    }

    /**
     * One song's chain. Floats in and out (1.0 = full scale) and nothing is clipped here: the one
     * limiter is the true-peak limiter at the end of the Player. It follows the global settings as they
     * change; a change glides over 30 ms so moving a slider never clicks.
     */
    public static final class Processor {
        private final int rate;
        private Settings seen;
        private boolean neutral = true;
        private Design d;
        private Dsp.Biquad[] eq = new Dsp.Biquad[0];
        private float gain = 1f, gainTarget = 1f;
        private final RoomFx roomFx;
        private final AtmosFx atmosFx;
        private boolean mono;

        public Processor(int rate) {
            this.rate = rate;
            roomFx = new RoomFx(rate);
            atmosFx = new AtmosFx(rate);
        }

        /** A mono channel: the Atmos-style stage skips the widening (only the centre would be heard). */
        public void setMono(boolean m) { mono = m; }

        public boolean active() {
            update();
            return !neutral;
        }

        private void update() {
            Settings s = current;
            if (s == seen) return;
            boolean wasNeutral = neutral;
            seen = s;
            neutral = isNeutral(s);
            if (neutral) { d = null; eq = new Dsp.Biquad[0]; gain = gainTarget = 1f; return; }
            Design nd = design(s, rate);
            // keep each filter's memory when only its numbers change (a slider move doesn't cut the sound)
            Dsp.Biquad[] ne = nd.eq.toArray(new Dsp.Biquad[0]);
            for (int i = 0; i < ne.length && i < eq.length; i++) {
                Dsp.Biquad o = eq[i];
                o.b0 = ne[i].b0; o.b1 = ne[i].b1; o.b2 = ne[i].b2; o.a1 = ne[i].a1; o.a2 = ne[i].a2;
                ne[i] = o;
            }
            eq = ne;
            if (nd.room != null) roomFx.configure(nd.room);
            if (nd.atmos) atmosFx.configure(nd, rate);
            d = nd;
            gainTarget = nd.makeup;
            if (wasNeutral) gain = gainTarget;
        }

        /** Runs the chain over n frames of left and right, in place. */
        public void process(float[] l, float[] r, int n) {
            update();
            if (neutral) return;
            for (Dsp.Biquad b : eq) b.process(l, r, n);
            Design dd = d;
            if (dd.room != null) roomFx.process(l, r, n, dd.atmos || mono);
            if (dd.atmos) atmosFx.process(l, r, n, mono);
            float g = gain, t = gainTarget;
            float step = (t - g) / Math.max(1, rate * 0.03f);
            for (int i = 0; i < n; i++) {
                if (g != t) { g += step; if ((step > 0 && g > t) || (step < 0 && g < t)) g = t; }
                l[i] *= g; r[i] *= g;
            }
            gain = g;
        }
    }

    /** A delay line read at several taps. */
    static final class Taps {
        final float[] buf;
        final int mask;
        int w;
        Taps(int size) { int s = 1; while (s < size) s <<= 1; buf = new float[s]; mask = s - 1; }
        void push(float v) { buf[w] = v; w = (w + 1) & mask; }
        float at(int delay) { return buf[(w - 1 - delay) & mask]; }
    }

    /** A room preset: the same reflections as before, but taken from a darker, bass-free copy of the
     *  music (real walls soak up highs, and bass in an echo is mud), with slightly different times on
     *  the left and right so it sounds like a space instead of a metallic echo. */
    static final class RoomFx {
        private final int rate;
        private final Taps tl, tr;
        private int[] el = new int[0], er = new int[0], tlD = new int[0], trD = new int[0];
        private float[] eg = new float[0], tg = new float[0];
        private float dry = 1f, width;
        private final Dsp.Biquad hp = new Dsp.Biquad(), lp = new Dsp.Biquad();

        RoomFx(int rate) {
            this.rate = rate;
            tl = new Taps((int) (rate * 1.4)); tr = new Taps((int) (rate * 1.4));
            hp.set(Dsp.Biquad.HIGHPASS, 180, 0.707, 0, rate);
            lp.set(Dsp.Biquad.LOWPASS, 6500, 0.707, 0, rate);
        }

        void configure(Room room) {
            int ne = room.earlyMs.length, nt = room.tailMs.length;
            el = new int[ne]; er = new int[ne]; eg = new float[ne];
            for (int i = 0; i < ne; i++) {
                el[i] = room.earlyMs[i] * rate / 1000;
                er[i] = (int) (room.earlyMs[i] * 1.09 * rate / 1000);
                eg[i] = (float) room.early[i];
            }
            tlD = new int[nt]; trD = new int[nt]; tg = new float[nt];
            for (int i = 0; i < nt; i++) {
                tlD[i] = room.tailMs[i] * rate / 1000;
                trD[i] = (int) (room.tailMs[i] * 0.93 * rate / 1000);
                tg[i] = (float) room.tail[i];
            }
            dry = (float) room.dry;
            width = (float) Math.min(0.6, room.width * 0.25);
        }

        void process(float[] L, float[] R, int n, boolean noWiden) {
            for (int i = 0; i < n; i++) {
                float l = L[i], r = R[i];
                tl.push(lp.l(hp.l(l))); tr.push(lp.r(hp.r(r)));
                float wl = 0, wr = 0;
                for (int k = 0; k < el.length; k++) { wl += eg[k] * tr.at(er[k]); wr += eg[k] * tl.at(el[k]); }
                for (int k = 0; k < tlD.length; k++) { wl += tg[k] * tl.at(tlD[k]); wr += tg[k] * tr.at(trD[k]); }
                l = (l + wl) * dry; r = (r + wr) * dry;
                if (!noWiden && width > 0) {   // a touch of extra width, mono-safe (only the side grows)
                    float m = (l + r) * 0.5f, s = (l - r) * 0.5f * (1 + width);
                    l = m + s; r = m - s;
                }
                L[i] = l; R[i] = r;
            }
        }
    }

    /**
     * The Atmos-style stage (not Dolby Atmos: an effect in its spirit). In order:
     * the tone contour; mid/side widening above 160 Hz only, so the bass stays centred and a phone
     * speaker or a mono channel loses nothing (the mid, which is all mono hears, is never changed by it);
     * a subtle ambience made from the mid, different on each side, without bass or harsh highs;
     * a little extra bass you feel on small speakers (harmonics of the 40-90 Hz notes, kept quiet); and a
     * light two-band compressor that gives the low end punch without pumping.
     */
    static final class AtmosFx {
        private Dsp.Biquad[] contour = new Dsp.Biquad[0];
        private final Dsp.Biquad sideLow = new Dsp.Biquad(), sideAir = new Dsp.Biquad();
        private final Dsp.Biquad ambHp = new Dsp.Biquad(), ambLp = new Dsp.Biquad();
        private final Dsp.Biquad bassLp = new Dsp.Biquad(), harmHp = new Dsp.Biquad(), harmLp = new Dsp.Biquad();
        private final Dsp.Biquad xoL = new Dsp.Biquad(), xoR = new Dsp.Biquad();
        private final Taps amb;
        private final int[] ambL, ambR;
        private final float[] ambG;
        private float width = 1.45f, ambAmt, harm, lowEnv, highEnv;
        private final float attL, relL, attH, relH;

        AtmosFx(int rate) {
            amb = new Taps(rate / 2);
            int[] ms = {7, 13, 19, 29, 41, 59, 83, 113};
            ambL = new int[ms.length]; ambR = new int[ms.length]; ambG = new float[ms.length];
            for (int i = 0; i < ms.length; i++) {
                ambL[i] = ms[i] * rate / 1000;
                ambR[i] = (int) (ms[i] * (i % 2 == 0 ? 1.13 : 0.89) * rate / 1000);
                ambG[i] = (float) (Math.pow(0.78, i) * (i % 2 == 0 ? 1 : -1));
            }
            sideLow.set(Dsp.Biquad.LOWPASS, 160, 0.707, 0, rate);
            sideAir.set(Dsp.Biquad.HIGHSHELF, 6000, 0.71, 1.2, rate);
            ambHp.set(Dsp.Biquad.HIGHPASS, 250, 0.707, 0, rate);
            ambLp.set(Dsp.Biquad.LOWPASS, 7000, 0.707, 0, rate);
            bassLp.set(Dsp.Biquad.LOWPASS, 90, 0.707, 0, rate);
            harmHp.set(Dsp.Biquad.HIGHPASS, 110, 0.707, 0, rate);
            harmLp.set(Dsp.Biquad.LOWPASS, 330, 0.707, 0, rate);
            xoL.set(Dsp.Biquad.LOWPASS, 120, 0.707, 0, rate);
            xoR.set(Dsp.Biquad.LOWPASS, 120, 0.707, 0, rate);
            attL = (float) (1 - Math.exp(-1.0 / (0.015 * rate)));
            relL = (float) (1 - Math.exp(-1.0 / (0.160 * rate)));
            attH = (float) (1 - Math.exp(-1.0 / (0.008 * rate)));
            relH = (float) (1 - Math.exp(-1.0 / (0.130 * rate)));
        }

        void configure(Design d, int rate) {
            Dsp.Biquad[] nc = atmosContour(d.atmosLevel, rate).toArray(new Dsp.Biquad[0]);
            if (contour.length == nc.length) {
                for (int i = 0; i < nc.length; i++) {
                    Dsp.Biquad o = contour[i];
                    o.b0 = nc[i].b0; o.b1 = nc[i].b1; o.b2 = nc[i].b2; o.a1 = nc[i].a1; o.a2 = nc[i].a2;
                }
            } else contour = nc;
            width = (float) (1 + 0.9 * d.atmosWidth);          // side +3.2 dB at the default, +5.6 dB at 100
            ambAmt = (float) (0.10 * Math.pow(d.atmosAmb, 0.7));
            harm = (float) (0.35 * d.atmosLevel);
        }

        private static float comp(float env, float thr, float ratio) {
            if (env <= thr) return 1f;
            return (float) Math.pow(env / thr, 1 / ratio - 1);
        }

        void process(float[] L, float[] R, int n, boolean mono) {
            for (Dsp.Biquad b : contour) b.process(L, R, n);
            final float w = mono ? 1f : width;
            for (int i = 0; i < n; i++) {
                float l = L[i], r = R[i];
                float m = (l + r) * 0.5f, s = (l - r) * 0.5f;
                // width: only the side above 160 Hz grows; the side's bass is narrowed (tight, centred low end)
                float sl = sideLow.l(s);
                float sh = s - sl;
                s = sl * 0.5f + sideAir.l(sh) * w;
                // bass you can feel on small speakers: harmonics of the lowest notes, filtered and quiet
                float b = bassLp.l(m);
                float h = (float) (Math.tanh(b * 2.5) / 2.5) - b;   // only the harmonics the curve adds
                m += harmLp.l(harmHp.l(h * -4f)) * harm;
                // ambience from the mid, different on each side (a space, not an echo)
                amb.push(ambLp.l(ambHp.l(m)));
                if (ambAmt > 0) {
                    float al = 0, ar = 0;
                    for (int k = 0; k < ambL.length; k++) { al += ambG[k] * amb.at(ambL[k]); ar += ambG[k] * amb.at(ambR[k]); }
                    if (mono) { m += (al + ar) * 0.5f * ambAmt * 0.6f; }
                    else s += (al - ar) * 0.5f * ambAmt * 1.4f + 0f;
                    m += (al + ar) * 0.25f * ambAmt;
                }
                l = m + s; r = m - s;
                // light two-band compressor, linked: lows 1.8:1 from -12 dBFS, highs 1.3:1 from -9 dBFS
                float ll = xoL.l(l), lr = xoR.r(r);
                float hl = l - ll, hr = r - lr;
                float pl = Math.max(Math.abs(ll), Math.abs(lr)), ph = Math.max(Math.abs(hl), Math.abs(hr));
                lowEnv += (pl - lowEnv) * (pl > lowEnv ? attL : relL);
                highEnv += (ph - highEnv) * (ph > highEnv ? attH : relH);
                float gl = comp(lowEnv, 0.25f, 1.8f), gh = comp(highEnv, 0.35f, 1.3f);
                L[i] = ll * gl + hl * gh; R[i] = lr * gl + hr * gh;
            }
        }
    }
}
