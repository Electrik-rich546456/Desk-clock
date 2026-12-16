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

    // AM/PM label
    private int lblX = 88, lblY = 88, lblSize = 12;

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
    private final Body[] body = new Body[4];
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
        for (int i = 0; i < 4; i++) {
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
        System.arraycopy(v, 0, bd.pending, 0, 7);
        bd.pendingAt = now + Math.max(1, Math.round(delayMs * Tune.v(Tune.STAGGER) / 100f));
    }

    /** As kick(), but the delay is exact (not scaled by the stagger setting). */
    private void kickAt(int i, long now, long delayMs, float... v) {
        Body bd = body[i];
        if (bd.pendingAt != 0) apply(bd);
        System.arraycopy(v, 0, bd.pending, 0, 7);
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
                for (int i = 0; i < 4; i++)
                    kick(i, now, (long) r(0, 15), 0, px * r(3.1f, 3.5f), 0, 0, 0, 0, r(-1, 1) * 15 * s);
                break;
            case STYLE_KNOCK:                         // each knocked its own random way, in 3D
                for (int i = 0; i < 4; i++) {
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
                for (int i = 0; i < 4; i++)
                    kick(i, now, (long) r(0, 25), 0, 0, s * r(2.2f, 2.8f), 0, 0, 0, 0);
                break;
            case STYLE_JELLY:                         // squash flat, stretch back up
                for (int i = 0; i < 4; i++)
                    kick(i, now, (long) r(0, 30), 0, px * r(0.8f, 1.2f), 0, s * r(3.5f, 5f), 0, 0, 0);
                break;
            case STYLE_RIPPLE:                        // the hit rolls across, left to right
                for (int i = 0; i < 4; i++)
                    kickAt(i, now, 1 + Math.round(i * Tune.v(Tune.RIPPLE_STEP)), 0, -px * r(2.6f, 3.2f), s * 0.8f, 0, s * r(80, 140), 0, 0);
                break;
            case STYLE_TUMBLE:                        // flip and rock in 3D
                for (int i = 0; i < 4; i++) {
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
            if (secBarOn || ambientOn) changed = true;   // these move every second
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
        if (h > w * 1.1f) animating = drawPortrait(canvas, w, h);
        else animating = drawLandscape(canvas, w, h);
        if (swelled) canvas.restore();

        if (secBarOn) drawSecondsBar(canvas, w, h);
        if (battOn && battPct >= 0) drawBattery(canvas, w, h);

        if (amPm != 0) {
            // "AM" / "PM" centred on the position chosen in settings (% of the screen)
            textPaint.setColor(digitColour);
            textPaint.setTextSize(h * lblSize / 100f / 0.72f);   // cap height ≈ 0.72 × text size
            float cx = w * lblX / 100f;
            float cy = h * lblY / 100f;
            float baseline = cy - (textPaint.ascent() + textPaint.descent()) / 2f;
            canvas.drawText(amPm == 2 ? "PM" : "AM", cx, baseline, textPaint);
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
                    square(canvas, cx, y + dh * 0.30f, s);
                    square(canvas, cx, y + dh * 0.70f, s);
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
            square(canvas, mid - dw * 0.35f, cy, s);
            square(canvas, mid + dw * 0.35f, cy, s);
        }
        return anim;
    }

    private boolean fadeDone(int i) {
        return fadeStart[i] == 0 || SystemClock.uptimeMillis() - fadeStart[i] >= FADE_MS;
    }

    private void square(Canvas c, float cx, float cy, float s) {
        segPaint.setColor(digitColour);
        c.drawRect(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2, segPaint);
    }

    /** Draw digit i at (ox, oy), fading segments that are turning on or off. Returns true if still fading. */
    private boolean drawDigit(Canvas c, int i, float ox, float oy, float dw, float dh) {
        lastDw = dw;
        if (!musicOn) return drawDigitAt(c, i, ox, oy, dw, dh);
        Body bd = body[i];
        float cx = ox + dw / 2f, cy = oy + dh / 2f;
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
        c.scale(z * (1f + 0.6f * q), z * (1f - q), cx, oy + dh);   // squash keeps its feet on the ground
        boolean r = drawDigitAt(c, i, ox, oy, dw, dh);
        c.restore();
        return r;
    }

    private boolean drawDigitAt(Canvas c, int i, float ox, float oy, float dw, float dh) {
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
