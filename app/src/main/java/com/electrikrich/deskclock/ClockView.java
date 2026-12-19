package com.electrikrich.deskclock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * Draws HH:MM as seven-segment digits, as large as the screen allows.
 * Same segment layout as the ESP32 bedside clock (a=1 b=2 c=4 d=8 e=16 f=32 g=64).
 *
 * Landscape: "12:34" in one row. Portrait: "12" above "34" with the colon between the rows.
 * Optional extras: AM/PM label, AM/PM corner glow, segment fades, seconds bar, ambient background.
 */
public class ClockView extends View {

    private static final int[] SEGMASK = {
            0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F
    };

    // Proportions of one digit, in "digit width" units
    private static final float DIGIT_H = 1.85f;   // height relative to width
    private static final float GAP = 0.22f;       // space between digits
    private static final float COLON_W = 0.45f;   // space taken by the colon
    private static final float SEG_T = 0.19f;     // segment thickness
    private static final float SEG_GAP = 0.025f;  // tiny gap between segments
    private static final float ROW_GAP = 0.45f;   // portrait: space between the two rows
    private static final long FADE_MS = 450;      // segment fade time

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint ambPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint barPaint = new Paint();
    private final Path path = new Path();

    // time
    private final int[] digits = {-2, -2, -2, -2};   // -1 = blank, -2 = dash
    private final int[] prevMask = new int[4];
    private final int[] prevDigit = {-2, -2, -2, -2};    // what each digit showed before (for cross-fades and flips)
    private final long[] fadeStart = new long[4];
    private boolean colonOn = true;
    private int amPm = 0;                            // 0 = none, 1 = AM, 2 = PM
    private boolean isPm = false;
    private int seconds = 0;

    // look
    private int digitColour = Color.WHITE;
    private int bgColour = Color.BLACK;
    private boolean fadeOn = true;
    private boolean secBarOn = false;
    private int secBarH = 1;
    private boolean ambientOn = false;
    private int ambientStr = 25;

    // clock style: how the time is drawn
    public static final int FACE_SEGMENT = 0, FACE_THIN = 1, FACE_BOLD = 2, FACE_DOTS = 3, FACE_NIXIE = 4,
            FACE_FLIP = 5, FACE_NEON = 6, FACE_ANALOGUE = 7, FACE_WORDS = 8, FACE_LCARS = 9;
    // LCARS palette, the same as the owner's lcarsv2 lights page
    private static final int L_BG = 0xFF26102F, L_INK = 0xFF14061B, L_GOLD = 0xFFE8B23E, L_TAN = 0xFFD9A65E,
            L_PINK = 0xFFC78F99, L_BLUE = 0xFF7BA3DC, L_LAV = 0xFFC2B4D8, L_RED = 0xFFD4483F, L_MINT = 0xFF7FD1A8;
    private int face = FACE_SEGMENT;
    private boolean ghost = false;       // show the unlit parts faintly (segments, dots, nixie numerals, clock numbers)
    private boolean secHand = true;      // analogue: second hand
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Rect tb = new android.graphics.Rect();
    private final Typeface tfThin = Typeface.create("sans-serif-thin", Typeface.NORMAL);
    private final Typeface tfLight = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface tfBold = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private String wordsNow = "", wordsPrev = "";
    private long wordsFade = 0;

    // AM/PM label
    private int lblX = 88, lblY = 88, lblSize = 12;
    // LCARS: AM/PM in the footer, or a free pill at its own position
    private boolean lcFooter = true;
    private int lcX = 90, lcY = 78, lcSize = 9;

    // digit block: centre (% of the screen) and size (% of the largest that fits)
    private int digX = 50, digY = 50, digSize = 100;

    // battery gauge
    private boolean battOn = false;
    private int battPos = 0, battSize = 6;
    private int battPct = -1;
    private boolean battCharging = false, battPlugged = false, battHeld = false;
    private final Paint battPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF rf = new android.graphics.RectF();

    // Music: the analysis (projectM / LED strip / mix) decides WHEN a hit happens and HOW HARD.
    // Each digit is a little physical body on springs: side-to-side, up-down, towards/away from you
    // (zoom), squash/stretch and three tilts in 3D. Every digit has its own stiffness and damping, so
    // they wobble and settle out of step instead of moving like one machine. The movement mode only
    // decides how each hit kicks them. Swell and background glow stay smooth.
    public static final int STYLE_BOUNCE = 0, STYLE_KNOCK = 1, STYLE_ZOOM = 2, STYLE_JELLY = 3,
            STYLE_RIPPLE = 4, STYLE_TUMBLE = 5, STYLE_AUTO = 6;

    /** One digit's springs. Positions: x/y in px, z/q as fractions, rx/ry/rz in degrees. */
    private static final class Body {
        final float[] pos = new float[7], vel = new float[7];
        float kr, dr;                        // where this digit sits between the softest/stiffest and bounciest/calmest
        long pendingAt;                      // a kick waiting to land (for staggered and ripple hits)
        final float[] pending = new float[7];
        static final int X = 0, Y = 1, Z = 2, Q = 3, RX = 4, RY = 5, RZ = 6;
    }

    private boolean musicOn = false;
    private int moveStr = 50, pulseStr = 40, musicStyle = 0, autoStyle = STYLE_KNOCK;
    private long autoSince = 0;
    // bodies 0-3 are the digits; the colon, the AM/PM label and the date move too
    // (in every style), and in the LCARS style the header, the left rail and the footer as well
    private static final int B_COLON = 4, B_AMPM = 5, B_DATE = 6, B_HEAD = 7, B_RAIL = 8, B_FOOT = 9, NB = 10;
    private static final float[] B_AMP = {1f, 1f, 1f, 1f, 0.6f, 0.5f, 0.35f, 0.25f, 0.3f, 0.25f};   // smaller and bigger things move less
    private static final int[] B_ORDER = {1, 2, 4, 5, 3, 6, 6, 3, 0, 3};                             // left-to-right order for the ripple
    private final Body[] body = new Body[NB];
    private final java.util.Random rnd = new java.util.Random();
    private final android.graphics.Camera camera3d = new android.graphics.Camera();
    private final android.graphics.Matrix m3d = new android.graphics.Matrix();
    private float prevHit = 0f, hitAvg = 0.1f;
    private long lastKick = 0, lastBeatFired = 0;
    private int timing = 0;                  // 0 hits, 1 the beat, 2 both
    private float swell = 1f, pulseLevel = 0f;
    private long lastFrame = 0;
    private float lastDw = 100f;
    private final Paint pulsePaint = new Paint();
    private final Runnable musicFrame = new Runnable() {
        @Override public void run() {
            if (!musicOn) return;
            boolean active = AudioReactor.music || moving();
            if (active) invalidate();
            postDelayed(this, active ? Math.max(15, Math.round(1000f / Tune.v(Tune.FPS))) : 100);   // ~30 fps while music plays, otherwise idle checks
        }
    };

    {
        for (int i = 0; i < NB; i++) {
            body[i] = new Body();
            body[i].kr = rnd.nextFloat();                // some digits snappier than others
            body[i].dr = rnd.nextFloat();                // some wobble longer
        }
    }

