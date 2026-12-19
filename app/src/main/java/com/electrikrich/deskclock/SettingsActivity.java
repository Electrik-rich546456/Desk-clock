package com.electrikrich.deskclock;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

/**
 * Settings screen, opened by long-pressing the clock. Everything is saved as soon as it changes.
 *
 * Laid out like the web page: one card per topic, each folds open/closed with a tap on its title,
 * and which ones are open is remembered. Colour pickers stay folded until tapped. The top card
 * shows live battery and phone details.
 */
public class SettingsActivity extends Activity implements SensorEventListener {

    private static final int[] SWATCHES = {
            0xFFFFFFFF, 0xFFFF2020, 0xFFFF8000, 0xFFFFD000, 0xFF30E030,
            0xFF00E0E0, 0xFF3080FF, 0xFFB050FF, 0xFFFF40A0, 0xFF808080, 0xFF000000
    };

    // look (matches the web page)
    private static final int C_BG = 0xFF0E1013, C_CARD = 0xFF171A20, C_LINE = 0xFF272C36,
            C_TEXT = 0xFFE9EBF0, C_MUTED = 0xFF8A92A3, C_ACC = 0xFF4DA3FF;

    private static final String UI_FILE = "ui";         // which cards are open (kept apart from clock settings)

    private SharedPreferences sp, ui;
    private LinearLayout page;
    private LinearLayout list;                          // the card currently being filled
    private float dp;
    private final Handler handler = new Handler();

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float lux = -1f;
    private TextView lightNow, calibText;

