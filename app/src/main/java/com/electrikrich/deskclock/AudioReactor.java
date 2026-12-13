package com.electrikrich.deskclock;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

/**
 * Listens through the microphone and works out how loud the bass, mids and highs are, 0..1.
 * Nothing is recorded or sent anywhere: each ~46 ms block of sound is analysed and thrown away.
 *
 * Automatic gain: each band is compared with its own recent peak, so quiet and loud music both
 * move the clock. "sensitivity" (1..100) scales the result.
 */
final class AudioReactor {

    private static final int RATE = 22050;
    private static final int N = 512;                  // FFT size: ~23 ms window, ~43 Hz per bin
    private static final int HOP = 256;                // new analysis every ~11.6 ms (fast enough for DnB/jungle)
    private static final int BPM_MIN = 70, BPM_MAX = 200;

    static volatile float bass, mid, high;             // smoothed levels 0..1
    static volatile boolean bassHit;                   // set on each detected beat (onset), cleared by the clock

    // Tempo lock: the clock predicts beats from these, so bounces can land on time despite the delay.
    static volatile long beatAnchor;                   // uptime (ms) when a beat was heard
    static volatile float beatPeriod;                  // ms between beats, 0 = no lock yet
    static volatile float beatConf;                    // 0..1, how steady the tempo looks
    static volatile int bpm;
    static volatile String status = "Off";

    private static Thread thread;
    private static volatile boolean running;
    private static volatile int sensitivity = 50;

    private AudioReactor() { }

