package com.electrikrich.deskclock;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The "Advanced" and "Super advanced" music settings: every number the music analysis and the
 * digit movement use, in one table, so the phone settings and the web page can both build their
 * controls from it. Values live in the normal settings file as floats named "t_" + key.
 *
 * Read the current value with Tune.v(INDEX). Defaults are the values the clock always used, so
 * leaving everything alone changes nothing.
 */
final class Tune {

    private Tune() { }

    static final int ADV = 0, SUPER = 1;

    static final class P {
        final String key, group, label, help, unit;
        final int level;
        final float min, max, step, def;
        final String[] opts;      // a choice list instead of a slider (value = index)
        final boolean restart;    // the microphone restarts to use it
        P(int level, String group, String key, String label, String help, float min, float max, float step,
          float def, String unit, String[] opts, boolean restart) {
            this.level = level; this.group = group; this.key = key; this.label = label; this.help = help;
            this.min = min; this.max = max; this.step = step; this.def = def; this.unit = unit;
            this.opts = opts; this.restart = restart;
        }
    }

    private static P a(String g, String k, String l, String h, float min, float max, float step, float def, String unit) {
        return new P(ADV, g, k, l, h, min, max, step, def, unit, null, false);
    }

    private static P s(String g, String k, String l, String h, float min, float max, float step, float def, String unit) {
        return new P(SUPER, g, k, l, h, min, max, step, def, unit, null, false);
    }

    private static P choice(String g, String k, String l, String h, int def, String... opts) {
        return new P(SUPER, g, k, l, h, 0, opts.length - 1, 1, def, "", opts, true);
    }

    // ---------------------------------------------------------------- index of every setting
    static final int BASS_LO = 0, BASS_HI = 1, MID_HI = 2, TREB_HI = 3, QUIET_HOLD = 4,
            HIT_MIN = 5, HIT_JUMP = 6, HIT_OVER_AVG = 7, HIT_AVG_TIME = 8, HIT_GAP = 9, KICK_FROM = 10, ATT_FROM = 11,
            STIFF_LO = 12, STIFF_HI = 13, DAMP_LO = 14, DAMP_HI = 15, STAGGER = 16, RIPPLE_STEP = 17,
            SWELL = 18, ZOOM_MAX = 19, SQUASH_MAX = 20, GLOW_MID = 21, GLOW_RISE = 22, GLOW_FALL = 23,
            AUTO_EVERY = 24, FPS = 25,
            PM_RISE = 26, PM_FALL = 27, PM_LONG = 28, PM_WARM = 29, PM_WARM_FRAMES = 30,
            KICK_SCALE = 31, KICK_POW = 32, KICK_MAX = 33,
            NOISE_CREEP = 34, GATE_MAX = 35, GATE_MIN = 36, QUIET_HIT_DECAY = 37, QUIET_SM_DECAY = 38,
            LED_LO = 39, LED_HI = 40, LED_BANDS = 41, LED_GAIN_RISE = 42, LED_GAIN_FALL = 43,
            LED_SM_RISE = 44, LED_SM_FALL = 45, LED_BAND_RISE = 46, LED_BAND_FALL = 47, LED_POW = 48,
            LED_NOISE_MUL = 49, LED_SCALE = 50, LED_GLOW_RISE = 51, LED_GLOW_FALL = 52,
            FFT = 53, HOP = 54, RATE = 55, SOURCE = 56, WINDOW = 57, PHONE_FX = 58, NET = 59, NET_RATE = 60,
            OFF_MIC = 61, OFF_NET = 62, BPM_MIN = 63, BPM_MAX = 64, BPM_PREF = 65, LOCK_CONF = 66, DOWNBEAT = 67,
            BOTH_EXTRA = 68, ONSET_LO = 69, ONSET_HI = 70, ONSET_GAP = 71,
            ONSET_K = 72, ONSET_RATIO = 73, ONSET_LOOK = 74, TEMPO_HIST = 75, TEMPO_EVERY = 76, HALF_W = 77,
            QUARTER_W = 78, PRIOR_W = 79, TEMPO_HOLD = 80, TEMPO_SMOOTH = 81, CONF_SMOOTH = 82;

