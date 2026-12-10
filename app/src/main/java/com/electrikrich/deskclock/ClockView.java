package com.electrikrich.deskclock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private int[] digits = {-2, -2, -2, -2};  // -1 = blank, -2 = dash
    private boolean colonOn = true;
    private int amPm = 0;                     // 0 = none, 1 = AM, 2 = PM
    private int bgColour = Color.BLACK;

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

    public void setTime(int[] d, boolean colon, int ampm) {
        boolean changed = colon != colonOn || ampm != amPm;
        for (int i = 0; i < 4; i++) {
            if (digits[i] != d[i]) { digits[i] = d[i]; changed = true; }
        }
        colonOn = colon;
        amPm = ampm;
        if (changed) invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(bgColour);

        float w = getWidth(), h = getHeight();
        // total width in digit-width units: 4 digits, 2 gaps, colon area
        float unitsW = 4f + 2f * GAP + COLON_W + 2f * GAP;
        // leave room under the digits for the AM/PM dot row
        float dw = Math.min(w * 0.96f / unitsW, h * 0.92f / DIGIT_H);
        float dh = dw * DIGIT_H;
        float totalW = dw * unitsW;
        float x = (w - totalW) / 2f;
        float y = (h - dh) / 2f;

        for (int i = 0; i < 4; i++) {
            drawDigit(canvas, x, y, dw, dh, digits[i]);
            x += dw + dw * GAP;
            if (i == 1) {
                if (colonOn) drawColon(canvas, x, y, dw, dh);
                x += dw * (COLON_W + GAP);
            }
        }

        if (amPm != 0) {
            // small indicator dot next to the last digit: top = AM, bottom = PM
            float r = dw * SEG_T * 0.45f;
            float cx = x - dw * GAP / 2f + r * 0.4f;
            float cy = (amPm == 1) ? y + r : y + dh - r;
            if (cx + r <= w) canvas.drawCircle(cx, cy, r, segPaint);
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
