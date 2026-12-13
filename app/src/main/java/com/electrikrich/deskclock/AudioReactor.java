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

    // projectM-style values (1.0 = average, >1 louder than usual)
    static volatile float bass = 1f, mid = 1f, treb = 1f;            // this moment
    static volatile float bassAtt = 1f, midAtt = 1f, trebAtt = 1f;   // smoothed
    static volatile boolean music;                                    // clearly above the room's noise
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
        bass = mid = treb = bassAtt = midAtt = trebAtt = 1f;
        music = false;
    }

    static void setSensitivity(int s) { sensitivity = s; }

    /** Meter value 0..100 for a relative level (1.0 = 40%, 2.0 = 100%). */
    static int meter(float rel) {
        return Math.max(0, Math.min(100, Math.round((rel - 0.4f) / 1.5f * 100f)));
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

                music = on;
                if (on) {
                    bass = b.rel; mid = m.rel; treb = t.rel;
                    bassAtt = b.att; midAtt = m.att; trebAtt = t.att;
                } else {
                    // silence or just the fan: glide back to "nothing happening"
                    bass += (1f - bass) * 0.2f; mid += (1f - mid) * 0.2f; treb += (1f - treb) * 0.2f;
                    bassAtt += (1f - bassAtt) * 0.1f; midAtt += (1f - midAtt) * 0.1f; trebAtt += (1f - trebAtt) * 0.1f;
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