    static final String G_BANDS = "What counts as bass, mid and treble",
            G_HIT = "When a beat counts as a hit",
            G_MOVE = "How the digits move",
            G_GLOW = "Swell and background glow",
            G_PM = "projectM loudness (Loudness.cpp)",
            G_GATE = "Room-noise gate and silence",
            G_LED = "audio-reactive-led-strip",
            G_CAP = "Sound capture (the microphone restarts)",
            G_NET = "Sound from the PC (Wi-Fi)",
            G_BEAT = "Beat tracking (\"Move the digits on: the beat\")",
            G_BEAT2 = "Beat tracker internals";

    static final P[] ALL = {
            a(G_BANDS, "bassLo", "Bass from", "Lowest sound counted as bass. A phone mic hears little below ~80 Hz; line-in can go lower", 20, 400, 5, 80, "Hz"),
            a(G_BANDS, "bassHi", "Bass up to", "Kick drum punch sits around 60-400 Hz", 100, 2000, 10, 400, "Hz"),
            a(G_BANDS, "midHi", "Mid up to", "Mids run from the bass limit to here", 600, 8000, 50, 2500, "Hz"),
            a(G_BANDS, "trebHi", "Treble up to", "Capped at half the sample rate", 2000, 20000, 100, 8000, "Hz"),
            a(G_GATE, "quietHold", "Keep reacting after the music stops", "Stops gaps between notes flickering in and out", 0.05f, 5, 0.05f, 0.46f, "s"),

            a(G_HIT, "hitMin", "Smallest hit", "Bass level a hit must reach (0 = none, 1 = strong)", 0.02f, 1.5f, 0.01f, 0.25f, ""),
            a(G_HIT, "hitJump", "Jump from the last frame", "A hit must be this many times the level ~33 ms before", 1, 4, 0.05f, 1.3f, "x"),
            a(G_HIT, "hitOverAvg", "Above the recent average", "A hit must be this many times the recent bass average", 1, 5, 0.05f, 1.5f, "x"),
            a(G_HIT, "hitAvgTime", "Recent average over", "How long that average looks back", 0.1f, 5, 0.1f, 0.5f, "s"),
            a(G_HIT, "hitGap", "Shortest gap between hits", "110 ms allows up to ~545 hits a minute", 20, 1000, 10, 110, "ms"),
            a(G_HIT, "kickFrom", "projectM: hit starts at", "Bass this many times its own ~4 s average starts to count (1.0 = usual)", 0.7f, 2, 0.01f, 1.05f, "x"),
            a(G_GLOW, "attFrom", "projectM: glow starts at", "The same for the smoothed levels that drive swell and glow", 0.5f, 2, 0.01f, 0.95f, "x"),

            a(G_MOVE, "stiffLo", "Spring stiffness, softest digit", "Each digit gets its own stiffness between these two. Higher = snaps back faster", 10, 800, 5, 120, ""),
            a(G_MOVE, "stiffHi", "Spring stiffness, stiffest digit", null, 10, 800, 5, 210, ""),
            a(G_MOVE, "dampLo", "Damping, bounciest digit", "Lower = wobbles longer", 0.5f, 40, 0.5f, 6, ""),
            a(G_MOVE, "dampHi", "Damping, calmest digit", null, 0.5f, 40, 0.5f, 12, ""),
            a(G_MOVE, "stagger", "Stagger between digits", "How out of step the digits get hit. 0 = all at once", 0, 400, 5, 100, "%"),
            a(G_MOVE, "rippleStep", "Ripple: delay per digit", "Ripple mode only", 0, 300, 5, 65, "ms"),
            a(G_GLOW, "swell", "Whole-clock swell with the bass", null, 0, 30, 0.5f, 5, "%"),
            a(G_MOVE, "zoomMax", "Furthest towards you", "Limit for zoom and knock, as a fraction of digit size", 0.1f, 3, 0.05f, 1.2f, ""),
            a(G_MOVE, "squashMax", "Most squash / stretch", "Jelly mode limit", 0.05f, 0.9f, 0.05f, 0.45f, ""),
            a(G_GLOW, "glowMid", "Glow from mids", "The rest comes from the treble", 0, 100, 1, 60, "%"),
            a(G_GLOW, "glowRise", "Glow rise speed", "Per frame at 30 fps. 1 = instant", 0.01f, 1, 0.01f, 0.75f, ""),
            a(G_GLOW, "glowFall", "Glow fall speed", null, 0.01f, 1, 0.01f, 0.18f, ""),
            a(G_MOVE, "autoEvery", "Automatic: change mode every", "Automatic movement mode only. Always changes on a hit", 3, 300, 1, 30, "s"),
            a(G_MOVE, "fps", "Frame rate while music plays", "Higher is smoother but uses more battery", 10, 60, 1, 30, "fps"),

            s(G_PM, "pmRise", "Short average: rate when louder", "projectM 0.2. Per frame at 30 fps; lower follows faster", 0, 0.99f, 0.01f, 0.2f, ""),
            s(G_PM, "pmFall", "Short average: rate when quieter", "projectM 0.5", 0, 0.99f, 0.01f, 0.5f, ""),
            s(G_PM, "pmLong", "Long average rate", "projectM 0.992 (~4 s). Higher = longer memory", 0.9f, 0.9999f, 0.0005f, 0.992f, ""),
            s(G_PM, "pmWarm", "Long average rate while warming up", "projectM 0.9", 0.5f, 0.999f, 0.005f, 0.9f, ""),
            s(G_PM, "pmWarmFrames", "Warm-up length", "projectM 50 frames", 0, 500, 1, 50, "frames"),
            s(G_PM, "kickScale", "Hit range", "How far above the start a hit reaches full strength", 0.05f, 3, 0.05f, 0.8f, ""),
            s(G_PM, "kickPow", "Hit contrast (power)", "2 = squared, as the LED project does", 0.5f, 4, 0.1f, 2, ""),
            s(G_PM, "kickMax", "Hit ceiling", null, 0.2f, 4, 0.1f, 1.5f, ""),

            s(G_GATE, "noiseCreep", "Noise floor creep", "How fast the remembered room noise rises again after a quiet moment", 0, 10, 0.01f, 0.87f, "%/s"),
            s(G_GATE, "gateMax", "Gate at sensitivity 1", "Music must be this many times the room noise", 1, 20, 0.1f, 6, "x"),
            s(G_GATE, "gateMin", "Gate at sensitivity 100", null, 1, 20, 0.1f, 1.5f, "x"),
            s(G_GATE, "quietHitDecay", "Hit fade per frame in silence", null, 0, 0.995f, 0.005f, 0.8f, ""),
            s(G_GATE, "quietSmDecay", "Glow fade per frame in silence", null, 0, 0.995f, 0.005f, 0.9f, ""),

            s(G_LED, "ledLo", "Lowest band", "LED project: 200 Hz", 20, 2000, 10, 200, "Hz"),
            s(G_LED, "ledHi", "Highest band", "LED project: 12 kHz (capped at half the sample rate)", 1000, 20000, 100, 10000, "Hz"),
            s(G_LED, "ledBands", "Number of bands", "LED project: 24. Split in thirds for bass / mid / treble", 3, 64, 1, 24, ""),
            s(G_LED, "ledGainRise", "Auto-gain rise", "LED project 0.99 (per frame at 60 fps)", 0.001f, 1, 0.001f, 0.99f, ""),
            s(G_LED, "ledGainFall", "Auto-gain fall", "LED project 0.01", 0.0001f, 1, 0.0001f, 0.01f, ""),
            s(G_LED, "ledSmRise", "Band smoothing rise", "LED project 0.99", 0.001f, 1, 0.001f, 0.99f, ""),
            s(G_LED, "ledSmFall", "Band smoothing fall", "LED project 0.5", 0.001f, 1, 0.001f, 0.5f, ""),
            s(G_LED, "ledBandRise", "Per-band gain rise", "LED project 0.99", 0.001f, 1, 0.001f, 0.99f, ""),
            s(G_LED, "ledBandFall", "Per-band gain fall", "LED project 0.001", 0.0001f, 1, 0.0001f, 0.001f, ""),
            s(G_LED, "ledPow", "Band power", "LED project 0.9", 0.1f, 3, 0.05f, 0.9f, ""),
            s(G_LED, "ledNoiseMul", "Never boost below noise x", "Ours: keeps auto-gain from blowing up room noise. 0 = off", 0, 20, 0.5f, 4, "x"),
            s(G_LED, "ledScale", "Output scale", null, 0.1f, 5, 0.1f, 1.5f, "x"),
            s(G_LED, "ledGlowRise", "Glow smoothing rise", null, 0.001f, 1, 0.001f, 0.2f, ""),
            s(G_LED, "ledGlowFall", "Glow smoothing fall", null, 0.001f, 1, 0.001f, 0.05f, ""),

            choice(G_CAP, "fft", "FFT size", "Bigger = finer bass detail but slower to react", 1, "256", "512", "1024", "2048"),
            choice(G_CAP, "hop", "New analysis every", "Fraction of the FFT size", 1, "1/4 FFT", "1/2 FFT", "Whole FFT"),
            choice(G_CAP, "rate", "Sample rate", "44.1 kHz lets treble reach 20 kHz, at more CPU", 3, "8000", "11025", "16000", "22050", "44100"),
            choice(G_CAP, "source", "Audio source", "Voice recognition skips the call-style processing. Plugging a TRRS lead into the headset jack switches any of these to it", 0,
                    "Voice recognition", "Microphone", "Camcorder", "Default"),
            choice(G_CAP, "window", "FFT window", null, 0, "Hann", "Hamming", "Blackman", "None"),
            choice(G_CAP, "phoneFx", "Phone's auto-gain / noise suppression", "Off is best for music", 0, "Off", "Leave as the phone sets it"),
            new P(ADV, G_NET, "net", "Sound from the PC over Wi-Fi",
                    "Listens on UDP port 46000 for PipeWire's RTP sink (mono, S16BE, 48 kHz). While it's arriving the "
                            + "microphone is not used; if it stops for 1.5 s the microphone takes over again",
                    0, 1, 1, 0, "", new String[]{"On (falls back to the mic)", "Off"}, true),
            new P(ADV, G_NET, "netRate", "Wi-Fi sound: analyse at",
                    "24 kHz matches the microphone settings (finer bass). 48 kHz uses the full spectrum up to 20 kHz",
                    0, 1, 1, 0, "", new String[]{"24 kHz", "48 kHz (full)"}, true),

            a(G_BEAT, "offMic", "Sync offset, microphone", "Move this much earlier than the beat was heard. Up if the digits move after the beat, down if before", 0, 500, 5, 150, "ms"),
            a(G_BEAT, "offNet", "Sync offset, Wi-Fi from the PC", "The same when the sound comes from the PC", 0, 500, 5, 60, "ms"),
            a(G_BEAT, "bpmMin", "Slowest tempo", null, 50, 140, 1, 70, "BPM"),
            a(G_BEAT, "bpmMax", "Fastest tempo", "200 covers drum and bass / jungle", 100, 240, 1, 200, "BPM"),
            a(G_BEAT, "bpmPref", "Preferred tempo", "When a song could be read as half or double speed, pick the one nearer this", 60, 200, 1, 125, "BPM"),
            a(G_BEAT, "lockConf", "Lock needs confidence", "Below this it reacts to hits instead. Lower locks sooner but may lock wrongly", 0, 1, 0.01f, 0.25f, ""),
            a(G_BEAT, "downbeat", "First beat of the bar hits harder", "Extra strength on beat 1 of each 4", 0, 200, 5, 50, "%"),
            a(G_BEAT, "bothExtra", "\"Both\": extra kick for hits over", "Between beats, a hit this many times the recent bass average still kicks", 1, 5, 0.05f, 2, "x"),
            a(G_BEAT, "onsetLo", "Beat band from", "Where the tracker listens for kicks", 20, 400, 5, 30, "Hz"),
            a(G_BEAT, "onsetHi", "Beat band up to", null, 100, 2000, 10, 300, "Hz"),
            a(G_BEAT, "onsetGap", "Shortest gap between onsets", "100 ms allows fast breakbeats", 40, 500, 5, 100, "ms"),

            s(G_BEAT2, "onsetK", "Onset threshold", "Standard deviations above the recent flux (minus sensitivity / 60)", 0, 5, 0.05f, 2.2f, ""),
            s(G_BEAT2, "onsetRatio", "Onset must also beat the mean by", null, 1, 3, 0.05f, 1.25f, "x"),
            s(G_BEAT2, "onsetLook", "Onset threshold looks back", null, 0.1f, 2, 0.05f, 0.5f, "s"),
            s(G_BEAT2, "tempoHist", "Tempo history", "Longer = steadier, slower to follow a new song", 3, 16, 0.5f, 8, "s"),
            s(G_BEAT2, "tempoEvery", "Re-check tempo every", null, 0.1f, 3, 0.1f, 0.5f, "s"),
            s(G_BEAT2, "halfW", "Bar test: half-bar weight", "A real 4/4 bar repeats at half and quarter length", 0, 2, 0.05f, 0.8f, ""),
            s(G_BEAT2, "quarterW", "Bar test: quarter-bar weight", null, 0, 2, 0.05f, 0.6f, ""),
            s(G_BEAT2, "priorW", "Preferred-tempo pull width", "In octaves squared. Smaller = stronger pull", 0.05f, 2, 0.05f, 0.5f, ""),
            s(G_BEAT2, "tempoHold", "Keep the tempo if the new one is within", null, 0, 20, 0.5f, 6, "%"),
            s(G_BEAT2, "tempoSmooth", "Tempo smoothing", "Share of the old tempo kept each check", 0, 0.95f, 0.05f, 0.7f, ""),
            s(G_BEAT2, "confSmooth", "Confidence smoothing", null, 0, 0.95f, 0.05f, 0.6f, ""),
    };

