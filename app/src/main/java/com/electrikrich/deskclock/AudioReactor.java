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

    /** 0 = projectM / Milkdrop, 1 = scottlawsonbc/audio-reactive-led-strip, 2 = mix (projectM hits, LED-strip glow). */
    static volatile int method = 0;

    // What the clock uses, the same for both methods: 0 = nothing, ~1 = strong, up to ~2 = very strong
    static volatile float hitBass, hitMid, hitTreb;          // this moment (digits move with these)
    static volatile float smBass, smMid, smTreb;             // smoothed (swell and background glow)
    static volatile boolean music;                           // clearly above the room's noise
    static volatile String status = "Off";
    /** A lead with a microphone contact is in the headset jack, so sound comes from there. */
    static volatile boolean jack;

    private static Thread thread;
    private static volatile boolean running;
    private static volatile int sensitivity = 50;
    private static android.content.Context app;

    private AudioReactor() { }

    static synchronized void start(android.content.Context c, int sens) {
        sensitivity = sens;
        app = c.getApplicationContext();
        if (running) return;
        running = true;
        startNet();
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

    /** projectM level (1.0 = usual) -> how far above usual, raised to a power for contrast. */
    static float kick(float rel, float from) {
        float v = Math.max(0f, Math.min(Tune.v(Tune.KICK_MAX), (rel - from) / Tune.v(Tune.KICK_SCALE)));
        float pw = Tune.v(Tune.KICK_POW);
        return pw == 2f ? v * v : (float) Math.pow(v, pw);
    }

    /** Exponential smoothing with separate rise and fall rates (audio-reactive-led-strip's ExpFilter). */
    private static float exp(float cur, float v, float rise, float fall) {
        float a = v > cur ? rise : fall;
        return a * v + (1f - a) * cur;
    }

    /** That project's per-frame rates are for 60 fps; convert to our step rate. */
    private static float at60(float alpha, float dt) {
        return 1f - (float) Math.pow(1f - Math.min(0.99999f, alpha), dt * 60f);
    }

    /** One band, worked out exactly like projectM's Loudness class (rates adjustable). */
    private static final class Band {
        float current, average, longAverage, rel = 1f, att = 1f, noise = -1f;
        int frames;

        void update(float value, float dt) {
            current = value;
            float rate = perStep(current > average ? Tune.v(Tune.PM_RISE) : Tune.v(Tune.PM_FALL), dt);
            average = average * rate + current * (1f - rate);
            rate = perStep(frames < Tune.iv(Tune.PM_WARM_FRAMES) ? Tune.v(Tune.PM_WARM) : Tune.v(Tune.PM_LONG), dt);
            longAverage = longAverage * rate + current * (1f - rate);
            frames++;
            rel = Math.abs(longAverage) < 1e-9f ? 1f : current / longAverage;
            att = Math.abs(longAverage) < 1e-9f ? 1f : average / longAverage;
            // background noise: drops to a quieter level at once, creeps up slowly (default ~doubles in 80 s)
            noise = (noise < 0 || value < noise) ? value : noise * (1f + Tune.v(Tune.NOISE_CREEP) / 100f * dt);
        }

        /** projectM's rates are per frame at 30 fps; convert to our step length. */
        private static float perStep(float rate, float dt) {
            return (float) Math.pow(Math.pow(rate, 30.0), dt);
        }
    }

    private static void loop() {
        try {
            while (running) {
                String err = capture();
                if (err != null) { status = err; break; }
            }
        } catch (Throwable e) {
            status = "Microphone error: " + e.getClass().getSimpleName();
        } finally {
            running = false;
            reset();
            if (status.startsWith("Listening")) status = "Off";
        }
    }

    /** Is a lead with a microphone contact in the headset jack? (sticky broadcast, no receiver kept) */
    private static boolean jackMic() {
        try {
            android.content.Intent i = app.registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_HEADSET_PLUG));
            return i != null && i.getIntExtra("state", 0) == 1 && i.getIntExtra("microphone", 0) == 1;
        } catch (Throwable e) {
            return false;
        }
    }

    /** The capture settings that need the microphone reopened. */
    private static String captureKey() {
        return Tune.iv(Tune.FFT) + "," + Tune.iv(Tune.HOP) + "," + Tune.iv(Tune.RATE) + "," + Tune.iv(Tune.SOURCE)
                + "," + Tune.iv(Tune.WINDOW) + "," + Tune.iv(Tune.PHONE_FX) + "," + jack
                + "," + netFresh() + "," + Tune.iv(Tune.NET_RATE);
    }

    /**
     * Opens the microphone with the current capture settings and analyses until it stops or a
     * capture setting changes. Returns null to be called again, or a status message to give up.
     */
    private static String capture() {
        AudioRecord rec = null;
        try {
            jack = jackMic();
            final String key = captureKey();
            final int N = Tune.FFT_SIZES[Math.max(0, Math.min(3, Tune.iv(Tune.FFT)))];
            final int HOP = Tune.iv(Tune.HOP) == 0 ? N / 4 : Tune.iv(Tune.HOP) == 2 ? N : N / 2;
            final boolean net = netFresh();
            final int half = Tune.iv(Tune.NET_RATE) == 0 ? 2 : 1;          // Wi-Fi: 48 kHz in, optionally halved
            final int RATE = net ? NET_RATE_IN / half : Tune.RATES[Math.max(0, Math.min(4, Tune.iv(Tune.RATE)))];
            final int src = Tune.SOURCES[Math.max(0, Math.min(3, Tune.iv(Tune.SOURCE)))];
            long netPos = 0;
            float carry = 0f;
            String base = "Listening";
            int inPeak = 0;                       // loudest sample this second, for the "input" level
            if (net) {
                netPos = netTotal;
                status = "Listening (Wi-Fi from the PC, " + (RATE / 1000) + " kHz)";
                base = status;
            } else {

                int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) return "This phone can't record at " + RATE + " Hz - pick another sample rate";
                int buf = Math.max(min, HOP * 2 * 2);
                rec = new AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    rec.release();
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, buf);
                }
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    rec.release();
                    rec = null;
                    return "Microphone not available";
                }
                String fx = Tune.iv(Tune.PHONE_FX) == 0 ? disableEffects(rec.getAudioSessionId()) : ", phone processing left on";
                rec.startRecording();
                status = "Listening" + (jack ? " (headset jack)" : " (phone mic)") + fx;
                base = status;

            }
            short[] pcm = new short[N];        // sliding window: newest HOP samples at the end
            short[] hop = new short[HOP];
            float[] re = new float[N], im = new float[N], win = new float[N];
            int wt = Tune.iv(Tune.WINDOW);
            for (int i = 0; i < N; i++) {
                double x = 2 * Math.PI * i / (N - 1);
                win[i] = (float) (wt == 0 ? 0.5 - 0.5 * Math.cos(x)                                  // Hann
                        : wt == 1 ? 0.54 - 0.46 * Math.cos(x)                                         // Hamming
                        : wt == 2 ? 0.42 - 0.5 * Math.cos(x) + 0.08 * Math.cos(2 * x)                 // Blackman
                        : 1.0);
            }
            final float dt = HOP / (float) RATE;
            final float nyq = RATE / 2f;
            Band b = new Band(), m = new Band(), t = new Band();
            float quietFor = 0f;
            long nextCheck = android.os.SystemClock.uptimeMillis() + 1000;

            // audio-reactive-led-strip: log-spaced bands (it uses a mel filterbank, 200 Hz - 12 kHz)
            String ledKey = "";
            int NB = 0;
            int[] bandLo = null, bandHi = null;
            float[] mel = null, melSm = null, bandGain = null;
            float melGain = 1e-6f, melNoise = -1f;
            float sB = 0f, sM = 0f, sT = 0f;               // slower smoothing for swell / glow (LED method)

            while (running) {
                // a capture setting changed, or a lead went in / came out of the jack: reopen
                long now = android.os.SystemClock.uptimeMillis();
                if (now >= nextCheck) {
                    nextCheck = now + 1000;
                    // show how loud the incoming sound is, so a silent feed is obvious
                    String lvl = inPeak == 0 ? "silent" : String.format(java.util.Locale.UK, "%.0f dB", 20 * Math.log10(inPeak / 32768.0));
                    status = base + " - input " + lvl;
                    inPeak = 0;
                    jack = jackMic();
                    if (!captureKey().equals(key)) return null;
                }

                if (net) {
                    // samples from the PC: wait for enough, halve the rate if asked (1-2-1 low-pass first)
                    long need = (long) HOP * half;
                    synchronized (NET_LOCK) {
                        long waitUntil = android.os.SystemClock.uptimeMillis() + 300;
                        while (running && netTotal - netPos < need && android.os.SystemClock.uptimeMillis() < waitUntil) {
                            try { NET_LOCK.wait(100); } catch (InterruptedException ie) { return null; }
                        }
                        if (netTotal - netPos < need) {
                            if (!netFresh()) return null;          // the PC stopped: go back to the mic
                            continue;
                        }
                        if (netTotal - netPos > NET_RING / 2) netPos = netTotal - need;   // fell behind: catch up
                        for (int i = 0; i < HOP; i++) {
                            if (half == 1) {
                                hop[i] = NET_BUF[(int) ((netPos + i) % NET_RING)];
                            } else {
                                float a = NET_BUF[(int) ((netPos + 2 * i) % NET_RING)];
                                float bb = NET_BUF[(int) ((netPos + 2 * i + 1) % NET_RING)];
                                hop[i] = (short) Math.max(-32768, Math.min(32767, 0.25f * carry + 0.5f * a + 0.25f * bb));
                                carry = bb;
                            }
                        }
                        netPos += need;
                    }
                } else {
                    int got = 0;
                    while (got < HOP && running) {
                        int n = rec.read(hop, got, HOP - got);
                        if (n <= 0) break;
                        got += n;
                    }
                    if (got < HOP) continue;
                }
                for (int i = 0; i < HOP; i++) { int a = Math.abs((int) hop[i]); if (a > inPeak) inPeak = a; }
                if (HOP < N) System.arraycopy(pcm, HOP, pcm, 0, N - HOP);
                System.arraycopy(hop, 0, pcm, N - HOP, HOP);

                for (int i = 0; i < N; i++) { re[i] = pcm[i] / 32768f * win[i]; im[i] = 0f; }
                fft(re, im);

                // Band sums (projectM sums spectrum bins). Edges are adjustable; defaults 80/400/2500/8000 Hz
                float f0 = Tune.v(Tune.BASS_LO), f1 = Math.max(f0 + 10, Tune.v(Tune.BASS_HI));
                float f2 = Math.max(f1 + 10, Tune.v(Tune.MID_HI)), f3 = Math.min(nyq, Math.max(f2 + 10, Tune.v(Tune.TREB_HI)));
                b.update(sum(re, im, f0, f1, N, RATE), dt);
                m.update(sum(re, im, f1, f2, N, RATE), dt);
                t.update(sum(re, im, f2, f3, N, RATE), dt);

                // Music present? At least one band clearly above its own background noise.
                // Sensitivity 1..100 sets how far above (gateMax .. gateMin times, default 6x .. 1.5x).
                float gMax = Tune.v(Tune.GATE_MAX), gMin = Tune.v(Tune.GATE_MIN);
                float margin = gMax + (gMin - gMax) * (sensitivity - 1) / 99f;
                boolean loud = b.current > b.noise * margin || m.current > m.noise * margin || t.current > t.noise * margin;
                quietFor = loud ? 0f : quietFor + dt;
                boolean on = quietFor < Tune.v(Tune.QUIET_HOLD);   // hold so gaps between notes don't flicker

                // ---- audio-reactive-led-strip pipeline (always run, so switching is instant) ----
                float lo = Tune.v(Tune.LED_LO), hi = Math.min(nyq, Math.max(lo * 1.5f, Tune.v(Tune.LED_HI)));
                int nb = Math.max(3, Tune.iv(Tune.LED_BANDS));
                String lk = lo + "," + hi + "," + nb;
                if (!lk.equals(ledKey)) {
                    ledKey = lk;
                    NB = nb;
                    bandLo = new int[NB]; bandHi = new int[NB];
                    for (int i = 0; i < NB; i++) {
                        double a0 = lo * Math.pow(hi / lo, i / (double) NB), a1 = lo * Math.pow(hi / lo, (i + 1) / (double) NB);
                        bandLo[i] = Math.max(1, (int) Math.round(a0 * N / RATE));
                        bandHi[i] = Math.min(N / 2 - 1, Math.max(bandLo[i], (int) Math.round(a1 * N / RATE) - 1));
                    }
                    mel = new float[NB]; melSm = new float[NB]; bandGain = new float[NB];
                    java.util.Arrays.fill(bandGain, 1e-12f);
                }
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
                melNoise = (melNoise < 0 || peak < melNoise) ? peak : melNoise * (1f + Tune.v(Tune.NOISE_CREEP) / 100f * dt);
                melGain = exp(melGain, peak, at60(Tune.v(Tune.LED_GAIN_RISE), dt), at60(Tune.v(Tune.LED_GAIN_FALL), dt));
                float gainRef = Math.max(melGain, Tune.v(Tune.LED_NOISE_MUL) * melNoise + 1e-12f);  // ours: never boost the room noise
                float smR = at60(Tune.v(Tune.LED_SM_RISE), dt), smF = at60(Tune.v(Tune.LED_SM_FALL), dt);
                float bgR = at60(Tune.v(Tune.LED_BAND_RISE), dt), bgF = at60(Tune.v(Tune.LED_BAND_FALL), dt);
                float pw = Tune.v(Tune.LED_POW);
                float lb = 0f, lm = 0f, lt = 0f;
                int third = NB / 3, nB = 0, nM = 0, nT = 0;
                for (int i = 0; i < NB; i++) {
                    // mel_smoothing = ExpFilter(alpha_decay=0.5, alpha_rise=0.99)
                    melSm[i] = exp(melSm[i], mel[i] / gainRef, smR, smF);
                    // visualize_energy: gain = ExpFilter(alpha_decay=0.001, alpha_rise=0.99) per band, y /= gain
                    bandGain[i] = exp(bandGain[i], melSm[i], bgR, bgF);
                    float y = (float) Math.pow(melSm[i] / Math.max(bandGain[i], 1e-12f), pw);   // y**0.9
                    if (i < third) { lb += y; nB++; } else if (i < 2 * third) { lm += y; nM++; } else { lt += y; nT++; }
                }
                lb /= Math.max(1, nB); lm /= Math.max(1, nM); lt /= Math.max(1, nT);
                float gR = at60(Tune.v(Tune.LED_GLOW_RISE), dt), gF = at60(Tune.v(Tune.LED_GLOW_FALL), dt);
                sB = exp(sB, lb, gR, gF);
                sM = exp(sM, lm, gR, gF);
                sT = exp(sT, lt, gR, gF);

                music = on;
                float sc = Tune.v(Tune.LED_SCALE);
                if (on) {
                    // digits move with the "hit" levels: projectM's punchy hits, or the LED strip's energy
                    float kf = Tune.v(Tune.KICK_FROM), af = Tune.v(Tune.ATT_FROM);
                    if (method == 1) {
                        hitBass = sc * lb; hitMid = sc * lm; hitTreb = sc * lt;
                    } else {
                        hitBass = kick(b.rel, kf); hitMid = kick(m.rel, kf); hitTreb = kick(t.rel, kf);
                    }
                    // swell and background glow follow the "smoothed" levels: projectM's, or the LED strip's
                    // (method 2 = mix: projectM hits on the digits, the LED strip's calm energy for the glow)
                    if (method == 0) {
                        smBass = kick(b.att, af); smMid = kick(m.att, af); smTreb = kick(t.att, af);
                    } else {
                        smBass = sc * sB; smMid = sc * sM; smTreb = sc * sT;
                    }
                } else {
                    // silence or just the fan: glide back to "nothing happening"
                    float hd = Tune.v(Tune.QUIET_HIT_DECAY), sd = Tune.v(Tune.QUIET_SM_DECAY);
                    hitBass *= hd; hitMid *= hd; hitTreb *= hd;
                    smBass *= sd; smMid *= sd; smTreb *= sd;
                }
            }
            return null;
        } finally {
            releaseEffects();
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) { }
                rec.release();
            }
        }
    }

    // ------------------------------------------------------------------ sound from the PC over Wi-Fi
    //
    // PipeWire's built-in RTP sink (libpipewire-module-rtp-sink) shows up on the PC as an ordinary
    // output; wire anything to it and it sends plain RTP packets: 12-byte header, then 16-bit
    // big-endian samples (S16BE), mono, 48 kHz. We only read the samples; nothing is played or kept.

    static final int NET_PORT = 46000, NET_RATE_IN = 48000;
    private static final int NET_RING = NET_RATE_IN;              // one second
    private static final short[] NET_BUF = new short[NET_RING];
    private static final Object NET_LOCK = new Object();
    private static volatile long netTotal = 0, netLast = 0;
    private static volatile int netGen = 0;

    /** Sound arrived from the PC in the last 1.5 s (and the setting is on). */
    static boolean netFresh() {
        return Tune.iv(Tune.NET) == 0 && netLast != 0 && android.os.SystemClock.uptimeMillis() - netLast < 1500;
    }

    private static void startNet() {
        final int gen = ++netGen;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { netLoop(gen); }
        }, "rtp");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private static void netLoop(int gen) {
        java.net.DatagramSocket sock = null;
        android.net.wifi.WifiManager.WifiLock lock = null;
        byte[] buf = new byte[4096];
        java.net.DatagramPacket pk = new java.net.DatagramPacket(buf, buf.length);
        try {
            while (running && gen == netGen) {
                if (Tune.iv(Tune.NET) != 0) {                          // switched off: let the port go
                    if (sock != null) { sock.close(); sock = null; }
                    netLast = 0;
                    Thread.sleep(500);
                    continue;
                }
                if (sock == null) {
                    try {
                        sock = new java.net.DatagramSocket(null);
                        sock.setReuseAddress(true);
                        sock.bind(new java.net.InetSocketAddress(NET_PORT));
                        sock.setSoTimeout(500);
                        sock.setReceiveBufferSize(64 * 1024);
                    } catch (Exception e) {
                        if (sock != null) sock.close();
                        sock = null;
                        Thread.sleep(1000);                            // an old receiver still closing: try again
                        continue;
                    }
                }
                try {
                    pk.setLength(buf.length);
                    sock.receive(pk);
                } catch (java.net.SocketTimeoutException te) {
                    if (lock != null && android.os.SystemClock.uptimeMillis() - netLast > 5000) { lock.release(); lock = null; }
                    continue;
                }
                int len = pk.getLength();
                if (len < 14 || ((buf[0] >> 6) & 3) != 2) continue;     // not RTP version 2
                int off = 12 + 4 * (buf[0] & 0x0F);                     // skip CSRCs
                if ((buf[0] & 0x10) != 0 && len >= off + 4)             // skip a header extension
                    off += 4 + 4 * (((buf[off + 2] & 0xFF) << 8) | (buf[off + 3] & 0xFF));
                if ((buf[0] & 0x20) != 0) len -= buf[len - 1] & 0xFF;   // padding
                int n = (len - off) / 2;
                if (n <= 0) continue;
                synchronized (NET_LOCK) {
                    long w = netTotal;
                    for (int i = 0; i < n; i++, off += 2)
                        NET_BUF[(int) ((w + i) % NET_RING)] = (short) ((buf[off] << 8) | (buf[off + 1] & 0xFF));
                    netTotal = w + n;
                    netLast = android.os.SystemClock.uptimeMillis();
                    NET_LOCK.notifyAll();
                }
                if (lock == null && app != null) {                     // keep Wi-Fi awake while sound is arriving
                    try {
                        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                                app.getSystemService(android.content.Context.WIFI_SERVICE);
                        lock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "deskclock-rtp");
                        lock.setReferenceCounted(false);
                        lock.acquire();
                    } catch (Throwable ignored) { lock = null; }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (sock != null) sock.close();
            if (lock != null) try { lock.release(); } catch (Throwable ignored) { }
            netLast = 0;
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
    private static float sum(float[] re, float[] im, float lo, float hi, int N, int RATE) {
        int a = Math.max(1, (int) (lo * N / RATE)), z = Math.min(N / 2 - 1, (int) (hi * N / RATE));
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