    static synchronized void start(int sens) {
        sensitivity = sens;
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "audio");
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.start();
    }

    static synchronized void stop() {
        running = false;
        bass = mid = high = 0f;
        status = "Off";
    }

    static void setSensitivity(int s) { sensitivity = s; }

    private static void loop() {
        AudioRecord rec = null;
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            // Smallest buffer the phone allows: less sound waiting in the queue = less delay.
            // VOICE_RECOGNITION skips the auto-volume and noise reduction that the normal MIC
            // source applies for phone calls, so the level follows the music more faithfully.
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, HOP * 2 * 2));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, HOP * 2 * 2));
            }
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                status = "Microphone not available";
                running = false;
                return;
            }
            rec.startRecording();
            status = "Listening";

            short[] pcm = new short[N];      // sliding window: newest HOP samples at the end
            short[] hop = new short[HOP];
            float[] re = new float[N], im = new float[N], win = new float[N];
            for (int i = 0; i < N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (N - 1)));  // Hann

            float pkB = 1e-3f, pkM = 1e-3f, pkH = 1e-3f;   // recent peaks (auto gain)
            float avgB = 0f;                               // slow bass average, for kick detection
            float sB = 0f, sM = 0f, sH = 0f;               // smoothed outputs
            float floor = 1f;                              // background noise level

            // beat detection: spectral flux in the low end the mic can actually hear (30-300 Hz)
            final int k0 = Math.max(1, 30 * N / RATE), k1 = 300 * N / RATE;
            float[] prevMag = new float[k1 + 1];
            final float hopMs = HOP * 1000f / RATE;        // ~23.2 ms per step
            final int ENV = 690;                            // ~8 s of onset history for tempo
            float[] env = new float[ENV];
            int envCount = 0;
            long lastOnset = 0;

            while (running) {
                int got = 0;
                while (got < HOP && running) {
                    int n = rec.read(hop, got, HOP - got);
                    if (n <= 0) break;
                    got += n;
                }
                if (got < HOP) continue;
                System.arraycopy(pcm, HOP, pcm, 0, N - HOP);
                System.arraycopy(hop, 0, pcm, N - HOP, HOP);

                for (int i = 0; i < N; i++) { re[i] = pcm[i] / 32768f * win[i]; im[i] = 0f; }
                fft(re, im);

                long stamp = android.os.SystemClock.uptimeMillis();
                float b = band(re, im, 60, 250);
                float m = band(re, im, 160, 2000);
                float h = band(re, im, 2000, 8000);

                // auto gain: peaks fall slowly (~4 s), rise instantly
                pkB = Math.max(b, pkB * 0.9925f); pkB = Math.max(pkB, 1e-4f);
                pkM = Math.max(m, pkM * 0.9925f); pkM = Math.max(pkM, 1e-4f);
                pkH = Math.max(h, pkH * 0.9925f); pkH = Math.max(pkH, 1e-4f);

                float gain = 0.5f + sensitivity / 50f;        // 1..100 -> 0.52..2.5
                float nb = clamp01(b / pkB * gain - 0.25f);
                float nm = clamp01(m / pkM * gain - 0.25f);
                float nh = clamp01(h / pkH * gain - 0.25f);

                // silence gate: learn the room's background noise level (follows it down fast,
                // up slowly) and ignore anything that isn't clearly louder than that
                float total = b + m + h;
                floor = total < floor ? total : floor * 1.00015f;   // rises ~2x in 2 minutes
                if (total < floor * 2f) { nb = nm = nh = 0f; }

                // fast attack, slower release
                sB = nb > sB ? nb : sB * 0.89f + nb * 0.11f;
                sM = nm > sM ? sM * 0.25f + nm * 0.75f : sM * 0.92f + nm * 0.08f;
                sH = nh > sH ? sH * 0.25f + nh * 0.75f : sH * 0.92f + nh * 0.08f;
                bass = sB; mid = sM; high = sH;

                // ---- beat detection (spectral flux) ----
                float flux = 0f;
                for (int k = k0; k <= k1; k++) {
                    float mag = (float) Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                    float d = mag - prevMag[k];
                    if (d > 0) flux += d;
                    prevMag[k] = mag;
                }
                if (total < floor * 2f) flux = 0f;
                // adaptive threshold from the last ~0.5 s
                float mean = 0f, sq = 0f;
                int look = Math.min(43, envCount);               // ~0.5 s
                for (int j = 1; j <= look; j++) {
                    float v = env[(envCount - j + ENV * 4) % ENV];
                    mean += v; sq += v * v;
                }
                if (look > 0) { mean /= look; sq = sq / look - mean * mean; }
                float sd = (float) Math.sqrt(Math.max(0f, sq));
                float sensK = 2.2f - sensitivity / 60f;          // higher sensitivity = lower threshold
                if (look >= 8 && flux > mean + sensK * sd && flux > mean * 1.25f && flux > 1e-4f
                        && stamp - lastOnset > 100) {                // allows fast breakbeat hits
                    lastOnset = stamp;
                    bassHit = true;
                }
                env[envCount % ENV] = flux;
                envCount++;
                avgB = avgB * 0.95f + b * 0.05f;

                // ---- tempo: every ~0.5 s, from the last ~6 s of onsets ----
                if (envCount >= ENV && envCount % 43 == 0) tempo(env, envCount, hopMs, stamp);
            }
        } catch (Throwable t) {
            status = "Microphone error: " + t.getClass().getSimpleName();
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) { }
                rec.release();
            }
            running = false;
            bass = mid = high = 0f;
            beatPeriod = 0f; beatConf = 0f; bpm = 0;
            if ("Listening".equals(status)) status = "Off";
        }
    }

    /** Autocorrelation of the onset strength gives the beat period; a comb search gives the phase. */
    private static void tempo(float[] ring, int count, float hopMs, long stamp) {
        int n = ring.length;
        float[] x = new float[n];
        float mean = 0f;
        for (int i = 0; i < n; i++) { x[i] = ring[(count - n + i) % n]; mean += x[i]; }
        mean /= n;
        float ac0 = 0f;
        for (int i = 0; i < n; i++) { x[i] -= mean; ac0 += x[i] * x[i]; }
        if (ac0 <= 1e-9f) { beatConf = 0f; return; }

        int lMin = (int) Math.floor(60000f / BPM_MAX / hopMs), lMax = (int) Math.ceil(60000f / BPM_MIN / hopMs);
        // Step 1 - the bar: the whole groove repeats every 4 beats, and unlike single beats that's
        // never ambiguous (DnB's two-step kick repeats every 1.5 beats, which fools beat-level guesses).
        int pMin = 4 * lMin, pMax = Math.min(n - n / 4, 8 * lMax);   // one bar up to two slow bars
        float[] ac = new float[pMax + 2];
        for (int L = 1; L <= pMax + 1; L++) {
            float s = 0f;
            for (int i = L; i < n; i++) s += x[i] * x[i - L];
            ac[L] = Math.max(0f, s / (n - L));               // per-pair average, so long lags aren't penalised
        }
        // A real 4/4 bar also repeats cleanly at a half and a quarter of its length; a 3-beat or
        // 1.5-beat "repeat" doesn't. Score each candidate on all three.
        int bar = -1;
        float bestBar = 0f;
        for (int L = pMin; L <= pMax; L++) {
            if (ac[L] < ac[L - 1] || ac[L] < ac[L + 1]) continue;   // local peaks only
            float sc = ac[L] + 0.8f * at(ac, L / 2f) + 0.6f * at(ac, L / 4f);
            if (sc > bestBar * 1.02f) { bestBar = sc; bar = L; }    // ties go to the shorter bar
        }
        if (bar < 0 || bestBar <= 0f) { beatConf = 0f; return; }

        // Step 2 - the beat: split the bar in 2, 4, 8 or 16, picking the tempo nearest ~125 BPM.
        float beatLag = -1f, bestPrior = -1f;
        for (int k : new int[]{2, 4, 8, 16}) {
            float l = bar / (float) k;
            float bpmK = 60000f / (l * hopMs);
            if (bpmK < BPM_MIN || bpmK > BPM_MAX) continue;
            double oct = Math.log(bpmK / 125.0) / Math.log(2);
            float prior = (float) Math.exp(-0.5 * oct * oct / 0.5);
            if (prior > bestPrior) { bestPrior = prior; beatLag = l; }
        }
        if (beatLag < 0) { beatConf = 0f; return; }
        // fine-tune the bar length (sub-step) and derive the beat from it
        float a = ac[bar - 1], b = ac[bar], c = ac[bar + 1];
        float den = a - 2 * b + c;
        float frac = Math.abs(den) > 1e-12f ? 0.5f * (a - c) / den : 0f;
        float barLag = bar + Math.max(-0.5f, Math.min(0.5f, frac));
        float lag = beatLag * (barLag / bar);
        int best = Math.max(1, Math.round(lag));
        float conf = Math.max(0f, Math.min(1f, b / (ac0 / n)));

        // phase: which offset lines a comb of beats up with the most onset energy
        int L = best, bestO = 0;
        float bestS = -1f;
        for (int o = 0; o < L; o++) {
            float s = 0f;
            for (float p = n - 1 - o; p >= 0; p -= lag) s += x[Math.round(p)] + mean;
            if (s > bestS) { bestS = s; bestO = o; }
        }
        float period = lag * hopMs;
        float old = beatPeriod;
        if (old > 0 && Math.abs(period - old) / old < 0.06f) period = old * 0.7f + period * 0.3f;   // steady
        beatPeriod = period;
        beatAnchor = stamp - Math.round(bestO * hopMs);
        beatConf = beatConf * 0.6f + conf * 0.4f;
        bpm = Math.round(60000f / period);
    }

    /** Autocorrelation value at a fractional lag (linear interpolation). */
    private static float at(float[] ac, float lag) {
        int i = (int) lag;
        if (i < 1 || i + 1 >= ac.length) return 0f;
        float f = lag - i;
        return ac[i] * (1 - f) + ac[i + 1] * f;
    }

    private static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }

    /** Average magnitude of the bins between lo and hi Hz. */
    private static float band(float[] re, float[] im, int lo, int hi) {
        int a = Math.max(1, lo * N / RATE), z = Math.min(N / 2 - 1, hi * N / RATE);
        double sum = 0;
        for (int k = a; k <= z; k++) sum += Math.sqrt(re[k] * re[k] + im[k] * im[k]);
        return (float) (sum / (z - a + 1));
    }

    /** In-place radix-2 FFT. */
    private static void fft(float[] re, float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            float wr = (float) Math.cos(ang), wi = (float) Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                float cr = 1f, ci = 0f;
                for (int k = 0; k < len / 2; k++) {
                    int p = i + k, q = p + len / 2;
                    float xr = re[q] * cr - im[q] * ci;
                    float xi = re[q] * ci + im[q] * cr;
                    re[q] = re[p] - xr; im[q] = im[p] - xi;
                    re[p] += xr; im[p] += xi;
                    float t = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = t;
                }
            }
        }
    }
}
