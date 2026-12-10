package com.electrikrich.deskclock;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.DateFormat;

/** All settings, stored on the phone with SharedPreferences. */
public final class Prefs {

    public static final String FILE = "clock";

    // keys
    public static final String DIGIT_COL = "digitCol";
    public static final String BG_COL = "bgCol";
    public static final String H24 = "h24";
    public static final String AMPM = "ampm";
    public static final String BLINK = "blink";
    public static final String FLIP = "flip";
    public static final String SHIFT = "shift";
    public static final String AUTO_ON = "autoOn";
    public static final String AUTO_MIN = "autoMin";      // % backlight in the dark (never below 1)
    public static final String AUTO_MAX = "autoMax";      // % backlight in a bright room
    public static final String DARK_LUX = "darkLux";      // sensor reading that means "dark room"
    public static final String BRIGHT_LUX = "brightLux";  // sensor reading that means "bright room"
    public static final String MANUAL_BRI = "manualBri";  // % backlight when automatic is off
    public static final String POWER_SAVE = "powerSave";

    public final int digitCol, bgCol;
    public final boolean h24, ampm, blink, flip, shift, autoOn, powerSave;
    public final int autoMin, autoMax, manualBri;
    public final float darkLux, brightLux;

    private Prefs(Context c, SharedPreferences p) {
        digitCol = p.getInt(DIGIT_COL, 0xFFFFFFFF);
        bgCol = p.getInt(BG_COL, 0xFF000000);
        h24 = p.getBoolean(H24, DateFormat.is24HourFormat(c));
        ampm = p.getBoolean(AMPM, true);
        blink = p.getBoolean(BLINK, true);
        flip = p.getBoolean(FLIP, false);
        shift = p.getBoolean(SHIFT, true);
        autoOn = p.getBoolean(AUTO_ON, true);
        autoMin = Math.max(1, p.getInt(AUTO_MIN, 3));
        autoMax = Math.max(autoMin, p.getInt(AUTO_MAX, 100));
        manualBri = Math.max(1, p.getInt(MANUAL_BRI, 60));
        powerSave = p.getBoolean(POWER_SAVE, false);
        float d = p.getFloat(DARK_LUX, 0f);
        float b = p.getFloat(BRIGHT_LUX, 150f);
        if (b < d + 1f) b = d + 1f;
        darkLux = d;
        brightLux = b;
    }

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static Prefs load(Context c) {
        return new Prefs(c, sp(c));
    }

    /**
     * Backlight % for a light reading. Uses a log scale because the eye sees light that way,
     * so the clock dims smoothly in proportion to the room and never drops below autoMin.
     */
    public float brightnessFor(float lux) {
        double lo = Math.log10(darkLux + 1.0), hi = Math.log10(brightLux + 1.0);
        double t = (Math.log10(Math.max(0f, lux) + 1.0) - lo) / Math.max(0.05, hi - lo);
        if (t < 0) t = 0;
        if (t > 1) t = 1;
        return (float) (autoMin + t * (autoMax - autoMin));
    }

    public static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