    /** @param style STYLE_BOUNCE .. STYLE_AUTO */
    public void setMusic(boolean on, int strength, int pulse, int style, int timingMode) {
        timing = timingMode;
        moveStr = strength;
        pulseStr = pulse;
        musicStyle = style;
        if (on == musicOn) return;
        musicOn = on;
        removeCallbacks(musicFrame);
        if (on) post(musicFrame);
        else {
            for (Body bd : body) {
                java.util.Arrays.fill(bd.pos, 0f);
                java.util.Arrays.fill(bd.vel, 0f);
                bd.pendingAt = 0;
            }
            swell = 1f;
            pulseLevel = 0f;
            invalidate();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(musicFrame);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (musicOn) post(musicFrame);
    }

    private boolean moving() {
        for (Body bd : body) {
            if (bd.pendingAt != 0) return true;
            for (int j = 0; j < 7; j++) {
                if (Math.abs(bd.pos[j]) > (j <= 1 ? 0.3f : j <= 3 ? 0.002f : 0.1f) || Math.abs(bd.vel[j]) > 0.5f) return true;
            }
        }
        return Math.abs(swell - 1f) > 0.002f || pulseLevel > 0.01f;
    }

    /** Smoothing that follows rises quickly and falls back more slowly (the LED project's ExpFilter). */
    private static float follow(float cur, float target, float rise, float fall) {
        return cur + (target - cur) * (Math.abs(target) > Math.abs(cur) ? rise : fall);
    }

    private float r(float lo, float hi) { return lo + rnd.nextFloat() * (hi - lo); }
    private float sign() { return rnd.nextBoolean() ? 1f : -1f; }

    /** Queue a kick for digit i, landing after delayMs. v = {x, y, z, q, rx, ry, rz} velocities. */
    private void kick(int i, long now, long delayMs, float... v) {
        Body bd = body[i];
        if (bd.pendingAt != 0) apply(bd);             // don't lose an earlier one
        for (int j = 0; j < 7; j++) bd.pending[j] = v[j] * B_AMP[i];
        bd.pendingAt = now + Math.max(1, Math.round(delayMs * Tune.v(Tune.STAGGER) / 100f));
    }

    /** As kick(), but the delay is exact (not scaled by the stagger setting). */
    private void kickAt(int i, long now, long delayMs, float... v) {
        Body bd = body[i];
        if (bd.pendingAt != 0) apply(bd);
        for (int j = 0; j < 7; j++) bd.pending[j] = v[j] * B_AMP[i];
        bd.pendingAt = now + Math.max(1, delayMs);
    }

    private static void apply(Body bd) {
        for (int j = 0; j < 7; j++) bd.vel[j] += bd.pending[j];
        bd.pendingAt = 0;
    }

    private void hit(int style, float strength, long now) {
        float s = moveStr / 50f * (0.6f + 0.6f * Math.min(1.5f, strength));
        float px = s * lastDw;                        // movement scales with digit size
        switch (style) {
            case STYLE_BOUNCE:                        // all drop together and spring back
                for (int i = 0; i < NB; i++)
                    kick(i, now, (long) r(0, 15), 0, px * r(3.1f, 3.5f), 0, 0, 0, 0, r(-1, 1) * 15 * s);
                break;
            case STYLE_KNOCK:                         // each knocked its own random way, in 3D
                for (int i = 0; i < NB; i++) {
                    double ang = rnd.nextDouble() * Math.PI * 2;
                    float m = px * r(2.5f, 7f);       // some digits get hit much harder than others
                    kick(i, now, (long) r(0, 45),
                            (float) Math.cos(ang) * m, (float) Math.sin(ang) * m,
                            sign() * s * r(1f, 3.2f),            // towards or away from you
                            0,
                            sign() * s * r(120, 400), sign() * s * r(120, 400), // 3D tilt
                            sign() * s * r(60, 220));
                }
                break;
            case STYLE_ZOOM:                          // all punch towards you, with a slight lag
                for (int i = 0; i < NB; i++)
                    kick(i, now, (long) r(0, 25), 0, 0, s * r(2.2f, 2.8f), 0, 0, 0, 0);
                break;
            case STYLE_JELLY:                         // squash flat, stretch back up
                for (int i = 0; i < NB; i++)
                    kick(i, now, (long) r(0, 30), 0, px * r(0.8f, 1.2f), 0, s * r(3.5f, 5f), 0, 0, 0);
                break;
            case STYLE_RIPPLE:                        // the hit rolls across, left to right
                for (int i = 0; i < NB; i++)
                    kickAt(i, now, 1 + Math.round(B_ORDER[i] * Tune.v(Tune.RIPPLE_STEP)), 0, -px * r(2.6f, 3.2f), s * 0.8f, 0, s * r(80, 140), 0, 0);
                break;
            case STYLE_TUMBLE:                        // flip and rock in 3D
                for (int i = 0; i < NB; i++) {
                    boolean overX = rnd.nextBoolean();
                    kick(i, now, (long) r(0, 60), 0, 0, s * 0.5f, 0,
                            overX ? sign() * s * r(350, 650) : 0, overX ? 0 : sign() * s * r(350, 650), 0);
                }
                break;
        }
    }

    private void stepMusic() {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.033f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float rise = 1f - (float) Math.pow(1f - Math.min(0.999f, Tune.v(Tune.GLOW_RISE)), dt * 30f);
        float fall = 1f - (float) Math.pow(1f - Math.min(0.999f, Tune.v(Tune.GLOW_FALL)), dt * 30f);
        float s = moveStr / 50f;

        // A hit: the bass level jumps up clearly above its recent average (works for all three
        // analysis methods, whose levels have different sizes).
        float hit = AudioReactor.hitBass;
        hitAvg += (hit - hitAvg) * Math.min(1f, dt / Tune.v(Tune.HIT_AVG_TIME));   // ~0.5 s average
        boolean isHit = AudioReactor.music && hit > Tune.v(Tune.HIT_MIN) && hit > prevHit * Tune.v(Tune.HIT_JUMP)
                && hit > hitAvg * Tune.v(Tune.HIT_OVER_AVG) && now - lastKick > Tune.v(Tune.HIT_GAP);
        prevHit = hit;

        // When to kick: on hits, on the tracked beat, or both. Without a confident tempo lock the
        // beat modes fall back to hits, so the clock never just sits still while it's finding the beat.
        float kickAt = -1f;                                  // strength of a kick this frame, -1 = none
        float per = AudioReactor.beatPeriod;
        boolean locked = timing != 0 && per > 0f && AudioReactor.beatConf >= Tune.v(Tune.LOCK_CONF) && AudioReactor.music;
        if (locked) {
            long off = Math.round(Tune.v(AudioReactor.viaNet ? Tune.OFF_NET : Tune.OFF_MIC));
            long anchor = AudioReactor.beatAnchor - off;
            long k = (long) Math.floor((now - anchor) / (double) per);
            long beatTime = anchor + Math.round(k * (double) per);      // most recent predicted beat
            float window = Math.max(70f, 1.5f * 1000f / Tune.v(Tune.FPS));
            if (beatTime > lastBeatFired + per * 0.5f && now - beatTime < window) {
                lastBeatFired = beatTime;
                float strength = 0.7f + 0.5f * Math.min(1f, AudioReactor.smBass);
                long barA = AudioReactor.barAnchor - off;
                long idx = Math.round((beatTime - barA) / (double) per);
                if (((idx % 4) + 4) % 4 == 0) strength *= 1f + Tune.v(Tune.DOWNBEAT) / 100f;   // beat 1 of the bar
                kickAt = strength;
                lastKick = now;
            }
            // "Both": a big hit between beats still kicks
            if (kickAt < 0 && timing == 2 && isHit && hit > hitAvg * Tune.v(Tune.BOTH_EXTRA) && now - lastKick > 120) {
                kickAt = hit;
                lastKick = now;
            }
        } else if (isHit) {
            kickAt = hit;
            lastKick = now;
        }
        if (kickAt >= 0) {
            int style = musicStyle;
            if (style == STYLE_AUTO) {
                // automatic: switch to another mode every ~30 s, always on a kick
                if (now - autoSince > Tune.v(Tune.AUTO_EVERY) * 1000f) {
                    int next;
                    do { next = rnd.nextInt(STYLE_AUTO); } while (next == autoStyle);
                    autoStyle = next;
                    autoSince = now;
                }
                style = autoStyle;
            }
            hit(style, kickAt, now);
        }

        // springs: every axis pulls back home, each digit with its own stiffness and damping
        float kLo = Tune.v(Tune.STIFF_LO), kHi = Tune.v(Tune.STIFF_HI), dLo = Tune.v(Tune.DAMP_LO), dHi = Tune.v(Tune.DAMP_HI);
        float zMax = Tune.v(Tune.ZOOM_MAX), qMax = Tune.v(Tune.SQUASH_MAX);
        for (Body bd : body) {
            if (bd.pendingAt != 0 && now >= bd.pendingAt) apply(bd);
            float k = kLo + bd.kr * (kHi - kLo), d = dLo + bd.dr * (dHi - dLo);
            for (int j = 0; j < 7; j++) {
                bd.vel[j] += (-k * bd.pos[j] - d * bd.vel[j]) * dt;
                bd.pos[j] += bd.vel[j] * dt;
            }
            bd.pos[Body.Z] = Math.max(-0.5f, Math.min(zMax, bd.pos[Body.Z]));
            bd.pos[Body.Q] = Math.max(-qMax, Math.min(qMax, bd.pos[Body.Q]));
        }
        // whole clock swells a little with the smoothed bass
        float sw = 1f + Tune.v(Tune.SWELL) / 100f * s * Math.min(1.2f, AudioReactor.smBass);
        swell = follow(swell, sw, rise * 0.6f, fall * 0.6f);
        // background glows with the smoothed mids and treble
        float gm = Tune.v(Tune.GLOW_MID) / 100f;
        float pl = gm * AudioReactor.smMid + (1f - gm) * AudioReactor.smTreb;
        pulseLevel = follow(pulseLevel, Math.min(1f, pl), rise, fall);
    }

    // AM/PM glow
    private boolean glowOn = false;
    private int glowAm, glowPm, glowStr = 35, glowShaderKey = -1;

    public ClockView(Context c) {
        super(c);
        segPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
        battPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    // ------------------------------------------------------------------ settings

    public void setFace(int style, boolean showGhost, boolean secondHand) {
        if (style != face || showGhost != ghost || secondHand != secHand) {
            face = style;
            ghost = showGhost;
            secHand = secondHand;
            invalidate();
        }
    }

    public void setColours(int digit, int background) {
        if (digit != digitColour || background != bgColour) {
            digitColour = digit;
            bgColour = background;
            invalidate();
        }
    }

    public void setLabel(int xPct, int yPct, int sizePct) {
        if (xPct != lblX || yPct != lblY || sizePct != lblSize) {
            lblX = xPct;
            lblY = yPct;
            lblSize = sizePct;
            invalidate();
        }
    }

    /** LCARS AM/PM: in the footer bar, or a pill centred at (x %, y %) with height size % of the screen. */
    public void setLcarsLabel(boolean footer, int xPct, int yPct, int sizePct) {
        if (footer != lcFooter || xPct != lcX || yPct != lcY || sizePct != lcSize) {
            lcFooter = footer;
            lcX = xPct;
            lcY = yPct;
            lcSize = sizePct;
            invalidate();
        }
    }

    /** AM/PM glow: PM = top-right corner, AM = bottom-left. strength 1..100 %. */
    public void setGlow(boolean on, int amColour, int pmColour, int strength) {
        if (on != glowOn || amColour != glowAm || pmColour != glowPm || strength != glowStr) {
            glowOn = on;
            glowAm = amColour;
            glowPm = pmColour;
            glowStr = strength;
            glowShaderKey = -1;
            invalidate();
        }
    }

    /** Where the digits sit and how big they are. Centre in % of the screen, size in % of the largest that fits. */
    public void setDigitLayout(int xPct, int yPct, int sizePct) {
        if (xPct != digX || yPct != digY || sizePct != digSize) {
            digX = xPct;
            digY = yPct;
            digSize = sizePct;
            invalidate();
        }
    }

    /** Places a block of size bw x bh centred on the chosen % position, kept fully on screen. */
    private float placeX(float w, float bw) {
        return Math.max(0f, Math.min(w - bw, w * digX / 100f - bw / 2f));
    }

    private float placeY(float h, float bh) {
        return Math.max(0f, Math.min(h - bh, h * digY / 100f - bh / 2f));
    }

    /** Battery gauge: on/off, corner (0 TL, 1 TR, 2 BL, 3 BR) and height in % of the screen. */
    public void setBatteryGauge(boolean on, int corner, int sizePct) {
        if (on != battOn || corner != battPos || sizePct != battSize) {
            battOn = on;
            battPos = corner;
            battSize = sizePct;
            invalidate();
        }
    }

    /** Latest battery reading. held = the charge limit is holding charging off. */
    public void setBattery(int pct, boolean charging, boolean plugged, boolean held) {
        if (pct != battPct || charging != battCharging || plugged != battPlugged || held != battHeld) {
            battPct = pct;
            battCharging = charging;
            battPlugged = plugged;
            battHeld = held;
            if (battOn) invalidate();
        }
    }

    public void setEffects(boolean fade, boolean secBar, int secBarHeightPct, boolean ambient, int ambientStrength) {
        fadeOn = fade;
        secBarOn = secBar;
        secBarH = secBarHeightPct;
        ambientOn = ambient;
        ambientStr = ambientStrength;
        invalidate();
    }

    /**
     * Called every second.
     * @param ampm label: 0 = none, 1 = "AM", 2 = "PM" (12-hour mode)
     * @param pm   true after midday (drives the background glow, works in 24-hour mode too)
     */
    public void setTime(int[] d, boolean colon, int ampm, boolean pm, int sec) {
        boolean changed = colon != colonOn || ampm != amPm || pm != isPm;
        long now = SystemClock.uptimeMillis();
        for (int i = 0; i < 4; i++) {
            if (digits[i] != d[i]) {
                prevMask[i] = maskOf(digits[i]);
                prevDigit[i] = digits[i];
                fadeStart[i] = fadeOn ? now : 0;
                digits[i] = d[i];
                changed = true;
            }
        }
        colonOn = colon;
        amPm = ampm;
        isPm = pm;
        if (sec != seconds) {
            seconds = sec;
            if (secBarOn || ambientOn || (face == FACE_ANALOGUE && secHand)) changed = true;   // these move every second
        }
        if (changed) invalidate();
    }

    private static int maskOf(int value) {
        if (value >= 0 && value <= 9) return SEGMASK[value];
        if (value == -2) return 0x40;
        return 0;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        // the LCARS style brings its own colours; everything else uses the user's
        int userDigit = digitColour, userBg = bgColour;
        boolean lcars = face == FACE_LCARS;
        if (lcars) { digitColour = L_GOLD; bgColour = L_BG; }
        try { drawAll(canvas, w, h, lcars); } finally { digitColour = userDigit; bgColour = userBg; }
    }

    private void drawAll(Canvas canvas, float w, float h, boolean lcars) {
        canvas.drawColor(bgColour);
        if (ambientOn) drawAmbient(canvas, w, h);
        if (glowOn) drawGlow(canvas, w, h);
        if (musicOn) {
            stepMusic();
            int a = Math.round(255 * 0.45f * pulseStr / 100f * pulseLevel);
            if (a > 0) {
                pulsePaint.setColor(digitColour);
                pulsePaint.setAlpha(a);
                canvas.drawRect(0, 0, w, h, pulsePaint);
            }
        }

        boolean animating;
        boolean swelled = musicOn && Math.abs(swell - 1f) > 0.001f;
        if (swelled) {
            canvas.save();
            canvas.scale(swell, swell, w / 2f, h / 2f);
        }
        if (lcars) {
            // the digits live inside the frame
            float[] in = lcarsInner(w, h);
            canvas.save();
            canvas.translate(in[0], in[1]);
            float iw = in[2] - in[0], ih = in[3] - in[1];
            animating = ih > iw * 1.1f ? drawPortrait(canvas, iw, ih) : drawLandscape(canvas, iw, ih);
            canvas.restore();
        } else if (face == FACE_ANALOGUE || face == FACE_WORDS) animating = drawWholeFace(canvas, w, h);
        else if (h > w * 1.1f) animating = drawPortrait(canvas, w, h);
        else animating = drawLandscape(canvas, w, h);
        if (swelled) canvas.restore();

        if (lcars) {                                   // frame on top: AM/PM and battery live in the footer
            drawLcarsFrame(canvas, w, h);
            if (animating) postInvalidateOnAnimation();
            return;
        }
        if (secBarOn) drawSecondsBar(canvas, w, h);
        if (battOn && battPct >= 0) drawBattery(canvas, w, h);

        if (amPm != 0) {
            // "AM" / "PM" centred on the position chosen in settings (% of the screen)
            textPaint.setColor(digitColour);
            textPaint.setTextSize(h * lblSize / 100f / 0.72f);   // cap height ≈ 0.72 × text size
            float cx = w * lblX / 100f;
            float cy = h * lblY / 100f;
            float baseline = cy - (textPaint.ascent() + textPaint.descent()) / 2f;
            boolean moved = pushBody(canvas, B_AMPM, cx, cy, baseline);
            canvas.drawText(amPm == 2 ? "PM" : "AM", cx, baseline, textPaint);
            if (moved) canvas.restore();
        }

        if (animating) postInvalidateOnAnimation();
    }

    /** "12:34" in one row. Returns true while a fade is still running. */
    private boolean drawLandscape(Canvas canvas, float w, float h) {
        // Width of "88:88" in digit widths: 4 digits + gaps + colon area.
        float fullW = 4f + 2f * GAP + GAP + COLON_W + GAP;
        // Digit size stays the same whether or not the first digit is blank, so it never jumps.
        float dw = Math.min(w * 0.96f / fullW, h * 0.92f / DIGIT_H) * digSize / 100f;
        float dh = dw * DIGIT_H;
        float y = placeY(h, dh);

        // 12-hour times like " 4:55" have a blank first digit. Without AM/PM, centre only what's
        // visible. With AM/PM showing, keep the full "12:59" layout so the minutes never move and
        // can't run into the label at 10, 11 and 12 o'clock.
        boolean firstBlank = digits[0] == -1 && fadeDone(0);
        boolean keepPlace = amPm != 0;
        float shownW = (firstBlank && !keepPlace) ? fullW - 1f - GAP : fullW;
        float x = placeX(w, shownW * dw);

        boolean anim = false;
        for (int i = 0; i < 4; i++) {
            if (i == 0 && firstBlank) {
                if (keepPlace) x += dw * (1f + GAP);     // leave the space empty
                continue;
            }
            anim |= drawDigit(canvas, i, x, y, dw, dh);
            x += dw;
            if (i == 1) {
                x += dw * GAP;
                if (colonOn) {
                    float s = dw * SEG_T, cx = x + dw * COLON_W / 2f;
                    boolean moved = pushBody(canvas, B_COLON, cx, y + dh * 0.5f, y + dh * 0.70f + s / 2f);
                    square(canvas, cx, y + dh * 0.30f, s);
                    square(canvas, cx, y + dh * 0.70f, s);
                    if (moved) canvas.restore();
                }
                x += dw * (COLON_W + GAP);
            } else if (i < 3) {
                x += dw * GAP;
            }
        }
        return anim;
    }

    /** "12" above "34", colon dots between the rows. Returns true while a fade is running. */
    private boolean drawPortrait(Canvas canvas, float w, float h) {
        float rowW = 2f + GAP;
        float dw = Math.min(w * 0.88f / rowW, h * 0.9f / (2f * DIGIT_H + ROW_GAP)) * digSize / 100f;
        float dh = dw * DIGIT_H;
        float top = placeY(h, 2f * dh + ROW_GAP * dw);
        float y2 = top + dh + ROW_GAP * dw;
        float left = placeX(w, rowW * dw), mid = left + rowW * dw / 2f;

        boolean anim = false;
        // hours row (centre a single digit when the first one is blank)
        boolean firstBlank = digits[0] == -1 && fadeDone(0);
        float x = firstBlank ? mid - dw / 2f : left;
        if (!firstBlank) {
            anim |= drawDigit(canvas, 0, x, top, dw, dh);
            x += dw * (1f + GAP);
        }
        anim |= drawDigit(canvas, 1, x, top, dw, dh);
        // minutes row
        x = left;
        anim |= drawDigit(canvas, 2, x, y2, dw, dh);
        anim |= drawDigit(canvas, 3, x + dw * (1f + GAP), y2, dw, dh);
        // colon, turned on its side between the rows
        if (colonOn) {
            float s = dw * SEG_T, cy = top + dh + ROW_GAP * dw / 2f;
            boolean moved = pushBody(canvas, B_COLON, mid, cy, cy + s / 2f);
            square(canvas, mid - dw * 0.35f, cy, s);
            square(canvas, mid + dw * 0.35f, cy, s);
            if (moved) canvas.restore();
        }
        return anim;
    }

    private boolean fadeDone(int i) {
        return fadeStart[i] == 0 || SystemClock.uptimeMillis() - fadeStart[i] >= FADE_MS;
    }

    private void square(Canvas c, float cx, float cy, float s) {
        segPaint.setColor(digitColour);
        switch (face) {
            case FACE_SEGMENT: c.drawRect(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2, segPaint); break;
            case FACE_THIN: case FACE_NEON: c.drawCircle(cx, cy, s * 0.32f, segPaint); break;
            case FACE_LCARS: rf.set(cx - s * 0.5f, cy - s * 0.32f, cx + s * 0.5f, cy + s * 0.32f);
                c.drawRoundRect(rf, s * 0.32f, s * 0.32f, segPaint); break;
            case FACE_NIXIE:
                segPaint.setAlpha(60);
                c.drawCircle(cx, cy, s * 0.6f, segPaint);
                segPaint.setColor(digitColour);
                c.drawCircle(cx, cy, s * 0.3f, segPaint);
                break;
            default: c.drawCircle(cx, cy, s * 0.45f, segPaint); break;
        }
    }

    /** Draw digit i at (ox, oy), fading segments that are turning on or off. Returns true if still fading. */
    private boolean drawDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        lastDw = dw;
        if (!pushBody(c, i, ox + dw / 2f, oy + dh / 2f, oy + dh)) return drawDigitAt(c, i, ox, oy, dw, dh);
        boolean r = drawDigitAt(c, i, ox, oy, dw, dh);
        c.restore();
        return r;
    }

    /**
     * With music on, move the canvas the way body i is moving (around its centre cx, cy; squash keeps
     * the bottom edge on the ground). Returns false (and does nothing) with music off; otherwise the
     * caller must c.restore() after drawing.
     */
    private boolean pushBody(Canvas c, int i, float cx, float cy, float bottom) {
        if (!musicOn) return false;
        Body bd = body[i];
        c.save();
        c.translate(bd.pos[Body.X], bd.pos[Body.Y]);
        // 3D tilt with perspective (android.graphics.Camera), around the digit's centre
        if (Math.abs(bd.pos[Body.RX]) > 0.05f || Math.abs(bd.pos[Body.RY]) > 0.05f) {
            camera3d.save();
            camera3d.rotateX(bd.pos[Body.RX]);
            camera3d.rotateY(bd.pos[Body.RY]);
            camera3d.getMatrix(m3d);
            camera3d.restore();
            m3d.preTranslate(-cx, -cy);
            m3d.postTranslate(cx, cy);
            c.concat(m3d);
        }
        c.rotate(bd.pos[Body.RZ], cx, cy);
        // towards / away from you (zoom) and squash & stretch
        float z = 1f + bd.pos[Body.Z], q = bd.pos[Body.Q];
        c.scale(z * (1f + 0.6f * q), z * (1f - q), cx, bottom);   // squash keeps its feet on the ground
        return true;
    }

    /** 0..1 progress of digit i's change animation (fade, flip...). */
    private float changeT(int i) {
        if (fadeStart[i] == 0) return 1f;
        float t = (SystemClock.uptimeMillis() - fadeStart[i]) / (float) (face == FACE_FLIP ? FLIP_MS : FADE_MS);
        if (t >= 1f) { fadeStart[i] = 0; return 1f; }
        return t;
    }

    private boolean drawDigitAt(Canvas c, int i, float ox, float oy, float dw, float dh) {
        switch (face) {
            case FACE_THIN: return drawTextDigit(c, i, ox, oy, dw, dh, tfThin, false);
            case FACE_BOLD: return drawTextDigit(c, i, ox, oy, dw, dh, tfBold, false);
            case FACE_NEON: return drawTextDigit(c, i, ox, oy, dw, dh, tfLight, true);
            case FACE_DOTS: return drawDotDigit(c, i, ox, oy, dw, dh);
            case FACE_NIXIE: return drawNixieDigit(c, i, ox, oy, dw, dh);
            case FACE_FLIP: return drawFlipDigit(c, i, ox, oy, dw, dh);
            case FACE_LCARS: return drawTextDigit(c, i, ox, oy, dw, dh, tfBold, false);
            default: return drawSegDigit(c, i, ox, oy, dw, dh);
        }
    }

    private boolean drawSegDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        int now = maskOf(digits[i]);
        int old = prevMask[i];
        float t = 1f;
        if (fadeStart[i] != 0) {
            t = (SystemClock.uptimeMillis() - fadeStart[i]) / (float) FADE_MS;
            if (t >= 1f) { t = 1f; fadeStart[i] = 0; }
        }
        // ease in-out
        float e = t * t * (3f - 2f * t);

        float th = dw * SEG_T;
        float g = dw * SEG_GAP;
        float midY = oy + dh / 2f;
        for (int bit = 0; bit < 7; bit++) {
            boolean on = (now & (1 << bit)) != 0;
            boolean was = (old & (1 << bit)) != 0 && t < 1f;
            float a = on ? (was ? 1f : e) : (was ? 1f - e : 0f);
            if (ghost) a = Math.max(a, GHOST);              // unlit segments faintly visible
            if (a <= 0.003f) continue;
            segPaint.setColor(digitColour);
            segPaint.setAlpha(Math.round(Color.alpha(digitColour) * a));
            switch (bit) {
                case 0: hSeg(c, ox, oy + th / 2, dw, th, g); break;               // a
                case 1: vSeg(c, ox + dw - th / 2, oy, midY, th, g); break;         // b
                case 2: vSeg(c, ox + dw - th / 2, midY, oy + dh, th, g); break;    // c
                case 3: hSeg(c, ox, oy + dh - th / 2, dw, th, g); break;          // d
                case 4: vSeg(c, ox + th / 2, midY, oy + dh, th, g); break;         // e
                case 5: vSeg(c, ox + th / 2, oy, midY, th, g); break;              // f
                default: hSeg(c, ox, midY, dw, th, g); break;                      // g
            }
        }
        return t < 1f;
    }

