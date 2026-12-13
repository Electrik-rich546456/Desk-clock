package com.electrikrich.deskclock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * Draws HH:MM as seven-segment digits, as large as the screen allows.
 * Same segment layout as the ESP32 bedside clock (a=1 b=2 c=4 d=8 e=16 f=32 g=64).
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
    private static final float LABEL_SIZE = 0.40f; // AM/PM text size
    private static final float LABEL_GAP = 0.14f;  // space between digits and the AM/PM text

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        textPaint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.RIGHT);
    }

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private int[] digits = {-2, -2, -2, -2};  // -1 = blank, -2 = dash
    private boolean colonOn = true;
    private int amPm = 0;                     // 0 = none, 1 = AM, 2 = PM
    private int bgColour = Color.BLACK;

    private final Paint glowPaint = new Paint(Paint.DITHER_FLAG);
    private boolean glowOn = false, isPm = false;
    private int glowAm, glowPm, glowStr = 35, glowShaderKey = -1;

    public ClockView(Context c) {
        super(c);
        segPaint.setStyle(Paint.Style.FILL);
        segPaint.setColor(Color.WHITE);
    }

    public void setColours(int digitColour, int background) {
        segPaint.setColor(digitColour);
        bgColour = background;
        invalidate();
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

    /**
     * @param ampm label: 0 = none, 1 = "AM", 2 = "PM" (12-hour mode)
     * @param pm   true after midday (drives the background glow, works in 24-hour mode too)
     */
    public void setTime(int[] d, boolean colon, int ampm, boolean pm) {
        boolean changed = colon != colonOn || ampm != amPm || pm != isPm;
        for (int i = 0; i < 4; i++) {
            if (digits[i] != d[i]) { digits[i] = d[i]; changed = true; }
        }
        colonOn = colon;
        amPm = ampm;
        isPm = pm;
        if (changed) invalidate();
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

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(bgColour);
        if (glowOn) drawGlow(canvas, getWidth(), getHeight());

        float w = getWidth(), h = getHeight();

        // Width of the full "88:88" in digit-width units:
        // 4 digits + gap after digits 1 and 3 + gap, colon, gap in the middle.
        float fullW = 4f + 2f * GAP + GAP + COLON_W + GAP;
        // The AM/PM word sits under the minutes, in the spare space below the digits,
        // so the digits keep their full size. Reserve that height only when it's shown.
        float labelH = amPm != 0 ? LABEL_GAP + LABEL_SIZE : 0f;
        // Digit size stays the same whether or not the first digit is blank, so it never jumps.
        float dw = Math.min(w * 0.96f / fullW, h * 0.92f / (DIGIT_H + labelH));
        float dh = dw * DIGIT_H;
        // Keep the digits centred when there's room for the word underneath; otherwise centre both.
        float y = (h - dh) / 2f;
        if (y + dh + labelH * dw > h * 0.97f) y = (h - dh - labelH * dw) / 2f;

        // 12-hour times like " 4:55" have a blank first digit: centre only what's visible.
        boolean firstBlank = digits[0] == -1;
        float shownW = firstBlank ? fullW - 1f - GAP : fullW;
        float x = (w - shownW * dw) / 2f;

        for (int i = 0; i < 4; i++) {
            if (i == 0 && firstBlank) continue;
            drawDigit(canvas, x, y, dw, dh, digits[i]);
            x += dw;
            if (i == 1) {
                x += dw * GAP;
                if (colonOn) drawColon(canvas, x, y, dw, dh);
                x += dw * (COLON_W + GAP);
            } else if (i < 3) {
                x += dw * GAP;
            }
        }

        if (amPm != 0) {
            // "AM" / "PM" under the minutes, right edge lined up with the last digit
            textPaint.setColor(segPaint.getColor());
            textPaint.setTextSize(dw * LABEL_SIZE);
            float baseline = y + dh + dw * LABEL_GAP - textPaint.ascent();
            canvas.drawText(amPm == 2 ? "PM" : "AM", x, baseline, textPaint);
        }
    }

    private void drawColon(Canvas c, float x, float y, float dw, float dh) {
        float s = dw * SEG_T;
        float cx = x + dw * COLON_W / 2f;
        c.drawRect(cx - s / 2, y + dh * 0.30f - s / 2, cx + s / 2, y + dh * 0.30f + s / 2, segPaint);
        c.drawRect(cx - s / 2, y + dh * 0.70f - s / 2, cx + s / 2, y + dh * 0.70f + s / 2, segPaint);
    }

    private void drawDigit(Canvas c, float ox, float oy, float dw, float dh, int value) {
        int m;
        if (value >= 0 && value <= 9) m = SEGMASK[value];
        else if (value == -2) m = 0x40;
        else return;

        float t = dw * SEG_T;
        float g = dw * SEG_GAP;
        float midY = oy + dh / 2f;

        if ((m & 1) != 0)  hSeg(c, ox, oy + t / 2, dw, t, g);                 // a
        if ((m & 2) != 0)  vSeg(c, ox + dw - t / 2, oy, midY, t, g);           // b
        if ((m & 4) != 0)  vSeg(c, ox + dw - t / 2, midY, oy + dh, t, g);      // c
        if ((m & 8) != 0)  hSeg(c, ox, oy + dh - t / 2, dw, t, g);            // d
        if ((m & 16) != 0) vSeg(c, ox + t / 2, midY, oy + dh, t, g);           // e
        if ((m & 32) != 0) vSeg(c, ox + t / 2, oy, midY, t, g);                // f
        if ((m & 64) != 0) hSeg(c, ox, midY, dw, t, g);                        // g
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
}
