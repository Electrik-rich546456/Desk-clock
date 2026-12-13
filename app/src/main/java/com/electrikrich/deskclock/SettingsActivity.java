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
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/** Settings screen, opened by long-pressing the clock. Everything is saved as soon as it changes. */
public class SettingsActivity extends Activity implements SensorEventListener {

    private static final int[] SWATCHES = {
            0xFFFFFFFF, 0xFFFF2020, 0xFFFF8000, 0xFFFFD000, 0xFF30E030,
            0xFF00E0E0, 0xFF3080FF, 0xFFB050FF, 0xFFFF40A0, 0xFF808080, 0xFF000000
    };

    private SharedPreferences sp;
    private LinearLayout list;
    private float dp;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float lux = -1f;
    private TextView lightNow;
    private TextView calibText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = Prefs.sp(this);
        dp = getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = px(16);
        list.setPadding(pad, pad, pad, pad);
        scroll.addView(list);
        setContentView(scroll);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        Prefs p = Prefs.load(this);

        TextView title = text("Desk Clock  v" + Prefs.version(this), 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        list.addView(title);

        // ---- Display ----
        heading("Display");
        colourPicker("Digit colour", Prefs.DIGIT_COL, p.digitCol);
        colourPicker("Background colour", Prefs.BG_COL, p.bgCol);
        checkbox("Digit colour changes through the day (blends between the four colours below)", Prefs.TOD_ON, p.todOn);
        colourPicker("Night (midnight)", Prefs.TOD_NIGHT, p.todNight);
        colourPicker("Morning (6 am)", Prefs.TOD_MORN, p.todMorn);
        colourPicker("Midday (12 noon)", Prefs.TOD_NOON, p.todNoon);
        colourPicker("Evening (6 pm)", Prefs.TOD_EVE, p.todEve);

        checkbox("24-hour clock", Prefs.H24, p.h24);
        checkbox("Show AM / PM (12-hour only)", Prefs.AMPM, p.ampm);
        percentSlider("AM / PM position across (0 = left edge, 100 = right edge)", Prefs.LBL_X, Math.max(1, p.lblX));
        percentSlider("AM / PM position down (0 = top, 100 = bottom)", Prefs.LBL_Y, Math.max(1, p.lblY));
        percentSlider("AM / PM size (% of screen height)", Prefs.LBL_SIZE, p.lblSize);
        checkbox("AM/PM glow in the background (PM = top-right, AM = bottom-left). Works in 24-hour mode too.", Prefs.GLOW, p.glow);
        colourPicker("AM glow colour", Prefs.GLOW_AM_COL, p.glowAmCol);
        colourPicker("PM glow colour", Prefs.GLOW_PM_COL, p.glowPmCol);
        percentSlider("Glow strength", Prefs.GLOW_STR, p.glowStr);
        checkbox("Blinking colon", Prefs.BLINK, p.blink);
        choice("Screen orientation", Prefs.ORIENT, Prefs.ORIENT_NAMES, p.orient);
        checkbox("Move digits slightly each minute (stops screen burn-in)", Prefs.SHIFT, p.shift);

        heading("Effects");
        checkbox("Smooth digit changes (segments fade)", Prefs.FADE, p.fade);
        checkbox("Seconds bar along the bottom", Prefs.SECBAR, p.secBar);
        percentSlider("Seconds bar thickness (% of screen height)", Prefs.SECBAR_H, p.secBarH);
        checkbox("Ambient background (slow drifting colour)", Prefs.AMBIENT, p.ambient);
        percentSlider("Ambient strength", Prefs.AMBIENT_STR, p.ambientStr);

        heading("Music");
        checkbox("React to music (listens through the microphone; nothing is recorded or sent)", Prefs.MUSIC, p.music);
        percentSlider("Sensitivity", Prefs.MUSIC_SENS, p.musicSens);
        choice("Music analysis", Prefs.MUSIC_METHOD, new String[]{
                "projectM / Milkdrop (each band against its own recent average: hits pop out)",
                "audio-reactive-led-strip (24 bands, one shared auto-gain: follows the overall energy)",
                "Mix (projectM's punchy hits move the digits, the LED strip's smooth energy drives the glow)"}, p.musicMethod);
        choice("Movement", Prefs.MUSIC_STYLE, new String[]{
                "Bounce together (all digits drop and spring back)",
                "Knock about 3D (each digit knocked its own random way, towards/away from you and tilted)",
                "Zoom pulse (all digits punch towards you)",
                "Jelly (squash and stretch)",
                "Ripple (each hit rolls across left to right)",
                "Tumble (digits flip and rock in 3D)",
                "Automatic (changes mode every ~30 s, on a hit)"}, p.musicStyle);
        percentSlider("Movement strength", Prefs.MUSIC_KNOCK, p.musicKnock);
        percentSlider("Background pulse (strength)", Prefs.MUSIC_PULSE, Math.max(1, p.musicPulse));

        // ---- Brightness ----
        heading("Brightness");
        if (lightSensor == null) list.addView(text("No light sensor found on this phone.", 14));
        checkbox("Automatic brightness from the light sensor", Prefs.AUTO_ON, p.autoOn);
        lightNow = text("Light now: -", 14);
        list.addView(lightNow);
        percentSlider("Darkest it goes (lights off) - stays visible", Prefs.AUTO_MIN, p.autoMin);
        percentSlider("Brightest it goes", Prefs.AUTO_MAX, p.autoMax);

        calibText = text("", 14);
        list.addView(calibText);
        updateCalibText();
        LinearLayout calRow = row();
        calRow.addView(button("Set dark now", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (lux >= 0) { sp.edit().putFloat(Prefs.DARK_LUX, lux).apply(); updateCalibText(); }
            }
        }));
        calRow.addView(button("Set bright now", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (lux >= 0) { sp.edit().putFloat(Prefs.BRIGHT_LUX, lux).apply(); updateCalibText(); }
            }
        }));
        list.addView(calRow);
        list.addView(text("Press \"Set dark now\" with the lights off and \"Set bright now\" with them on. "
                + "In between, the clock dims in proportion to the light.", 13));
        percentSlider("Brightness when automatic is off", Prefs.MANUAL_BRI, p.manualBri);

        // ---- Power saving ----
        heading("Power saving");
        checkbox("Turn off radios when the clock starts (mobile, Bluetooth, GPS, NFC). Wi-Fi stays on. Needs root for most of it.",
                Prefs.POWER_SAVE, p.powerSave);
        final TextView report = text("", 12);
        report.setTypeface(Typeface.MONOSPACE);
        list.addView(button("Apply power saving now", new View.OnClickListener() {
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
        }));
        list.addView(report);

        // ---- Charge limit ----
        heading("Charge limit");
        if (!ChargeLimiter.supported()) {
            list.addView(text("Not available on this phone (no charging switch found).", 14));
        } else {
            checkbox("Limit charging - keeps the battery part-charged so it lasts longer on a charger all the time. Needs root.",
                    Prefs.CHG_ON, p.chgOn);
            percentSlider("Stop charging at", Prefs.CHG_STOP, p.chgStop);
            percentSlider("Start charging again at (at least 5% lower)", Prefs.CHG_START, p.chgStart);
            list.addView(text("Status: " + (Live.chargeNote.length() == 0 ? "checked once a minute" : Live.chargeNote), 13));
        }

        // ---- Updates ----
        heading("Updates");
        checkbox("Check for a new version every day (about 3 am) and install it", Prefs.AUTO_UPDATE, p.autoUpdate);
        final TextView upd = text(Live.updateNote, 13);
        list.addView(button("Check for updates now", new View.OnClickListener() {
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
        }));
        list.addView(upd);

        // ---- Web page ----
        heading("Web settings page");
        checkbox("Web settings page on your network", Prefs.WEB_ON, p.webOn);
        String addr = Status.webAddress(this);
        list.addView(text(addr == null ? "Connect to Wi-Fi to use the web page." : "Open " + addr + " in a browser.", 14));
        list.addView(text(p.webPass.length() == 0
                ? "No password set - anyone on your network can change the clock."
                : "User name: " + Prefs.WEB_USER + ". Change or remove the password on the web page.", 13));
        list.addView(button("Reset web password to the default", new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString(Prefs.WEB_PASS, Prefs.DEFAULT_WEB_PASS).apply();
                android.widget.Toast.makeText(SettingsActivity.this,
                        "Password reset to " + Prefs.DEFAULT_WEB_PASS, android.widget.Toast.LENGTH_LONG).show();
            }
        }));

        // ---- Phone ----
        heading("Phone");
        list.addView(button("Choose home app", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String action = Build.VERSION.SDK_INT >= 21 ? Settings.ACTION_HOME_SETTINGS : Settings.ACTION_SETTINGS;
                try { startActivity(new Intent(action)); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            }
        }));
        list.addView(button("Android settings", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        }));
        list.addView(button("Back to clock", new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        }));
    }

    // ------------------------------------------------------------------ light sensor

    @Override
    protected void onResume() {
        super.onResume();
        if (lightSensor != null) sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_UI);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (lightSensor != null) sensorManager.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        lux = e.values[0];
        Prefs p = Prefs.load(this);
        lightNow.setText(String.format(Locale.UK, "Light now: %.0f lux  ->  clock brightness %.0f%%",
                lux, p.autoOn ? p.brightnessFor(lux) : (float) p.manualBri));
    }

    @Override
    public void onAccuracyChanged(Sensor s, int a) { }

    private void updateCalibText() {
        Prefs p = Prefs.load(this);
        calibText.setText(String.format(Locale.UK, "Dark room = %.0f lux,  bright room = %.0f lux", p.darkLux, p.brightLux));
    }

    // ------------------------------------------------------------------ UI helpers

    private int px(int v) { return (int) (v * dp + 0.5f); }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0, px(4), 0, px(4));
        return t;
    }

    private void heading(String s) {
        TextView t = text(s, 18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, px(20), 0, px(6));
        list.addView(t);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(l);
        return b;
    }

    private int nextId = 1000;   // unique ids for each group of options

    private void choice(String label, final String key, String[] options, int value) {
        list.addView(text(label, 15));
        android.widget.RadioGroup g = new android.widget.RadioGroup(this);
        for (int i = 0; i < options.length; i++) {
            android.widget.RadioButton b = new android.widget.RadioButton(this);
            b.setId(nextId + i);
            b.setText(options[i]);
            g.addView(b);
        }
        final int base = nextId;
        nextId += 100;
        g.check(base + value);
        g.setOnCheckedChangeListener(new android.widget.RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.RadioGroup group, int id) {
                sp.edit().putInt(key, id - base).apply();
            }
        });
        list.addView(g);
    }

    private void checkbox(String label, final String key, boolean value) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setChecked(value);
        c.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                sp.edit().putBoolean(key, on).apply();
            }
        });
        list.addView(c);
    }

    /** Slider in milliseconds, 0..max in steps of 10 ms. */
    private void msSlider(final String label, final String key, int value, int max) {
        final TextView t = text(label + ": " + value + " ms", 15);
        SeekBar s = new SeekBar(this);
        s.setMax(max / 10);
        s.setProgress(value / 10);
        s.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar bar, int v, boolean user) {
                t.setText(label + ": " + (v * 10) + " ms");
                if (user) sp.edit().putInt(key, v * 10).apply();
            }
        });
        list.addView(t);
        list.addView(s);
    }

    private void percentSlider(final String label, final String key, int value) {
        final TextView t = text(label + ": " + value + "%", 15);
        SeekBar s = new SeekBar(this);
        s.setMax(99);                 // 1..100 %
        s.setProgress(value - 1);
        s.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar bar, int v, boolean user) {
                t.setText(label + ": " + (v + 1) + "%");
                if (user) sp.edit().putInt(key, v + 1).apply();
            }
        });
        list.addView(t);
        list.addView(s);
    }

    /** Swatches for quick picks plus red/green/blue sliders for any colour. */
    private void colourPicker(String label, final String key, int value) {
        list.addView(text(label, 15));

        final View preview = new View(this);
        final GradientDrawable pv = new GradientDrawable();
        pv.setCornerRadius(px(6));
        pv.setStroke(px(1), Color.GRAY);
        pv.setColor(value);
        if (Build.VERSION.SDK_INT >= 16) preview.setBackground(pv);
        else preview.setBackgroundDrawable(pv);
        list.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(36)));

        final SeekBar[] rgb = new SeekBar[3];
        final String[] names = {"Red", "Green", "Blue"};
        final int[] cur = {Color.red(value), Color.green(value), Color.blue(value)};

        final Runnable save = new Runnable() {
            @Override public void run() {
                int c = Color.rgb(cur[0], cur[1], cur[2]);
                pv.setColor(c);
                preview.invalidate();
                sp.edit().putInt(key, c).apply();
            }
        };

        LinearLayout sw = row();
        for (final int colour : SWATCHES) {
            View b = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setColor(colour);
            d.setStroke(px(1), Color.GRAY);
            if (Build.VERSION.SDK_INT >= 16) b.setBackground(d);
            else b.setBackgroundDrawable(d);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    cur[0] = Color.red(colour); cur[1] = Color.green(colour); cur[2] = Color.blue(colour);
                    for (int i = 0; i < 3; i++) rgb[i].setProgress(cur[i]);
                    save.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(32), 1f);
            lp.setMargins(px(2), px(6), px(2), px(6));
            sw.addView(b, lp);
        }
        list.addView(sw);

        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout r = row();
            TextView n = text(names[i], 13);
            r.addView(n, new LinearLayout.LayoutParams(px(56), LinearLayout.LayoutParams.WRAP_CONTENT));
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
            r.addView(rgb[i], new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            list.addView(r);
        }
    }

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override public void onStartTrackingTouch(SeekBar s) { }
        @Override public void onStopTrackingTouch(SeekBar s) { }
    }
}