    static final int[] FFT_SIZES = {256, 512, 1024, 2048};
    static final int[] RATES = {8000, 11025, 16000, 22050, 44100};
    static final int[] SOURCES = {6 /*VOICE_RECOGNITION*/, 1 /*MIC*/, 5 /*CAMCORDER*/, 0 /*DEFAULT*/};

    private static final float[] V = new float[ALL.length];
    static { for (int i = 0; i < ALL.length; i++) V[i] = ALL[i].def; }

    static float v(int i) { return V[i]; }
    static int iv(int i) { return Math.round(V[i]); }

    static float clamp(P p, float x) {
        if (Float.isNaN(x)) return p.def;
        return Math.max(p.min, Math.min(p.max, x));
    }

    static void load(SharedPreferences sp) {
        for (int i = 0; i < ALL.length; i++) {
            try { V[i] = clamp(ALL[i], sp.getFloat("t_" + ALL[i].key, ALL[i].def)); } catch (Exception e) { V[i] = ALL[i].def; }
        }
    }

    static int index(String key) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i].key.equals(key)) return i;
        return -1;
    }

    /** Put back the defaults for one level (ADV or SUPER). */
    static void reset(SharedPreferences.Editor e, int level) {
        for (P p : ALL) if (p.level == level) e.remove("t_" + p.key);
    }

    /** The whole table for the web page. */
    static JSONArray table() throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < ALL.length; i++) {
            P p = ALL[i];
            JSONObject o = new JSONObject();
            o.put("k", p.key).put("lv", p.level).put("g", p.group).put("l", p.label)
                    .put("min", p.min).put("max", p.max).put("st", p.step).put("d", p.def).put("u", p.unit);
            if (p.help != null) o.put("h", p.help);
            if (p.opts != null) o.put("o", new JSONArray(java.util.Arrays.asList(p.opts)));
            a.put(o);
        }
        return a;
    }

    /** Current values only, keyed by name (small enough for every state poll). */
    static JSONObject values() throws Exception {
        JSONObject o = new JSONObject();
        for (int i = 0; i < ALL.length; i++) o.put(ALL[i].key, (double) V[i]);
        return o;
    }

    /** Text for a value: as many decimals as the step needs. */
    static String fmt(P p, float x) {
        if (p.opts != null) return p.opts[Math.max(0, Math.min(p.opts.length - 1, Math.round(x)))];
        int dec = p.step >= 1 ? 0 : p.step >= 0.1f ? 1 : p.step >= 0.01f ? 2 : p.step >= 0.001f ? 3 : 4;
        String n = String.format(java.util.Locale.US, "%." + dec + "f", x);
        return p.unit.length() == 0 ? n : n + " " + p.unit;
    }
}