    // ------------------------------------------------------------------ other clock styles

    private static final float GHOST = 0.08f;
    private static final long FLIP_MS = 600;

    private static String glyph(int v) { return v >= 0 && v <= 9 ? String.valueOf(v) : v == -2 ? "-" : ""; }

    /** Text size that makes "8" fill the box height (fh of dh), and the baseline that centres it. */
    private float[] fitText(Typeface tf, float oy, float dh, float fh) {
        facePaint.setTypeface(tf);
        facePaint.setTextSize(100f);
        facePaint.getTextBounds("8", 0, 1, tb);
        float size = 100f * dh * fh / Math.max(1, tb.height());
        float top = tb.top * size / 100f, bot = tb.bottom * size / 100f;
        return new float[]{size, oy + (dh - (bot - top)) / 2f - top};
    }

    private static float ease(float t) { return t * t * (3f - 2f * t); }

    /** Modern / bold / neon: a font, cross-fading old to new. */
    private boolean drawTextDigit(Canvas c, int i, float ox, float oy, float dw, float dh, Typeface tf, boolean neon) {
        float t = changeT(i), e = ease(t);
        float[] fit = fitText(tf, oy, dh, neon ? 0.86f : 0.94f);
        facePaint.setTextSize(fit[0]);
        facePaint.setTextAlign(Paint.Align.CENTER);
        float cx = ox + dw / 2f;
        if (t < 1f) textGlyph(c, glyph(prevDigit[i]), cx, fit[1], 1f - e, neon, fit[0]);
        textGlyph(c, glyph(digits[i]), cx, fit[1], t < 1f ? e : 1f, neon, fit[0]);
        return t < 1f;
    }

