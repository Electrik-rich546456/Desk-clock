package com.electrikrich.deskclock;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

/**
 * Listens through the microphone and measures bass, mids and treble the way projectM / Milkdrop do
 * (projectM src/libprojectM/Audio/Loudness.cpp):
 *
 *   relative = this moment's loudness / that band's long-term average (~4 s)
 *   att      = a smoothed version (fast rise, slower fall) / the same long-term average
 *
 * Both hover around 1.0: below ~0.7 is quiet, above ~1.3 is a hit. Because each band is compared
 * with its own recent average, loud and quiet music both move the clock the same amount.
 *
 * Also from scottlawsonbc/audio-reactive-led-strip: the clock squares these for contrast and
 * smooths them with a fast-rise / slow-fall filter (its ExpFilter) so movement looks musical.
 *
 * Added for a microphone (projectM gets clean audio straight from the player): a per-band
 * background-noise level, so a fan or a quiet room reads as silence (1.0 = no movement) rather
 * than being scaled up into "music".
 *
 * Nothing is recorded or sent anywhere: each block of sound is analysed and thrown away.
 */
final class AudioReactor {

    private static final int RATE = 22050;
    private static final int N = 512;                  // FFT size: ~23 ms window
    private static final int HOP = 256;                // new values every ~11.6 ms

    /** 0 = projectM / Milkdrop, 1 = scottlawsonbc/audio-reactive-led-strip, 2 = mix (projectM hits, LED-strip glow). */
    static volatile int method = 0;

