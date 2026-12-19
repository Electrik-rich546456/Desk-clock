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
    public static final String FLIP = "flip";             // old setting, read once to set ORIENT
    public static final String ORIENT = "orient";         // 0 = auto (follows how it's standing), 1 = landscape, 2 = upside down
    public static final String[] ORIENT_NAMES = {"Auto (turns with the phone)", "Landscape", "Upside down", "Portrait (hours above minutes)"};
    public static final String SHIFT = "shift";
    public static final String AUTO_ON = "autoOn";
    public static final String AUTO_MIN = "autoMin";      // % backlight in the dark (never below 1)
    public static final String AUTO_MAX = "autoMax";      // % backlight in a bright room
    public static final String DARK_LUX = "darkLux";      // sensor reading that means "dark room"
    public static final String BRIGHT_LUX = "brightLux";  // sensor reading that means "bright room"
    public static final String MANUAL_BRI = "manualBri";  // % backlight when automatic is off
    public static final String POWER_SAVE = "powerSave";
    public static final String LBL_X = "lblX";            // AM/PM label centre, % across the screen
    public static final String LBL_Y = "lblY";            // AM/PM label centre, % down the screen
    public static final String LBL_SIZE = "lblSize";      // AM/PM label height, % of screen height
    public static final String GLOW = "glow";            // AM/PM shown as a coloured glow in the background
    public static final String GLOW_AM_COL = "glowAmCol"; // AM glow, bottom-left
    public static final String GLOW_PM_COL = "glowPmCol"; // PM glow, top-right
    public static final String GLOW_STR = "glowStr";      // glow strength %
    public static final String TOD_ON = "todOn";          // digit colour changes through the day
    public static final String TOD_MORN = "todMorn";      // 06:00
    public static final String TOD_NOON = "todNoon";      // 12:00
    public static final String TOD_EVE = "todEve";        // 18:00
    public static final String TOD_NIGHT = "todNight";    // 00:00
    public static final String BG_TOD_ON = "bgTodOn";     // background colour changes through the day
    public static final String BG_MORN = "bgMorn", BG_NOON = "bgNoon", BG_EVE = "bgEve", BG_NIGHT = "bgNight";
    public static final String FADE = "fade";             // segments fade when a digit changes
    public static final String SECBAR = "secBar";         // seconds bar along the bottom
    public static final String SECBAR_H = "secBarH";      // its thickness, % of screen height
    public static final String AMBIENT = "ambient";       // slow drifting colour background
    public static final String AMBIENT_STR = "ambientStr";
    public static final String MUSIC = "music";           // react to music heard by the microphone
    public static final String MUSIC_SENS = "musicSens";  // sensitivity %
    public static final String NET_GAIN = "netGain", MIC_GAIN = "micGain";   // input gain in dB, -30..+30
    public static final String MUSIC_KNOCK = "musicKnock";// how hard bass hits knock the digits %
    public static final String MUSIC_METHOD = "musicMethod"; // 0 = projectM, 1 = audio-reactive-led-strip, 2 = mix
    public static final String MUSIC_STYLE = "musicStyle";// 0 bounce, 1 knock about 3D, 2 zoom, 3 jelly, 4 ripple, 5 tumble, 6 automatic
    public static final String MUSIC_TIMING = "musicTiming"; // 0 = hits, 1 = the beat (tempo lock), 2 = both
    public static final String[] MUSIC_TIMING_NAMES = {"Hits", "The beat (tempo lock)", "Both"};
    public static final String MUSIC_SOURCE = "musicSource"; // 0 = Wi-Fi, else the mic; 1 = Wi-Fi only; 2 = mic only
    public static final String[] MUSIC_SOURCE_NAMES = {"Automatic: Wi-Fi from the PC, else the mic", "Wi-Fi from the PC only (mic off)", "Microphone / jack only"};
    public static final String FACE = "face", FACE_GHOST = "faceGhost", FACE_SECHAND = "faceSecHand";
    // LCARS style: AM/PM in the footer bar, or a free pill at its own position (separate from the other styles)
    public static final String LC_LBL_FOOTER = "lcLblFooter", LC_LBL_X = "lcLblX", LC_LBL_Y = "lcLblY", LC_LBL_SIZE = "lcLblSize";
    public static final String[] FACE_NAMES = {"Seven-segment", "Modern thin", "Bold", "Dot matrix (LED)",
            "Nixie tubes", "Flip clock", "Neon", "Analogue", "Words", "LCARS (own colours)"};
    public static final String MUSIC_PULSE = "musicPulse";// background pulse strength %
    public static final String AUTO_UPDATE = "autoUpdate"; // check GitHub for a new release daily (~3 am)
    public static final String UPD_LAST = "updLast";       // internal: time of the last check
    public static final String GH_TOKEN = "ghToken";      // old: GitHub token from when the repo was private; removed at start-up
    public static final String WEB_ON = "webOn";         // web settings page on port 8080
    public static final String WEB_PASS = "webPass";      // optional page password ("" = none)
    public static final String CHG_ON = "chgOn";          // charge limit on/off
    public static final String CHG_STOP = "chgStop";      // stop charging at this %
    public static final String CHG_START = "chgStart";    // start charging again at this %
    public static final String CHG_PAUSED = "chgPaused";  // internal: limit is holding charging off
    public static final String BATT_ON = "battOn";        // battery gauge on the clock screen
    public static final String BATT_POS = "battPos";      // its corner: 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right
    public static final String BATT_SIZE = "battSize";    // its height, % of screen height
    public static final String DIG_X = "digX";            // digit block centre, % across the screen (50 = middle)
    public static final String DIG_Y = "digY";            // digit block centre, % down the screen
    public static final String DIG_SIZE = "digSize";      // digit size, % of the largest that fits
    public static final String[] BATT_POS_NAMES = {"Top left", "Top right", "Bottom left", "Bottom right"};

    public static final int WEB_PORT = 8080;
    public static final String WEB_USER = "admin";
    /** Starting page password. Change it from the web page or the phone's settings screen. */
    public static final String DEFAULT_WEB_PASS = "supersafeclockpasss1234";

    public final int digitCol, bgCol;
    public final boolean h24, ampm, blink, shift, autoOn, powerSave;
    public final int orient;
    public final int autoMin, autoMax, manualBri;
    public final float darkLux, brightLux;
    public final boolean webOn, chgOn, glow, autoUpdate, todOn, fade, secBar, ambient, bgTodOn;
    public final int bgMorn, bgNoon, bgEve, bgNight;
    public final int todMorn, todNoon, todEve, todNight, secBarH, ambientStr;
    public final boolean music;
    public final int netGain, micGain, musicSource;
    public final int musicSens, musicKnock, musicPulse, musicStyle, musicMethod, musicTiming;
    public final int face;
    public final boolean faceGhost, faceSecHand, lcLblFooter;
    public final int lcLblX, lcLblY, lcLblSize;
    public final int glowAmCol, glowPmCol, glowStr;
    public final int lblX, lblY, lblSize;
    public final String webPass;
    public final int chgStop, chgStart;
    public final boolean battOn;
    public final int battPos, battSize;
    public final int digX, digY, digSize;

    private Prefs(Context c, SharedPreferences p) {
        Tune.load(p);                   // advanced / super advanced music settings
        digitCol = p.getInt(DIGIT_COL, defaultColour(DIGIT_COL));
        bgCol = p.getInt(BG_COL, defaultColour(BG_COL));
        h24 = p.getBoolean(H24, DateFormat.is24HourFormat(c));
        ampm = p.getBoolean(AMPM, true);
        blink = p.getBoolean(BLINK, true);
        orient = clamp(p.getInt(ORIENT, p.getBoolean(FLIP, false) ? 2 : 0), 0, 3);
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
        lblX = clamp(p.getInt(LBL_X, 88), 0, 100);       // default: under the minutes
        lblY = clamp(p.getInt(LBL_Y, 88), 0, 100);
        lblSize = clamp(p.getInt(LBL_SIZE, 12), 3, 40);
        glow = p.getBoolean(GLOW, false);
        glowAmCol = p.getInt(GLOW_AM_COL, defaultColour(GLOW_AM_COL));
        glowPmCol = p.getInt(GLOW_PM_COL, defaultColour(GLOW_PM_COL));
        glowStr = clamp(p.getInt(GLOW_STR, 35), 1, 100);
        autoUpdate = p.getBoolean(AUTO_UPDATE, true);
        todOn = p.getBoolean(TOD_ON, false);
        todMorn = p.getInt(TOD_MORN, defaultColour(TOD_MORN));
        todNoon = p.getInt(TOD_NOON, defaultColour(TOD_NOON));
        todEve = p.getInt(TOD_EVE, defaultColour(TOD_EVE));
        todNight = p.getInt(TOD_NIGHT, defaultColour(TOD_NIGHT));
        bgTodOn = p.getBoolean(BG_TOD_ON, false);
        bgNight = p.getInt(BG_NIGHT, defaultColour(BG_NIGHT));
        bgMorn = p.getInt(BG_MORN, defaultColour(BG_MORN));
        bgNoon = p.getInt(BG_NOON, defaultColour(BG_NOON));
        bgEve = p.getInt(BG_EVE, defaultColour(BG_EVE));
        fade = p.getBoolean(FADE, true);
        music = p.getBoolean(MUSIC, false);
        musicSens = clamp(p.getInt(MUSIC_SENS, 50), 1, 100);
        netGain = clamp(p.getInt(NET_GAIN, 0), -30, 30);
        micGain = clamp(p.getInt(MIC_GAIN, 0), -30, 30);
        musicKnock = clamp(p.getInt(MUSIC_KNOCK, 50), 1, 100);
        musicPulse = clamp(p.getInt(MUSIC_PULSE, 40), 0, 100);
        musicStyle = clamp(p.getInt(MUSIC_STYLE, 1), 0, 6);
        musicMethod = clamp(p.getInt(MUSIC_METHOD, 0), 0, 2);
        musicTiming = clamp(p.getInt(MUSIC_TIMING, 0), 0, 2);
        musicSource = clamp(p.getInt(MUSIC_SOURCE, 0), 0, 2);
        face = clamp(p.getInt(FACE, 0), 0, FACE_NAMES.length - 1);
        faceGhost = p.getBoolean(FACE_GHOST, false);
        faceSecHand = p.getBoolean(FACE_SECHAND, true);
        lcLblFooter = p.getBoolean(LC_LBL_FOOTER, true);
        lcLblX = clamp(p.getInt(LC_LBL_X, 90), 0, 100);
        lcLblY = clamp(p.getInt(LC_LBL_Y, 78), 0, 100);
        lcLblSize = clamp(p.getInt(LC_LBL_SIZE, 9), 3, 40);
        secBar = p.getBoolean(SECBAR, false);
        secBarH = clamp(p.getInt(SECBAR_H, 1), 1, 10);
        ambient = p.getBoolean(AMBIENT, false);
        ambientStr = clamp(p.getInt(AMBIENT_STR, 25), 1, 100);
        webOn = p.getBoolean(WEB_ON, true);
        webPass = p.getString(WEB_PASS, DEFAULT_WEB_PASS);
        chgOn = p.getBoolean(CHG_ON, false);
        int stop = clamp(p.getInt(CHG_STOP, 80), 30, 100);
        int start = clamp(p.getInt(CHG_START, 60), 20, 95);
        if (start > stop - 5) start = stop - 5;
        chgStop = stop;
        chgStart = start;
        battOn = p.getBoolean(BATT_ON, true);
        battPos = clamp(p.getInt(BATT_POS, 0), 0, 3);
        battSize = clamp(p.getInt(BATT_SIZE, 6), 3, 15);
        digX = clamp(p.getInt(DIG_X, 50), 0, 100);
        digY = clamp(p.getInt(DIG_Y, 50), 0, 100);
        digSize = clamp(p.getInt(DIG_SIZE, 100), 40, 100);
    }

    public static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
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

    /** Digit colour right now: the fixed colour, or blended through the day (00, 06, 12, 18 h). */
    public int digitColourNow(java.util.Calendar now) {
        return todOn ? throughDay(now, todNight, todMorn, todNoon, todEve) : digitCol;
    }

    /** Background colour right now: the fixed colour, or blended through the day the same way. */
    public int bgColourNow(java.util.Calendar now) {
        return bgTodOn ? throughDay(now, bgNight, bgMorn, bgNoon, bgEve) : bgCol;
    }

    private static int throughDay(java.util.Calendar now, int night, int morn, int noon, int eve) {
        float hours = now.get(java.util.Calendar.HOUR_OF_DAY) + now.get(java.util.Calendar.MINUTE) / 60f;
        int[] stops = {night, morn, noon, eve, night};
        int i = (int) (hours / 6f);
        float t = (hours - i * 6f) / 6f;
        return blend(stops[i], stops[i + 1], t);
    }

    /** Every colour setting and its default, in one place (used by the loaders and the "Default" buttons). */
    public static final String[] COLOUR_KEYS = {DIGIT_COL, BG_COL, TOD_NIGHT, TOD_MORN, TOD_NOON, TOD_EVE,
            BG_NIGHT, BG_MORN, BG_NOON, BG_EVE, GLOW_AM_COL, GLOW_PM_COL};

    public static int defaultColour(String key) {
        switch (key) {
            case DIGIT_COL: return 0xFFFFFFFF;
            case BG_COL: return 0xFF000000;
            case TOD_MORN: return 0xFF7FD4FF;    // cool morning blue
            case TOD_NOON: return 0xFFFFFFFF;    // midday white
            case TOD_EVE: return 0xFFFFB347;     // evening amber
            case TOD_NIGHT: return 0xFF4DA3FF;   // night blue
            case BG_NIGHT: return 0xFF000000;    // black at night
            case BG_MORN: return 0xFF14202E;     // dark dawn blue
            case BG_NOON: return 0xFFD0DDD0;     // light by day
            case BG_EVE: return 0xFF2E1A0E;      // dark warm evening
            case GLOW_AM_COL: return 0xFFFFD24A; // sunrise yellow
            case GLOW_PM_COL: return 0xFFFF7A1A; // evening orange
            default: return 0xFFFFFFFF;
        }
    }

    public static int blend(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    public static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
