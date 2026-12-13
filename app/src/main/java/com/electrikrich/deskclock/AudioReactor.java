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
    private static final int N = 1024;                 // FFT size: ~46 ms window, ~21.5 Hz per bin
    private static final int HOP = 512;                // new analysis every ~23 ms (windows overlap by half)

    static volatile float bass, mid, high;             // smoothed levels 0..1
    static volatile boolean bassHit;                   // set on a bass kick, cleared by the clock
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
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, HOP * 2 * 2));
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

                float b = band(re, im, 40, 160);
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

                // kick: bass jumps well above its running average
                if (b > avgB * 1.6f && nb > 0.45f) bassHit = true;
                avgB = avgB * 0.95f + b * 0.05f;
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
            if ("Listening".equals(status)) status = "Off";
        }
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