    private void textGlyph(Canvas c, String g, float cx, float base, float alpha, boolean neon, float size) {
        if (g.isEmpty() || alpha <= 0.003f) return;
        int a0 = Color.alpha(digitColour);
        if (neon) {
            // a glowing tube: wide faint strokes, then the bright core
            facePaint.setStyle(Paint.Style.STROKE);
            facePaint.setStrokeJoin(Paint.Join.ROUND);
            facePaint.setStrokeCap(Paint.Cap.ROUND);
            float[] widths = {0.16f, 0.10f, 0.06f};
            int[] alphas = {28, 50, 110};
            for (int k = 0; k < 3; k++) {
                facePaint.setColor(digitColour);
                facePaint.setAlpha(Math.round(alphas[k] * alpha));
                facePaint.setStrokeWidth(size * widths[k] * 0.25f);
                c.drawText(g, cx, base, facePaint);
            }
            facePaint.setColor(blendWhite(digitColour, 0.55f));
            facePaint.setAlpha(Math.round(255 * alpha));
            facePaint.setStrokeWidth(size * 0.012f);
            c.drawText(g, cx, base, facePaint);
            facePaint.setStyle(Paint.Style.FILL);
        } else {
            facePaint.setStyle(Paint.Style.FILL);
            facePaint.setColor(digitColour);
            facePaint.setAlpha(Math.round(a0 * alpha));
            c.drawText(g, cx, base, facePaint);
        }
    }