    // live battery & phone rows
    private TextView vLevel, vCell, vRest, vState, vSource, vHealth, vBattT, vCpu, vLimit, vBright, vWeb;
    private TextView chgStatus;

    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            refreshLive();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = Prefs.sp(this);
        ui = getSharedPreferences(UI_FILE, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_BG);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(12), px(12), px(12), px(24));
        scroll.addView(page);
        setContentView(scroll);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        Prefs p = Prefs.load(this);

        LinearLayout head = row();
        TextView title = text("Desk Clock", 20, C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(text("v" + Prefs.version(this), 14, C_MUTED));
        head.setPadding(px(4), 0, px(4), px(10));
        page.addView(head);

        // ---- Battery & phone (live) ----
        card("Battery & phone", true);
        vLevel = info("Battery level");
        vCell = info("Cell voltage");
        vRest = info("Resting voltage");
        vState = info("State");
        vSource = info("Power source");
        vHealth = info("Health");
        vBattT = info("Battery temp");
        vCpu = info("CPU temp");
        vLimit = info("Charge limit");
        vBright = info("Clock brightness");
        vWeb = info("Web page");
        hint("Updates every 2 seconds. The battery % settles after a full charge and discharge or two; "
                + "the resting voltage is the most honest guide (about 4.1 V full, 3.7 V half, 3.4 V low).");

        // ---- Colours ----
        card("Colours", false);
        colourPicker("Digits", Prefs.DIGIT_COL, p.digitCol);
        colourPicker("Background", Prefs.BG_COL, p.bgCol);
        toggle("Change colour through the day", "Blends between the four colours below", Prefs.TOD_ON, p.todOn);
        colourPicker("Night (midnight)", Prefs.TOD_NIGHT, p.todNight);
        colourPicker("Morning (6 am)", Prefs.TOD_MORN, p.todMorn);
        colourPicker("Midday (12 noon)", Prefs.TOD_NOON, p.todNoon);
        colourPicker("Evening (6 pm)", Prefs.TOD_EVE, p.todEve);
        toggle("Background changes through the day", "Blends between these four instead of using \"Background\"", Prefs.BG_TOD_ON, p.bgTodOn);
        colourPicker("Background night (midnight)", Prefs.BG_NIGHT, p.bgNight);
        colourPicker("Background morning (6 am)", Prefs.BG_MORN, p.bgMorn);
        colourPicker("Background midday (12 noon)", Prefs.BG_NOON, p.bgNoon);
        colourPicker("Background evening (6 pm)", Prefs.BG_EVE, p.bgEve);
        list.addView(button("All colours back to default", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                SharedPreferences.Editor e = sp.edit();
                for (String k : Prefs.COLOUR_KEYS) e.remove(k);   // removed = default
                e.apply();
                recreate();
            }
        }));
        hint("Each colour also has a \"Default colour\" button when you tap it open. "
                + "\"All colours\" includes the AM / PM glow colours.");

        // ---- Clock style ----
        card("Clock style", true);
        spinner("How the time looks", Prefs.FACE, Prefs.FACE_NAMES, p.face);
        hint("Seven-segment, Modern thin, Bold, Dot matrix, Nixie tubes, Flip clock and Neon use the digit position, "
                + "size, colours and music movement as before. Analogue and Words use the same position and size; "
                + "with music on they move as one.");
        toggle("Show the unlit parts", "Faint unlit segments / LEDs, all ten numerals inside a nixie tube, "
                + "numbers on the analogue face", Prefs.FACE_GHOST, p.faceGhost);
        toggle("Analogue: second hand", null, Prefs.FACE_SECHAND, p.faceSecHand);
        toggle("LCARS: AM / PM in the footer bar", "Off: a free AM / PM pill you place with the three sliders below. "
                + "It has its own place, separate from the other styles", Prefs.LC_LBL_FOOTER, p.lcLblFooter);
        slider("LCARS AM / PM across", "0 = left edge, 100 = right edge", Prefs.LC_LBL_X, Math.max(1, p.lcLblX), 1, 100, "%");
        slider("LCARS AM / PM down", "0 = top, 100 = bottom", Prefs.LC_LBL_Y, Math.max(1, p.lcLblY), 1, 100, "%");
        slider("LCARS AM / PM size", "% of screen height", Prefs.LC_LBL_SIZE, p.lcLblSize, 3, 40, "%");

        // ---- Clock face ----
        card("Clock face", false);
        slider("Digits across", "Centre of the digits. 50 = middle, lower moves them left", Prefs.DIG_X, p.digX, 0, 100, "%");
        slider("Digits down", "50 = middle", Prefs.DIG_Y, p.digY, 0, 100, "%");
        slider("Digit size", "% of the largest that fits. Make room for AM / PM", Prefs.DIG_SIZE, p.digSize, 40, 100, "%");
        divider();
        toggle("24-hour clock", null, Prefs.H24, p.h24);
        toggle("Show AM / PM", "12-hour mode only", Prefs.AMPM, p.ampm);
        slider("AM / PM across", "0 = left edge, 100 = right edge", Prefs.LBL_X, Math.max(1, p.lblX), 1, 100, "%");
        slider("AM / PM down", "0 = top, 100 = bottom", Prefs.LBL_Y, Math.max(1, p.lblY), 1, 100, "%");
        slider("AM / PM size", "% of screen height", Prefs.LBL_SIZE, p.lblSize, 3, 40, "%");
        toggle("Blinking colon", null, Prefs.BLINK, p.blink);
        spinner("Orientation", Prefs.ORIENT, Prefs.ORIENT_NAMES, p.orient);
        toggle("Move digits slightly each minute", "Stops screen burn-in", Prefs.SHIFT, p.shift);
        divider();
        toggle("Battery gauge", "Small battery with % in a corner. A bolt means charging, two bars mean the charge limit is holding",
                Prefs.BATT_ON, p.battOn);
        spinner("Gauge corner", Prefs.BATT_POS, Prefs.BATT_POS_NAMES, p.battPos);
        slider("Gauge size", "% of screen height", Prefs.BATT_SIZE, p.battSize, 3, 15, "%");

        // ---- Glow & effects ----
        card("Glow & effects", false);
        toggle("AM / PM glow", "PM glows top-right, AM bottom-left. Works in 24-hour mode too", Prefs.GLOW, p.glow);
        colourPicker("AM glow", Prefs.GLOW_AM_COL, p.glowAmCol);
        colourPicker("PM glow", Prefs.GLOW_PM_COL, p.glowPmCol);
        slider("Glow strength", null, Prefs.GLOW_STR, p.glowStr, 1, 100, "%");
        divider();
        toggle("Smooth digit changes", "Segments fade", Prefs.FADE, p.fade);
        toggle("Seconds bar", "Along the bottom", Prefs.SECBAR, p.secBar);
        slider("Seconds bar thickness", "% of screen height", Prefs.SECBAR_H, p.secBarH, 1, 10, "%");
        toggle("Ambient background", "Slow drifting colour", Prefs.AMBIENT, p.ambient);
        slider("Ambient strength", null, Prefs.AMBIENT_STR, p.ambientStr, 1, 100, "%");

        // ---- Music ----
        card("Music", false);
        toggle("React to music", "Listens to the sound from the PC (Wi-Fi) and / or the microphone, as set below. Nothing is recorded or sent", Prefs.MUSIC, p.music);
        slider("Sensitivity", null, Prefs.MUSIC_SENS, p.musicSens, 1, 100, "%");
        slider("Input gain: Wi-Fi from the PC", "Boost or cut the sound before it's analysed. Aim for loud parts "
                + "around -6 to -3 dB on the input level, never \"CLIPPING\"", Prefs.NET_GAIN, p.netGain, -30, 30, " dB");
        slider("Input gain: microphone / jack", null, Prefs.MIC_GAIN, p.micGain, -30, 30, " dB");
        spinner("Listen to", Prefs.MUSIC_SOURCE, Prefs.MUSIC_SOURCE_NAMES, p.musicSource);
        spinner("Analysis", Prefs.MUSIC_METHOD, new String[]{"projectM", "LED strip", "Mix"}, p.musicMethod);
        hint("projectM: punchy hits. LED strip: follows the overall energy. Mix: projectM hits move the digits, "
                + "the LED strip's energy drives the glow.");
        spinner("Movement", Prefs.MUSIC_STYLE, new String[]{"Bounce together", "Knock about 3D", "Zoom pulse",
                "Jelly", "Ripple", "Tumble", "Automatic"}, p.musicStyle);
        spinner("Move the digits on", Prefs.MUSIC_TIMING, Prefs.MUSIC_TIMING_NAMES, p.musicTiming);
        hint("Hits: whenever the bass jumps. The beat: works out the tempo (70-200 BPM) and moves on every beat, "
                + "beat 1 of the bar harder. Both: the beat plus big hits in between. Timing settings are in Music: advanced.");
        slider("Movement strength", null, Prefs.MUSIC_KNOCK, p.musicKnock, 1, 100, "%");
        slider("Background pulse", null, Prefs.MUSIC_PULSE, Math.max(1, p.musicPulse), 1, 100, "%");

        // ---- Music: advanced / super advanced (built from the Tune table, like projectM's long settings lists) ----
        Tune.load(sp);
        tuneCard("Music: advanced", Tune.ADV,
                "Fine control of what counts as a beat and how the digits move. Defaults are the normal settings; "
                        + "\"Reset\" puts them back. Changes show on the clock straight away.");
        tuneCard("Music: super advanced", Tune.SUPER,
                "The analysis itself: projectM's loudness rates, the LED-strip project's filters, the noise gate and "
                        + "how sound is captured. Easy to make it stop reacting - use Reset if it goes quiet.");

        // ---- Brightness ----
        card("Brightness", false);
        if (lightSensor == null) hint("No light sensor found on this phone.");
        toggle("Automatic brightness", "Follows the light sensor, in proportion to the room", Prefs.AUTO_ON, p.autoOn);
        lightNow = info("Light now");
        slider("Darkest", "Lights off. Stays visible", Prefs.AUTO_MIN, p.autoMin, 1, 100, "%");
        slider("Brightest", null, Prefs.AUTO_MAX, p.autoMax, 1, 100, "%");
        calibText = hint("");
        updateCalibText();
        LinearLayout calRow = row();
        calRow.addView(button("Set dark now", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (lux >= 0) { sp.edit().putFloat(Prefs.DARK_LUX, lux).apply(); updateCalibText(); }
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        calRow.addView(button("Set bright now", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (lux >= 0) { sp.edit().putFloat(Prefs.BRIGHT_LUX, lux).apply(); updateCalibText(); }
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        list.addView(calRow);
        hint("Press \"Set dark now\" with the lights off and \"Set bright now\" with them on.");
        slider("Brightness when automatic is off", null, Prefs.MANUAL_BRI, p.manualBri, 1, 100, "%");

        // ---- Charge limit ----
        card("Charge limit", false);
        if (!ChargeLimiter.supported()) {
            hint("Not available on this phone (no charging switch found).");
        } else {
            toggle("Limit charging", "Keeps the battery part-charged so it lasts longer on a charger all the time. Needs root",
                    Prefs.CHG_ON, p.chgOn);
            slider("Stop charging at", null, Prefs.CHG_STOP, p.chgStop, 30, 100, "%");
            slider("Start again at", "At least 5% lower", Prefs.CHG_START, p.chgStart, 20, 95, "%");
            chgStatus = info("Status");
        }

        // ---- Power saving ----
        card("Power saving", false);
        toggle("Turn off radios at start", "Mobile, Bluetooth, GPS and NFC. Wi-Fi stays on. Mostly needs root",
                Prefs.POWER_SAVE, p.powerSave);
        final TextView report = hint(Live.powerReport);
        report.setTypeface(Typeface.MONOSPACE);
        list.addView(button("Apply power saving now", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                report.setText("Working... (allow root if asked)");
                PowerSaver.apply(SettingsActivity.this, new PowerSaver.Callback() {
                    @Override public void done(final String r) {
                        Live.powerReport = r;
                        runOnUiThread(new Runnable() {
                            @Override public void run() { report.setText(r); }
                        });
                    }
                });
            }
        }), list.getChildCount() - 1);

        // ---- Updates ----
        card("Updates", false);
        toggle("Update automatically", "Checks GitHub once a day, about 3 am", Prefs.AUTO_UPDATE, p.autoUpdate);
        final TextView upd = hint(Live.updateNote);
        list.addView(button("Check for updates now", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                upd.setText("Checking...");
                new Thread(new Runnable() {
                    @Override public void run() {
                        Updater.checkAndInstall(SettingsActivity.this, true);
                        runOnUiThread(new Runnable() {
                            @Override public void run() { upd.setText(Live.updateNote); }
                        });
                    }
                }).start();
            }
        }), list.getChildCount() - 1);

        // ---- Web page ----
        card("Web settings page", false);
        toggle("Web settings page", "On your Wi-Fi, port " + Prefs.WEB_PORT, Prefs.WEB_ON, p.webOn);
        hint(p.webPass.length() == 0
                ? "No password set - anyone on your network can change the clock."
                : "User name: " + Prefs.WEB_USER + ". Change or remove the password on the web page.");
        list.addView(button("Reset web password to the default", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString(Prefs.WEB_PASS, Prefs.DEFAULT_WEB_PASS).apply();
                android.widget.Toast.makeText(SettingsActivity.this,
                        "Password reset to " + Prefs.DEFAULT_WEB_PASS, android.widget.Toast.LENGTH_LONG).show();
            }
        }));

        // ---- Phone ----
        card("Phone", false);
        list.addView(button("Choose home app", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String action = Build.VERSION.SDK_INT >= 21 ? Settings.ACTION_HOME_SETTINGS : Settings.ACTION_SETTINGS;
                try { startActivity(new Intent(action)); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            }
        }));
        list.addView(button("Android settings", false, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        }));

        Button back = button("Back to clock", true, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(6);
        page.addView(back, lp);
    }

    // ------------------------------------------------------------------ live details

    private void refreshLive() {
        Status s = Status.read(this);
        int pct = s.percent();
        vLevel.setText(pct < 0 ? "-" : pct + "%");
        vCell.setText(volts(s.cellMv()));
        int rest = Status.restingMv();
        vRest.setText(rest > 0 ? volts(rest) : "Not available on this kernel");
        vState.setText(s.stateText(this));
        vSource.setText(s.pluggedText());
        vHealth.setText(s.healthText(this));
        vBattT.setText(s.tempTenths <= -1000 ? "-" : String.format(Locale.UK, "%.1f °C", s.tempTenths / 10f));
        float cpu = Status.cpuTemp();
        vCpu.setText(Float.isNaN(cpu) ? "Not available" : String.format(Locale.UK, "%.0f °C", cpu));
        String note = Live.chargeNote.length() == 0 ? "Checked once a minute" : Live.chargeNote;
        vLimit.setText(Prefs.load(this).chgOn ? note : "Off - normal charging");
        if (chgStatus != null) chgStatus.setText(note);
        vBright.setText(Live.backlight < 0 ? "-" : Math.round(Live.backlight) + "%");
        String addr = Status.webAddress(this);
        vWeb.setText(addr == null ? "Connect to Wi-Fi" : addr);
    }

    private static String volts(int mv) {
        return mv <= 0 ? "-" : String.format(Locale.UK, "%.3f V", mv / 1000f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (lightSensor != null) sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_UI);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (lightSensor != null) sensorManager.unregisterListener(this);
        handler.removeCallbacks(refresher);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        lux = e.values[0];
        Prefs p = Prefs.load(this);
        lightNow.setText(String.format(Locale.UK, "%.0f lux  →  %.0f%%",
                lux, p.autoOn ? p.brightnessFor(lux) : (float) p.manualBri));
    }

    @Override
    public void onAccuracyChanged(Sensor s, int a) { }

    private void updateCalibText() {
        Prefs p = Prefs.load(this);
        calibText.setText(String.format(Locale.UK, "Dark room = %.0f lux,  bright room = %.0f lux", p.darkLux, p.brightLux));
    }

    // ------------------------------------------------------------------ building blocks

    private int px(float v) { return (int) (v * dp + 0.5f); }

    private TextView text(String s, int size, int colour) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        return t;
    }

    private GradientDrawable rounded(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(px(radiusDp));
        if (stroke != 0) d.setStroke(px(1), stroke);
        return d;
    }

    @SuppressWarnings("deprecation")
    private static void background(View v, android.graphics.drawable.Drawable d) {
        if (Build.VERSION.SDK_INT >= 16) v.setBackground(d);
        else v.setBackgroundDrawable(d);
    }

    /** Starts a new folding card. Its open/closed state is remembered between visits. */
    private void card(final String name, boolean openByDefault) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        background(c, rounded(C_CARD, C_LINE, 12));
        c.setPadding(px(14), 0, px(14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(12);
        page.addView(c, lp);

        LinearLayout head = row();
        head.setPadding(0, px(14), 0, px(14));
        TextView t = text(name.toUpperCase(Locale.UK), 13, C_MUTED);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 21) t.setLetterSpacing(0.08f);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView arrow = text("", 14, C_MUTED);
        head.addView(arrow);
        c.addView(head);

        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, 0, px(10));
        c.addView(body);

        final String key = "open_" + name;
        boolean open = ui.getBoolean(key, openByDefault);
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        arrow.setText(open ? "▾" : "▸");
        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nowOpen = body.getVisibility() != View.VISIBLE;
                body.setVisibility(nowOpen ? View.VISIBLE : View.GONE);
                arrow.setText(nowOpen ? "▾" : "▸");
                ui.edit().putBoolean(key, nowOpen).apply();
            }
        });
        list = body;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private void divider() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1));
        lp.topMargin = px(8);
        lp.bottomMargin = px(8);
        list.addView(v, lp);
    }

    /** Small grey explanation line. */
    private TextView hint(String s) {
        TextView t = text(s, 12, C_MUTED);
        t.setPadding(0, px(2), 0, px(6));
        list.addView(t);
        return t;
    }

    /** "Label ........ value" row for live details. Returns the value view. */
    private TextView info(String label) {
        LinearLayout r = row();
        r.setPadding(0, px(5), 0, px(5));
        r.addView(text(label, 14, C_MUTED), new LinearLayout.LayoutParams(px(130), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text("-", 14, C_TEXT);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        list.addView(r);
        return v;
    }

    /** Label (with optional grey hint underneath) on the left, control on the right. */
    private LinearLayout labelled(String label, String hintText, View control) {
        LinearLayout r = row();
        r.setPadding(0, px(8), 0, px(8));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 15, C_TEXT));
        if (hintText != null) {
            TextView h = text(hintText, 12, C_MUTED);
            h.setPadding(0, px(1), px(8), 0);
            texts.addView(h);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (control != null) r.addView(control);
        list.addView(r);
        return r;
    }

    private void toggle(String label, String hintText, final String key, boolean value) {
        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                sp.edit().putBoolean(key, on).apply();
            }
        });
        labelled(label, hintText, sw);
    }

    private void slider(String label, String hintText, final String key, int value, final int min, int max, final String unit) {
        final TextView v = text(value + unit, 14, C_MUTED);
        labelled(label, hintText, v);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(Math.max(0, value - min));
        s.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar bar, int p, boolean user) {
                v.setText((p + min) + unit);
                if (user) sp.edit().putInt(key, p + min).apply();
            }
        });
        list.addView(s);
    }

    private void spinner(String label, final String key, String[] options, int value) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, options);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(Math.max(0, Math.min(options.length - 1, value)), false);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (sp.getInt(key, -1) != pos) sp.edit().putInt(key, pos).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        labelled(label, null, s);
    }

    private void tuneCard(String name, final int level, String intro) {
        card(name, false);
        hint(intro);
        // keep each group together, in the order the groups first appear
        java.util.ArrayList<String> groups = new java.util.ArrayList<String>();
        for (Tune.P q : Tune.ALL) if (q.level == level && !groups.contains(q.group)) groups.add(q.group);
        java.util.ArrayList<Integer> order = new java.util.ArrayList<Integer>();
        for (String g : groups) for (int i = 0; i < Tune.ALL.length; i++) if (Tune.ALL[i].level == level && Tune.ALL[i].group.equals(g)) order.add(i);
        String group = null;
        for (int i : order) {
            final Tune.P p = Tune.ALL[i];
            if (!p.group.equals(group)) {
                group = p.group;
                TextView g = text(group, 13, C_ACC);
                g.setTypeface(Typeface.DEFAULT_BOLD);
                g.setPadding(0, px(14), 0, px(2));
                list.addView(g);
            }
            final String key = "t_" + p.key;
            float value = Tune.v(i);
            if (p.opts != null) {
                Spinner sel = new Spinner(this);
                ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, p.opts);
                ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                sel.setAdapter(ad);
                sel.setSelection(Math.round(value), false);
                sel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        if (Math.round(sp.getFloat(key, p.def)) != pos) sp.edit().putFloat(key, pos).apply();
                    }
                    @Override public void onNothingSelected(AdapterView<?> parent) { }
                });
                labelled(p.label, p.help, sel);
                continue;
            }
            final TextView v = text(Tune.fmt(p, value), 14, value == p.def ? C_MUTED : C_ACC);
            labelled(p.label, p.help, v);
            final int steps = Math.round((p.max - p.min) / p.step);
            SeekBar bar = new SeekBar(this);
            bar.setMax(steps);
            bar.setProgress(Math.round((value - p.min) / p.step));
            bar.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override public void onProgressChanged(SeekBar b, int pr, boolean user) {
                    float x = pr == steps ? p.max : p.min + pr * p.step;
                    v.setText(Tune.fmt(p, x));
                    v.setTextColor(Math.abs(x - p.def) < p.step / 2 ? C_MUTED : C_ACC);
                    if (user) sp.edit().putFloat(key, x).apply();
                }
            });
            list.addView(bar);
        }
        list.addView(button("Reset these to defaults", false, new View.OnClickListener() {
            @Override public void onClick(View view) {
                SharedPreferences.Editor e = sp.edit();
                Tune.reset(e, level);
                e.apply();
                recreate();
            }
        }));
    }

    private Button button(String s, boolean primary, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(primary ? 0xFF06121F : C_TEXT);
        background(b, rounded(primary ? C_ACC : 0xFF252A34, 0, 10));
        b.setPadding(px(14), px(10), px(14), px(10));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(2), px(4), px(2), px(4));
        b.setLayoutParams(lp);
        return b;
    }

    /** One row: label and a colour chip. Tap it to open swatches and red/green/blue sliders. */
    private void colourPicker(String label, final String key, int value) {
        final GradientDrawable chip = rounded(value, Color.GRAY, 6);
        View chipView = new View(this);
        background(chipView, chip);
        chipView.setLayoutParams(new LinearLayout.LayoutParams(px(56), px(30)));
        LinearLayout r = labelled(label, null, chipView);

        final LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setVisibility(View.GONE);
        panel.setPadding(0, 0, 0, px(8));
        list.addView(panel);
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        final SeekBar[] rgb = new SeekBar[3];
        final String[] names = {"R", "G", "B"};
        final int[] cur = {Color.red(value), Color.green(value), Color.blue(value)};
        final Runnable save = new Runnable() {
            @Override public void run() {
                int c = Color.rgb(cur[0], cur[1], cur[2]);
                chip.setColor(c);
                sp.edit().putInt(key, c).apply();
            }
        };

        LinearLayout sw = row();
        for (final int colour : SWATCHES) {
            View b = new View(this);
            background(b, rounded(colour, Color.GRAY, 4));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    cur[0] = Color.red(colour); cur[1] = Color.green(colour); cur[2] = Color.blue(colour);
                    for (int i = 0; i < 3; i++) rgb[i].setProgress(cur[i]);
                    save.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(28), 1f);
            lp.setMargins(px(2), px(4), px(2), px(6));
            sw.addView(b, lp);
        }
        panel.addView(sw);

        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout rr = row();
            rr.addView(text(names[i], 13, C_MUTED), new LinearLayout.LayoutParams(px(24), ViewGroup.LayoutParams.WRAP_CONTENT));
            rgb[i] = new SeekBar(this);
            rgb[i].setMax(255);
            rgb[i].setProgress(cur[i]);
            rgb[i].setOnSeekBarChangeListener(new SimpleSeek() {
                @Override public void onProgressChanged(SeekBar bar, int v, boolean user) {
                    if (!user) return;
                    cur[idx] = v;
                    save.run();
                }
            });
            rr.addView(rgb[i], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            panel.addView(rr);
        }
        final int def = Prefs.defaultColour(key);
        panel.addView(button("Default colour", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                cur[0] = Color.red(def); cur[1] = Color.green(def); cur[2] = Color.blue(def);
                for (int i = 0; i < 3; i++) rgb[i].setProgress(cur[i]);
                save.run();
            }
        }));
    }

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override public void onStartTrackingTouch(SeekBar s) { }
        @Override public void onStopTrackingTouch(SeekBar s) { }
    }
}