    // What the clock uses, the same for both methods: 0 = nothing, ~1 = strong, up to ~2 = very strong
    static volatile float hitBass, hitMid, hitTreb;          // this moment (digits move with these)
    static volatile float smBass, smMid, smTreb;             // smoothed (swell and background glow)
    static volatile boolean music;                           // clearly above the room's noise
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
        reset();
        status = "Off";
    }

    private static void reset() {
        hitBass = hitMid = hitTreb = smBass = smMid = smTreb = 0f;
        music = false;
    }

    static void setSensitivity(int s) { sensitivity = s; }

    /** Meter value 0..100 for a level (1.5 and above = full). */
    static int meter(float v) {
        return Math.max(0, Math.min(100, Math.round(v / 1.5f * 100f)));
    }

    /** projectM level (1.0 = usual) -> how far above usual, squared for contrast. */
    static float kick(float rel, float from) {
        float v = Math.max(0f, Math.min(1.5f, (rel - from) / 0.8f));
        return v * v;
    }

    /** Exponential smoothing with separate rise and fall rates (audio-reactive-led-strip's ExpFilter). */
    private static float exp(float cur, float v, float rise, float fall) {
        float a = v > cur ? rise : fall;
        return a * v + (1f - a) * cur;
    }

    /** That project's per-frame rates are for 60 fps; convert to our step rate. */
    private static float at60(float alpha, float dt) {
        return 1f - (float) Math.pow(1f - alpha, dt * 60f);
    }

    /** One band, worked out exactly like projectM's Loudness class. */
    private static final class Band {
        float current, average, longAverage, rel = 1f, att = 1f, noise = -1f;
        int frames;

        void update(float value, float dt) {
            current = value;
            float rate = perStep(current > average ? 0.2f : 0.5f, dt);
            average = average * rate + current * (1f - rate);
            rate = perStep(frames < 50 ? 0.9f : 0.992f, dt);
            longAverage = longAverage * rate + current * (1f - rate);
            frames++;
            rel = Math.abs(longAverage) < 1e-9f ? 1f : current / longAverage;
            att = Math.abs(longAverage) < 1e-9f ? 1f : average / longAverage;
            // background noise: drops to a quieter level at once, creeps up slowly (~doubles in 80 s)
            noise = (noise < 0 || value < noise) ? value : noise * (1f + 0.0087f * dt);
        }

        /** projectM's rates are per frame at 30 fps; convert to our step length. */
        private static float perStep(float rate, float dt) {
            return (float) Math.pow(Math.pow(rate, 30.0), dt);
        }
    }

    private static void loop() {
        AudioRecord rec = null;
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            // VOICE_RECOGNITION skips the call-style auto-volume and noise reduction of the MIC source.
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
            String fx = disableEffects(rec.getAudioSessionId());
            rec.startRecording();
            status = "Listening" + fx;

            short[] pcm = new short[N];        // sliding window: newest HOP samples at the end
            short[] hop = new short[HOP];
            float[] re = new float[N], im = new float[N], win = new float[N];
            for (int i = 0; i < N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (N - 1)));  // Hann
            final float dt = HOP / (float) RATE;
            Band b = new Band(), m = new Band(), t = new Band();
            int quietSteps = 0;

            // audio-reactive-led-strip: 24 log-spaced bands, 200 Hz - 10 kHz (it uses a mel filterbank,
            // 200 Hz - 12 kHz; 10 kHz is near the top our 22 kHz sample rate can give)
            final int NB = 24;
            int[] bandLo = new int[NB], bandHi = new int[NB];
            for (int i = 0; i < NB; i++) {
                double f0 = 200 * Math.pow(10000.0 / 200, i / (double) NB), f1 = 200 * Math.pow(10000.0 / 200, (i + 1) / (double) NB);
                bandLo[i] = (int) Math.round(f0 * N / RATE);
                bandHi[i] = Math.max(bandLo[i], (int) Math.round(f1 * N / RATE) - 1);
            }
            float[] mel = new float[NB], melSm = new float[NB], bandGain = new float[NB];
            java.util.Arrays.fill(bandGain, 1e-12f);
            float melGain = 1e-6f, melNoise = -1f;
            float sB = 0f, sM = 0f, sT = 0f;               // slower smoothing for swell / glow (LED method)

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

                // Band sums (projectM sums spectrum bins). "Bass" starts at 80 Hz: like
                // audio-reactive-led-strip (which ignores <200 Hz for microphones), a phone mic hears
                // little below that, but it does hear the punch of a kick drum up to ~400 Hz.
                b.update(sum(re, im, 80, 400), dt);
                m.update(sum(re, im, 400, 2500), dt);
                t.update(sum(re, im, 2500, 8000), dt);

                // Music present? At least one band clearly above its own background noise.
                // Sensitivity 1..100 sets how far above (6x .. 1.5x).
                float margin = 6f - sensitivity * 0.045f;
                boolean loud = b.current > b.noise * margin || m.current > m.noise * margin || t.current > t.noise * margin;
                quietSteps = loud ? 0 : quietSteps + 1;
                boolean on = quietSteps < 40;   // hold ~0.5 s so gaps between notes don't flicker

                // ---- audio-reactive-led-strip pipeline (always run, so switching is instant) ----
                for (int i = 0; i < NB; i++) {
                    double sum = 0;
                    for (int k = bandLo[i]; k <= bandHi[i]; k++) sum += Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                    float v = (float) sum;
                    mel[i] = v * v;                                    // mel = mel**2
                }
                // gain = ExpFilter(alpha_decay=0.01, alpha_rise=0.99) on the max of the (lightly blurred) bands
                float peak = 0f;
                for (int i = 0; i < NB; i++) {
                    float g = 0.5f * mel[i] + 0.25f * mel[Math.max(0, i - 1)] + 0.25f * mel[Math.min(NB - 1, i + 1)];
                    if (g > peak) peak = g;
                }
                melNoise = (melNoise < 0 || peak < melNoise) ? peak : melNoise * (1f + 0.0087f * dt);
                melGain = exp(melGain, peak, at60(0.99f, dt), at60(0.01f, dt));
                float gainRef = Math.max(melGain, 4f * melNoise + 1e-12f);    // ours: never boost the room noise
                float lb = 0f, lm = 0f, lt = 0f;
                for (int i = 0; i < NB; i++) {
                    // mel_smoothing = ExpFilter(alpha_decay=0.5, alpha_rise=0.99)
                    melSm[i] = exp(melSm[i], mel[i] / gainRef, at60(0.99f, dt), at60(0.5f, dt));
                    // visualize_energy: gain = ExpFilter(alpha_decay=0.001, alpha_rise=0.99) per band, y /= gain
                    bandGain[i] = exp(bandGain[i], melSm[i], at60(0.99f, dt), at60(0.001f, dt));
                    float y = (float) Math.pow(melSm[i] / Math.max(bandGain[i], 1e-12f), 0.9);   // y**0.9
                    if (i < NB / 3) lb += y; else if (i < 2 * NB / 3) lm += y; else lt += y;
                }
                lb /= NB / 3f; lm /= NB / 3f; lt /= NB / 3f;
                sB = exp(sB, lb, at60(0.2f, dt), at60(0.05f, dt));
                sM = exp(sM, lm, at60(0.2f, dt), at60(0.05f, dt));
                sT = exp(sT, lt, at60(0.2f, dt), at60(0.05f, dt));

                music = on;
                if (on) {
                    // digits move with the "hit" levels: projectM's punchy hits, or the LED strip's energy
                    if (method == 1) {
                        hitBass = 1.5f * lb; hitMid = 1.5f * lm; hitTreb = 1.5f * lt;
                    } else {
                        hitBass = kick(b.rel, 1.05f); hitMid = kick(m.rel, 1.05f); hitTreb = kick(t.rel, 1.05f);
                    }
                    // swell and background glow follow the "smoothed" levels: projectM's, or the LED strip's
                    // (method 2 = mix: projectM hits on the digits, the LED strip's calm energy for the glow)
                    if (method == 0) {
                        smBass = kick(b.att, 0.95f); smMid = kick(m.att, 0.95f); smTreb = kick(t.att, 0.95f);
                    } else {
                        smBass = 1.5f * sB; smMid = 1.5f * sM; smTreb = 1.5f * sT;
                    }
                } else {
                    // silence or just the fan: glide back to "nothing happening"
                    hitBass *= 0.8f; hitMid *= 0.8f; hitTreb *= 0.8f;
                    smBass *= 0.9f; smMid *= 0.9f; smTreb *= 0.9f;
                }
            }
        } catch (Throwable e) {
            status = "Microphone error: " + e.getClass().getSimpleName();
        } finally {
            releaseEffects();
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) { }
                rec.release();
            }
            running = false;
            reset();
            if (status.startsWith("Listening")) status = "Off";
        }
    }

    // ------------------------------------------------------------------ phone audio effects

    private static android.media.audiofx.AudioEffect agc, ns, aec;

    /** Switch off the phone's own auto-gain, noise suppression and echo cancelling for our input. */
    private static String disableEffects(int session) {
        StringBuilder r = new StringBuilder();
        try {
            if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
                agc = android.media.audiofx.AutomaticGainControl.create(session);
                if (agc != null) { agc.setEnabled(false); r.append(", phone auto-gain off"); }
            }
        } catch (Throwable ignored) { }
        try {
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                ns = android.media.audiofx.NoiseSuppressor.create(session);
                if (ns != null) ns.setEnabled(false);
            }
        } catch (Throwable ignored) { }
        try {
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                aec = android.media.audiofx.AcousticEchoCanceler.create(session);
                if (aec != null) aec.setEnabled(false);
            }
        } catch (Throwable ignored) { }
        return r.toString();
    }

    private static void releaseEffects() {
        for (android.media.audiofx.AudioEffect e : new android.media.audiofx.AudioEffect[]{agc, ns, aec}) {
            try { if (e != null) e.release(); } catch (Throwable ignored) { }
        }
        agc = ns = aec = null;
    }

    // ------------------------------------------------------------------ maths

    /** Sum of spectrum magnitudes between lo and hi Hz. */
    private static float sum(float[] re, float[] im, int lo, int hi) {
        int a = Math.max(1, lo * N / RATE), z = Math.min(N / 2 - 1, hi * N / RATE);
        double s = 0;
        for (int k = a; k <= z; k++) s += Math.sqrt(re[k] * re[k] + im[k] * im[k]);
        return (float) s;
    }

    /** In-place radix-2 FFT. */
    private static void fft(float[] re, float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float x = re[i]; re[i] = re[j]; re[j] = x;
                x = im[i]; im[i] = im[j]; im[j] = x;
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
                    float x = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = x;
                }
            }
        }
    }
}