    private static int blendWhite(int col, float t) { return Prefs.blend(col, 0xFFFFFFFF, t); }

    // 5 x 7 LED font, rows top to bottom, 5 bits each (left = 16)
    private static final int[][] DOT5X7 = {
            {14, 17, 19, 21, 25, 17, 14}, {4, 12, 4, 4, 4, 4, 14}, {14, 17, 1, 2, 4, 8, 31},
            {31, 2, 4, 2, 1, 17, 14}, {2, 6, 10, 18, 31, 2, 2}, {31, 16, 30, 1, 1, 17, 14},
            {6, 8, 16, 30, 17, 17, 14}, {31, 1, 2, 4, 8, 8, 8}, {14, 17, 17, 14, 17, 17, 14},
            {14, 17, 17, 15, 1, 2, 12}};
    private static final int[] DOT_DASH = {0, 0, 0, 31, 0, 0, 0};
    private static final int[] DOT_BLANK = {0, 0, 0, 0, 0, 0, 0};

    private static int[] dots(int v) { return v >= 0 && v <= 9 ? DOT5X7[v] : v == -2 ? DOT_DASH : DOT_BLANK; }

    /** Dot matrix: round LEDs, each fading on or off. */
    private boolean drawDotDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        float t = changeT(i), e = ease(t);
        int[] now = dots(digits[i]), old = dots(prevDigit[i]);
        float pitch = Math.min(dw / 5f, dh / 7f), r = pitch * 0.38f;
        float x0 = ox + (dw - pitch * 5f) / 2f + pitch / 2f, y0 = oy + (dh - pitch * 7f) / 2f + pitch / 2f;
        int a0 = Color.alpha(digitColour);
        for (int row = 0; row < 7; row++) {
            for (int col = 0; col < 5; col++) {
                int bit = 16 >> col;
                boolean on = (now[row] & bit) != 0, was = (old[row] & bit) != 0 && t < 1f;
                float a = on ? (was ? 1f : e) : (was ? 1f - e : 0f);
                if (ghost) a = Math.max(a, GHOST);
                if (a <= 0.003f) continue;
                segPaint.setColor(digitColour);
                segPaint.setAlpha(Math.round(a0 * a));
                c.drawCircle(x0 + col * pitch, y0 + row * pitch, r, segPaint);
            }
        }
        return t < 1f;
    }

    /** Nixie tube: glass tube, faint stacked numerals, the lit one glowing. */
    private boolean drawNixieDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        float t = changeT(i), e = ease(t);
        float pad = dw * 0.10f;
        rf.set(ox - pad, oy - pad, ox + dw + pad, oy + dh + pad);
        // glass
        segPaint.setColor(Prefs.blend(bgColour, 0xFF000000, 0.35f));
        segPaint.setAlpha(150);
        c.drawRoundRect(rf, dw * 0.35f, dw * 0.35f, segPaint);
        segPaint.setStyle(Paint.Style.STROKE);
        segPaint.setStrokeWidth(Math.max(1f, dw * 0.02f));
        segPaint.setColor(digitColour);
        segPaint.setAlpha(45);
        c.drawRoundRect(rf, dw * 0.35f, dw * 0.35f, segPaint);
        // the fine mesh in front of the numerals
        segPaint.setAlpha(14);
        segPaint.setStrokeWidth(1f);
        for (float x = rf.left + dw * 0.12f; x < rf.right; x += dw * 0.12f) c.drawLine(x, rf.top + pad, x, rf.bottom - pad, segPaint);
        segPaint.setStyle(Paint.Style.FILL);
        float[] fit = fitText(tfLight, oy, dh, 0.82f);
        facePaint.setTextSize(fit[0]);
        facePaint.setTextAlign(Paint.Align.CENTER);
        float cx = ox + dw / 2f;
        // all ten numerals sit behind each other in a real tube
        if (ghost) {
            facePaint.setStyle(Paint.Style.STROKE);
            facePaint.setStrokeWidth(fit[0] * 0.01f);
            facePaint.setColor(digitColour);
            facePaint.setAlpha(18);
            for (int n = 0; n <= 9; n++) c.drawText(String.valueOf(n), cx, fit[1], facePaint);
            facePaint.setStyle(Paint.Style.FILL);
        }
        if (t < 1f) textGlyph(c, glyph(prevDigit[i]), cx, fit[1], 1f - e, true, fit[0]);
        textGlyph(c, glyph(digits[i]), cx, fit[1], t < 1f ? e : 1f, true, fit[0]);
        return t < 1f;
    }

    /** Flip clock: a card split across the middle; the top flap falls to show the new number. */
    private boolean drawFlipDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        float t = changeT(i), e = ease(t);
        String now = glyph(digits[i]), old = glyph(prevDigit[i]);
        float mid = oy + dh / 2f;
        if (t >= 1f) {
            flipHalf(c, now, ox, oy, dw, dh, true, 1f);
            flipHalf(c, now, ox, oy, dw, dh, false, 1f);
        } else if (e < 0.5f) {
            flipHalf(c, now, ox, oy, dw, dh, true, 1f);              // new top, revealed behind
            flipHalf(c, old, ox, oy, dw, dh, false, 1f);             // old bottom still there
            flipHalf(c, old, ox, oy, dw, dh, true, 1f - 2f * e);     // old top falling
        } else {
            flipHalf(c, now, ox, oy, dw, dh, true, 1f);
            flipHalf(c, old, ox, oy, dw, dh, false, 1f);
            flipHalf(c, now, ox, oy, dw, dh, false, 2f * e - 1f);    // new bottom landing
        }
        // the split line
        segPaint.setColor(bgColour);
        c.drawRect(ox, mid - dh * 0.008f, ox + dw, mid + dh * 0.008f, segPaint);
        return t < 1f;
    }

    private void flipHalf(Canvas c, String g, float ox, float oy, float dw, float dh, boolean top, float sy) {
        if (sy <= 0.01f) return;
        float mid = oy + dh / 2f;
        c.save();
        c.clipRect(ox, top ? oy : mid, ox + dw, top ? mid : oy + dh);
        c.scale(1f, sy, ox + dw / 2f, mid);
        // card colour: a little lighter (dark background) or darker (light background)
        float lum = (Color.red(bgColour) * 0.3f + Color.green(bgColour) * 0.59f + Color.blue(bgColour) * 0.11f) / 255f;
        segPaint.setColor(Prefs.blend(bgColour, lum < 0.5f ? 0xFFFFFFFF : 0xFF000000, 0.13f));
        rf.set(ox, oy, ox + dw, oy + dh);
        c.drawRoundRect(rf, dw * 0.08f, dw * 0.08f, segPaint);
        if (!g.isEmpty()) {
            float[] fit = fitText(tfBold, oy, dh, 0.70f);
            facePaint.setTextSize(fit[0]);
            facePaint.setTextAlign(Paint.Align.CENTER);
            facePaint.setStyle(Paint.Style.FILL);
            facePaint.setColor(digitColour);
            c.drawText(g, ox + dw / 2f, fit[1], facePaint);
        }
        if (sy < 1f) {                                             // the falling flap darkens as it turns
            segPaint.setColor(0xFF000000);
            segPaint.setAlpha(Math.round(110 * (1f - sy)));
            c.drawRect(ox, oy, ox + dw, oy + dh, segPaint);
        }
        c.restore();
    }

    // ------------------------------------------------------------------ LCARS frame

    private float lcRail(float w, float h) { return Math.min(w, h) * 0.20f; }
    private float lcBar(float w, float h) { return Math.max(4f, Math.min(w, h) * 0.045f); }
    private float lcElbow(float w, float h) { return h * 0.20f; }

    /** Area left for the digits inside the frame: left, top, right, bottom. */
    private float[] lcarsInner(float w, float h) {
        float rail = lcRail(w, h), bar = lcBar(w, h), gap = bar * 0.8f;
        return new float[]{rail + gap * 1.5f, bar + gap * 1.6f, w - gap, h - bar - gap * 1.6f};
    }

    /** Header elbow (top-left, sweeping into the top bar), a rail block, and a footer elbow. */
    private void drawLcarsFrame(Canvas c, float w, float h) {
        float rail = lcRail(w, h), bar = lcBar(w, h), elbow = lcElbow(w, h), gap = Math.max(2f, bar * 0.18f);
        float R = rail * 0.55f, r = bar * 1.2f;
        segPaint.setStyle(Paint.Style.FILL);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        String date = String.format(java.util.Locale.UK, "%1$ta %1$td %1$tb %1$tY", cal).toUpperCase(java.util.Locale.UK);

        // With music on, the header, the left rail and the footer each move as one piece
        // (the date and an AM/PM in the footer also wobble on their own inside them).
        float lx = rail - gap * 3, maxW = rail - gap * 6;

        // --- header: gold elbow, bar up to the date, then a pink end cap, label in the elbow
        facePaint.setTypeface(tfBold);
        facePaint.setStyle(Paint.Style.FILL);
        facePaint.setTextSize(bar * 1.05f);
        float dateW = facePaint.measureText(date);
        float capW = rail * 0.35f;
        float barEnd = w - capW - gap * 3 - dateW - bar * 0.6f;
        boolean hMoved = pushBody(c, B_HEAD, w / 2f, elbow / 2f, elbow);
        elbowPath(rail, bar, elbow, R, r, barEnd);
        segPaint.setColor(L_GOLD);
        c.drawPath(path, segPaint);
        facePaint.setColor(L_LAV);
        facePaint.setTextAlign(Paint.Align.RIGHT);
        float dRight = w - capW - gap * 2, dBase = bar * 0.5f - (facePaint.ascent() + facePaint.descent()) / 2f;
        boolean dMoved = pushBody(c, B_DATE, dRight - dateW / 2f, bar * 0.5f, dBase);
        c.drawText(date, dRight, dBase, facePaint);
        if (dMoved) c.restore();
        pill(c, w - capW, 0, w, bar, L_PINK, false, true);
        facePaint.setColor(L_INK);
        fitWidth("DESK CLOCK", maxW, bar * 1.1f);
        float ly = elbow - gap * 4 - bar * 0.7f;
        c.drawText("DESK CLOCK", lx, ly, facePaint);
        fitWidth("00-00", maxW, bar * 0.75f);
        c.drawText(String.format(java.util.Locale.UK, "%02d-%02d", hourNow(), minuteNow()), lx, ly + bar * 0.85f, facePaint);
        if (hMoved) c.restore();

        // --- rail block between the elbows
        boolean rMoved = pushBody(c, B_RAIL, rail / 2f, h / 2f, h - elbow - gap);
        segPaint.setColor(L_PINK);
        c.drawRect(0, elbow + gap, rail, h - elbow - gap, segPaint);
        if (rMoved) c.restore();

        // --- footer: blue elbow (mirrored), then AM/PM and battery pills, label in the elbow
        float pillW = rail * 0.55f;
        float right = w;
        String batt = battPct >= 0 ? battPct + "%" : "";
        boolean showBatt = battOn && battPct >= 0;
        float bx0 = showBatt ? right - pillW : right;
        boolean inFooter = amPm != 0 && lcFooter;
        float ax0 = inFooter ? bx0 - gap - pillW * 0.8f : bx0;
        float fEnd = ax0 - gap;
        String ap = amPm == 2 ? "PM" : "AM";
        boolean fMoved = pushBody(c, B_FOOT, w / 2f, h - elbow / 2f, h);
        c.save();
        c.scale(1f, -1f, 0, h / 2f);
        elbowPath(rail, bar, elbow, R, r, fEnd);
        segPaint.setColor(L_BLUE);
        c.drawPath(path, segPaint);
        c.restore();
        if (inFooter) {
            boolean moved = pushBody(c, B_AMPM, (ax0 + bx0 - gap) / 2f, h - bar / 2f, h);
            pillText(c, ax0, h - bar, bx0 - gap, h, L_TAN, ap, false, !showBatt);
            if (moved) c.restore();
        }
        if (showBatt) pillText(c, bx0, h - bar, right, h, battPct < 20 ? L_RED : L_MINT,
                (battCharging ? "+" : "") + batt, false, true);
        facePaint.setColor(L_INK);
        facePaint.setTextAlign(Paint.Align.RIGHT);
        fitWidth("MORNING", maxW, bar * 1.1f);
        c.drawText(isPm ? "EVENING" : "MORNING", lx, h - elbow + bar * 1.4f + gap * 3, facePaint);
        if (fMoved) c.restore();

        // --- AM/PM as a free LCARS pill wherever it was placed in settings
        if (amPm != 0 && !inFooter) {
            float ph = h * lcSize / 100f, cx = w * lcX / 100f, cy = h * lcY / 100f;
            facePaint.setTextSize(ph * 0.8f);
            float pw = facePaint.measureText(ap) + ph * 1.2f;
            boolean moved = pushBody(c, B_AMPM, cx, cy, cy + ph / 2f);
            pillText(c, cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f, L_TAN, ap, true, true);
            if (moved) c.restore();
        }
        segPaint.setColor(digitColour);
    }

    /** Elbow shape in the top-left corner: rail (width rail, height elbow) joined to a bar (height bar) up to barEnd. */
    private void elbowPath(float rail, float bar, float elbow, float R, float r, float barEnd) {
        path.reset();
        path.moveTo(0, elbow);
        path.lineTo(0, R);
        rf.set(0, 0, 2 * R, 2 * R);
        path.arcTo(rf, 180, 90);
        path.lineTo(barEnd - bar / 2f, 0);
        rf.set(barEnd - bar, 0, barEnd, bar);
        path.arcTo(rf, 270, 180);                     // rounded end of the bar
        path.lineTo(rail + r, bar);
        rf.set(rail, bar, rail + 2 * r, bar + 2 * r);
        path.arcTo(rf, 270, -90);                     // the inside curve
        path.lineTo(rail, elbow);
        path.close();
    }

    /** Text size up to maxSize that keeps text within maxW. */
    private void fitWidth(String text, float maxW, float maxSize) {
        facePaint.setTextSize(maxSize);
        float tw = facePaint.measureText(text);
        if (tw > maxW && tw > 0) facePaint.setTextSize(maxSize * maxW / tw);
    }

    private void pill(Canvas c, float l, float t, float rgt, float b, int col, boolean roundLeft, boolean roundRight) {
        segPaint.setColor(col);
        float rad = (b - t) / 2f;
        rf.set(l, t, rgt, b);
        c.drawRoundRect(rf, rad, rad, segPaint);
        if (!roundLeft) c.drawRect(l, t, l + rad, b, segPaint);
        if (!roundRight) c.drawRect(rgt - rad, t, rgt, b, segPaint);
    }

    private void pillText(Canvas c, float l, float t, float rgt, float b, int col, String text, boolean roundLeft, boolean roundRight) {
        pill(c, l, t, rgt, b, col, roundLeft, roundRight);
        facePaint.setColor(L_INK);
        facePaint.setTextAlign(Paint.Align.CENTER);
        facePaint.setTextSize((b - t) * 0.8f);
        c.drawText(text, (l + rgt) / 2f, (t + b) / 2f - (facePaint.ascent() + facePaint.descent()) / 2f, facePaint);
    }

    // ------------------------------------------------------------------ whole-face styles

    private int hourNow() { return Math.max(0, digits[0]) * 10 + Math.max(0, digits[1]); }
    private int minuteNow() { return Math.max(0, digits[2]) * 10 + Math.max(0, digits[3]); }

    /** Analogue and words fill an area instead of four digit boxes. Music moves it as one body. */
    private boolean drawWholeFace(Canvas c, float w, float h) {
        float size = Math.min(w, h) * 0.92f * digSize / 100f;
        float boxW = face == FACE_WORDS ? w * 0.94f * digSize / 100f : size;
        float boxH = face == FACE_WORDS ? h * 0.8f * digSize / 100f : size;
        float x = placeX(w, boxW), y = placeY(h, boxH);
        lastDw = size / 4f;
        boolean moved = musicOn;
        if (moved) {
            Body bd = body[1];
            float cx = x + boxW / 2f, cy = y + boxH / 2f;
            c.save();
            c.translate(bd.pos[Body.X], bd.pos[Body.Y]);
            c.rotate(bd.pos[Body.RZ] * 0.5f, cx, cy);
            float z = 1f + bd.pos[Body.Z] * 0.5f;
            c.scale(z, z, cx, cy);
        }
        boolean anim = face == FACE_ANALOGUE ? drawAnalogue(c, x, y, size) : drawWords(c, x, y, boxW, boxH);
        if (moved) c.restore();
        return anim;
    }

    private boolean drawAnalogue(Canvas c, float x, float y, float size) {
        float cx = x + size / 2f, cy = y + size / 2f, R = size / 2f;
        segPaint.setColor(digitColour);
        segPaint.setStrokeCap(Paint.Cap.ROUND);
        segPaint.setStyle(Paint.Style.STROKE);
        // minute and hour marks
        for (int k = 0; k < 60; k++) {
            boolean hr = k % 5 == 0;
            double a = Math.toRadians(k * 6);
            float r1 = R * (hr ? 0.86f : 0.92f), r2 = R * 0.97f;
            segPaint.setStrokeWidth(R * (hr ? 0.035f : 0.012f));
            segPaint.setAlpha(hr ? 230 : 110);
            c.drawLine(cx + (float) Math.sin(a) * r1, cy - (float) Math.cos(a) * r1,
                    cx + (float) Math.sin(a) * r2, cy - (float) Math.cos(a) * r2, segPaint);
        }
        if (ghost) {                                                   // numbers 12 / 3 / 6 / 9
            float[] fit = fitText(tfLight, 0, R * 0.16f, 1f);
            facePaint.setTextSize(fit[0]);
            facePaint.setTextAlign(Paint.Align.CENTER);
            facePaint.setStyle(Paint.Style.FILL);
            facePaint.setColor(digitColour);
            facePaint.setAlpha(200);
            String[] n = {"12", "3", "6", "9"};
            for (int k = 0; k < 4; k++) {
                double a = Math.toRadians(k * 90);
                float px = cx + (float) Math.sin(a) * R * 0.70f, py = cy - (float) Math.cos(a) * R * 0.70f;
                c.drawText(n[k], px, py - (facePaint.ascent() + facePaint.descent()) / 2f, facePaint);
            }
        }
        int hr = hourNow() % 12, mn = minuteNow();
        float sec = secHand ? seconds : 0f;
        float mAng = (mn + sec / 60f) * 6f, hAng = (hr + mn / 60f) * 30f;
        segPaint.setAlpha(Color.alpha(digitColour));
        hand(c, cx, cy, hAng, R * 0.52f, R * 0.07f);
        hand(c, cx, cy, mAng, R * 0.80f, R * 0.045f);
        if (secHand) {
            segPaint.setColor(blendWhite(digitColour, 0.35f));
            hand(c, cx, cy, sec * 6f, R * 0.86f, R * 0.015f);
        }
        segPaint.setStyle(Paint.Style.FILL);
        segPaint.setColor(digitColour);
        c.drawCircle(cx, cy, R * 0.05f, segPaint);
        segPaint.setStrokeCap(Paint.Cap.BUTT);
        return false;
    }

    private void hand(Canvas c, float cx, float cy, float deg, float len, float width) {
        double a = Math.toRadians(deg);
        segPaint.setStrokeWidth(width);
        c.drawLine(cx - (float) Math.sin(a) * len * 0.12f, cy + (float) Math.cos(a) * len * 0.12f,
                cx + (float) Math.sin(a) * len, cy - (float) Math.cos(a) * len, segPaint);
    }

    private static final String[] NUM = {"twelve", "one", "two", "three", "four", "five", "six", "seven", "eight",
            "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "quarter", "sixteen", "seventeen",
            "eighteen", "nineteen", "twenty"};

    private static String minutesWords(int m) {
        if (m == 15) return "quarter";
        if (m == 30) return "half";
        String w = m <= 20 ? (m == 15 ? "fifteen" : NUM[m]) : "twenty-" + NUM[m - 20];
        if (m == 20) w = "twenty";
        return m % 5 == 0 ? w : w + (m == 1 ? " minute" : " minutes");
    }

    /** "twenty-three minutes / past / ten", "quarter / to / eleven", "ten / o'clock". */
    static String timeInWords(int hour24, int minute) {
        int h = hour24 % 12;
        if (minute == 0) return NUM[h] + "\no'clock";
        if (minute <= 30) return minutesWords(minute) + "\npast\n" + NUM[h];
        return minutesWords(60 - minute) + "\nto\n" + NUM[(h + 1) % 12];
    }

    private boolean drawWords(Canvas c, float x, float y, float bw, float bh) {
        String now = timeInWords(hourNow(), minuteNow());
        if (!now.equals(wordsNow)) {
            wordsPrev = wordsNow;
            wordsNow = now;
            wordsFade = fadeOn && !wordsPrev.isEmpty() ? SystemClock.uptimeMillis() : 0;
        }
        float t = wordsFade == 0 ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - wordsFade) / (float) FADE_MS);
        if (t >= 1f) wordsFade = 0;
        if (t < 1f) wordsBlock(c, wordsPrev, x, y, bw, bh, 1f - ease(t));
        wordsBlock(c, wordsNow, x, y, bw, bh, t < 1f ? ease(t) : 1f);
        return t < 1f;
    }

    private void wordsBlock(Canvas c, String text, float x, float y, float bw, float bh, float alpha) {
        String[] lines = text.split("\n");
        facePaint.setTypeface(tfLight);
        facePaint.setTextAlign(Paint.Align.CENTER);
        facePaint.setStyle(Paint.Style.FILL);
        facePaint.setTextSize(100f);
        float widest = 1f;
        for (String l : lines) widest = Math.max(widest, facePaint.measureText(l));
        float size = Math.min(100f * bw / widest, bh / (lines.length * 1.18f));
        facePaint.setTextSize(size);
        facePaint.setColor(digitColour);
        facePaint.setAlpha(Math.round(Color.alpha(digitColour) * alpha));
        float lineH = size * 1.18f, top = y + (bh - lineH * lines.length) / 2f;
        for (int k = 0; k < lines.length; k++) {
            boolean small = lines[k].equals("past") || lines[k].equals("to") || lines[k].equals("o'clock");
            facePaint.setTextSize(small ? size * 0.6f : size);
            c.drawText(lines[k], x + bw / 2f, top + lineH * (k + 0.8f), facePaint);
        }
    }

    /** Horizontal segment with pointed ends, centred on line cy. */
    private void hSeg(Canvas c, float ox, float cy, float dw, float t, float g) {
        float h = t / 2f;
        float x1 = ox + h + g, x2 = ox + dw - h - g;
        path.reset();
        path.moveTo(x1, cy);
        path.lineTo(x1 + h, cy - h);
        path.lineTo(x2 - h, cy - h);
        path.lineTo(x2, cy);
        path.lineTo(x2 - h, cy + h);
        path.lineTo(x1 + h, cy + h);
        path.close();
        c.drawPath(path, segPaint);
    }

    /** Vertical segment with pointed ends, centred on column cx, from y1 to y2. */
    private void vSeg(Canvas c, float cx, float y1, float y2, float t, float g) {
        float h = t / 2f;
        float a = y1 + h + g, b = y2 - h - g;
        path.reset();
        path.moveTo(cx, a);
        path.lineTo(cx + h, a + h);
        path.lineTo(cx + h, b - h);
        path.lineTo(cx, b);
        path.lineTo(cx - h, b - h);
        path.lineTo(cx - h, a + h);
        path.close();
        c.drawPath(path, segPaint);
    }

    /** Thin bar along the bottom edge that fills up over each minute. */
    /**
     * Small battery outline with its fill and the % beside it, in the digit colour.
     * A lightning bolt inside means charging; two bars mean the charge limit is holding.
     */
    private void drawBattery(Canvas c, float w, float h) {
        float bh = Math.max(10f, h * battSize / 100f);     // body height
        float bw = bh * 2.0f;                              // body width
        float stroke = Math.max(1.5f, bh * 0.09f);
        float margin = h * 0.03f;
        battPaint.setTextSize(bh * 0.95f);
        String txt = battPct + "%";
        float tw = battPaint.measureText(txt);
        float gap = bh * 0.35f;
        float nub = bw * 0.07f;
        float total = bw + nub + gap + tw;
        boolean right = battPos == 1 || battPos == 3, bottom = battPos >= 2;
        float x0 = right ? w - margin - total : margin;
        float y0 = bottom ? h - margin - bh : margin;
        if (bottom && secBarOn) y0 -= Math.max(2f, h * secBarH / 100f);   // stay above the seconds bar

        int col = digitColour;
        int alpha = Math.round(Color.alpha(col) * 0.85f);

        // outline and the little terminal nub
        battPaint.setColor(col);
        battPaint.setAlpha(alpha);
        battPaint.setStyle(Paint.Style.STROKE);
        battPaint.setStrokeWidth(stroke);
        rf.set(x0 + stroke / 2, y0 + stroke / 2, x0 + bw - stroke / 2, y0 + bh - stroke / 2);
        c.drawRoundRect(rf, bh * 0.15f, bh * 0.15f, battPaint);
        battPaint.setStyle(Paint.Style.FILL);
        c.drawRect(x0 + bw, y0 + bh * 0.3f, x0 + bw + nub, y0 + bh * 0.7f, battPaint);

        // fill in proportion to the charge
        float in = stroke * 1.8f;
        float fw = (bw - 2 * in) * Math.max(0, Math.min(100, battPct)) / 100f;
        battPaint.setAlpha(Math.round(alpha * 0.55f));
        c.drawRect(x0 + in, y0 + in, x0 + in + fw, y0 + bh - in, battPaint);

        // state mark in the middle of the body
        battPaint.setAlpha(alpha);
        float cx = x0 + bw / 2f, cy = y0 + bh / 2f, s = bh * 0.32f;
        if (battCharging) {
            path.reset();                                   // lightning bolt
            path.moveTo(cx + s * 0.25f, cy - s);
            path.lineTo(cx - s * 0.55f, cy + s * 0.15f);
            path.lineTo(cx - s * 0.02f, cy + s * 0.15f);
            path.lineTo(cx - s * 0.25f, cy + s);
            path.lineTo(cx + s * 0.55f, cy - s * 0.15f);
            path.lineTo(cx + s * 0.02f, cy - s * 0.15f);
            path.close();
            battPaint.setColor(bgColour);                   // cut out of the fill so it shows on any level
            battPaint.setStyle(Paint.Style.STROKE);
            battPaint.setStrokeWidth(stroke * 1.6f);
            c.drawPath(path, battPaint);
            battPaint.setColor(col);
            battPaint.setAlpha(alpha);
            battPaint.setStyle(Paint.Style.FILL);
            c.drawPath(path, battPaint);
        } else if (battPlugged && battHeld) {
            float bar = s * 0.35f;                          // pause bars: held by the charge limit
            c.drawRect(cx - s * 0.55f, cy - s * 0.7f, cx - s * 0.55f + bar, cy + s * 0.7f, battPaint);
            c.drawRect(cx + s * 0.55f - bar, cy - s * 0.7f, cx + s * 0.55f, cy + s * 0.7f, battPaint);
        }

        // percentage
        battPaint.setTextAlign(Paint.Align.LEFT);
        float base = cy - (battPaint.ascent() + battPaint.descent()) / 2f;
        c.drawText(txt, x0 + bw + nub + gap, base, battPaint);
    }

    private void drawSecondsBar(Canvas c, float w, float h) {
        float bh = Math.max(2f, h * secBarH / 100f);
        barPaint.setColor(digitColour);
        barPaint.setAlpha(28);                                 // faint track
        c.drawRect(0, h - bh, w, h, barPaint);
        barPaint.setAlpha(170);                                // filled part
        c.drawRect(0, h - bh, w * (seconds + 1) / 60f, h, barPaint);
    }

    /** Two soft colour clouds drifting slowly, their colours turning through the rainbow. */
    private void drawAmbient(Canvas c, float w, float h) {
        double t = System.currentTimeMillis() / 1000.0;
        int alpha = Math.round(255 * 0.6f * ambientStr / 100f);
        float hue = (float) ((t / 1200.0 * 360.0) % 360.0);    // full colour cycle every 20 minutes
        float r = Math.max(w, h) * 0.65f;
        float x1 = (float) (w * (0.5 + 0.38 * Math.sin(t / 420.0)));
        float y1 = (float) (h * (0.5 + 0.38 * Math.sin(t / 530.0 + 1.0)));
        float x2 = (float) (w * (0.5 + 0.38 * Math.sin(t / 610.0 + 2.5)));
        float y2 = (float) (h * (0.5 + 0.38 * Math.cos(t / 470.0)));
        cloud(c, w, h, x1, y1, r, Color.HSVToColor(alpha, new float[]{hue, 0.85f, 1f}));
        cloud(c, w, h, x2, y2, r, Color.HSVToColor(alpha, new float[]{(hue + 140f) % 360f, 0.85f, 1f}));
    }

    private void cloud(Canvas c, float w, float h, float cx, float cy, float r, int col) {
        ambPaint.setShader(new RadialGradient(cx, cy, r, col, col & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, ambPaint);
    }

    private void drawGlow(Canvas canvas, float w, float h) {
        // Rebuild the gradient only when the size, colour or AM/PM changes.
        int key = (int) w * 31 + (int) h * 17 + (isPm ? 1 : 0);
        if (glowShaderKey != key) {
            int base = isPm ? glowPm : glowAm;
            int alpha = Math.round(255 * glowStr / 100f);
            int inner = (base & 0x00FFFFFF) | (alpha << 24);
            int mid = (base & 0x00FFFFFF) | ((alpha / 4) << 24);
            float cx = isPm ? w : 0f;   // PM: top-right, AM: bottom-left
            float cy = isPm ? 0f : h;
            float radius = Math.max(w, h) * 0.75f;
            glowPaint.setShader(new RadialGradient(cx, cy, radius,
                    new int[]{inner, mid, inner & 0x00FFFFFF},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            glowShaderKey = key;
        }
        canvas.drawRect(0, 0, w, h, glowPaint);
    }
}
