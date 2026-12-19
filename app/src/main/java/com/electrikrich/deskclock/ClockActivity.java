package com.electrikrich.deskclock;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.Calendar;
import java.util.Random;

/**
 * Full-screen desk clock: hours and minutes only, as large as the screen allows.
 *
 * - Time comes from the system clock, which Android keeps in sync over Wi-Fi (NTP).
 * - Light sensor dims the backlight in proportion to the room, never below the "darkest"
 *   setting, so it stays readable with the lights off.
 * - Long-press anywhere opens the clock's settings.
 */
public class ClockActivity extends Activity implements SensorEventListener {

    private static boolean powerSaveDone = false;   // once per app start

    private final Handler handler = new Handler();
    private final Random random = new Random();

    private ClockView clock;
    private Prefs prefs;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private float lux = -1f;
    private float shownBri = -1f;
    private int lastShiftMinute = -1;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateClock();
            long now = System.currentTimeMillis();
            handler.postDelayed(this, 1000 - (now % 1000));  // on the second boundary
        }
    };

    /** Charge limit check once a minute, even when another screen is open. */
    private final Runnable chargeTick = new Runnable() {
        @Override
        public void run() {
            new Thread(new Runnable() {
                @Override public void run() {
                    ChargeLimiter.check(getApplicationContext());
                    Updater.maybeAuto(getApplicationContext());
                }
            }, "charge").start();
            handler.postDelayed(this, 60 * 1000);
        }
    };

    /** Settings changed (on the phone or from the web page): apply them straight away. */
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                    handler.post(new Runnable() {
                        @Override public void run() {
                            applyPrefs();
                            WebServer.sync(ClockActivity.this);
                        }
                    });
                }
            };

    /** Battery changes: Android sends these whenever the level, voltage or charging state moves. */
    private final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { updateBattery(); }
    };

    private void updateBattery() {
        Status s = Status.read(this);
        clock.setBattery(s.percent(), s.charging(), s.plugged != 0, s.plugged != 0 && Status.held(this));
    }

    /** Eases the backlight toward its target so it never jumps or flickers. */
    private final Runnable dimmer = new Runnable() {
        @Override
        public void run() {
            float target = target();
            if (shownBri < 0) shownBri = target;
            float d = target - shownBri;
            if (Math.abs(d) > 0.3f) {
                shownBri += Math.max(-2f, Math.min(2f, d * 0.25f));
            } else {
                shownBri = target;
            }
            setBacklight(shownBri);
            handler.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);

        clock = new ClockView(this);
        clock.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                startActivity(new Intent(ClockActivity.this, SettingsActivity.class));
                return true;
            }
        });
        setContentView(clock);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);

        prefs = Prefs.load(this);
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefsListener);
        if (Prefs.sp(this).contains(Prefs.GH_TOKEN)) Prefs.sp(this).edit().remove(Prefs.GH_TOKEN).apply();   // repo is public now
        WebServer.sync(this);
        handler.postDelayed(chargeTick, 5000);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefsListener);
        handler.removeCallbacks(chargeTick);
    }

    private boolean resumed = false;

    /** Microphone runs only while music reaction is on and the clock is on screen. */
    private void syncMic() {
        AudioReactor.method = prefs.musicMethod;
        AudioReactor.source = prefs.musicSource;
        if (prefs.music && resumed) {
            if (Build.VERSION.SDK_INT >= 23
                    && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 1);
                return;
            }
            AudioReactor.start(this, prefs.musicSens);
            AudioReactor.setSensitivity(prefs.musicSens);
            AudioReactor.setGain(prefs.netGain, prefs.micGain);
        } else {
            AudioReactor.stop();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) syncMic();
    }

    private void applyPrefs() {
        prefs = Prefs.load(this);
        clock.setColours(prefs.digitColourNow(Calendar.getInstance()), prefs.bgColourNow(Calendar.getInstance()));
        clock.setGlow(prefs.glow, prefs.glowAmCol, prefs.glowPmCol, prefs.glowStr);
        clock.setLabel(prefs.lblX, prefs.lblY, prefs.lblSize);
        clock.setDigitLayout(prefs.digX, prefs.digY, prefs.digSize);
        clock.setFace(prefs.face, prefs.faceGhost, prefs.faceSecHand);
        clock.setLcarsLabel(prefs.lcLblFooter, prefs.lcLblX, prefs.lcLblY, prefs.lcLblSize);
        clock.setEffects(prefs.fade, prefs.secBar, prefs.secBarH, prefs.ambient, prefs.ambientStr);
        clock.setMusic(prefs.music, prefs.musicKnock, prefs.musicPulse, prefs.musicStyle, prefs.musicTiming);
        clock.setBatteryGauge(prefs.battOn, prefs.battPos, prefs.battSize);
        updateBattery();                // also catches the charge limit switching hold on/off
        if (resumed) syncMic();
        setRequestedOrientation(prefs.orient == 2 ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                : prefs.orient == 1 ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : prefs.orient == 3 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT   // portrait, either way up
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);   // auto: either way up, from the accelerometer
        lastShiftMinute = -1;
    }

    private float target() {
        if (prefs.autoOn && lightSensor != null && lux >= 0) return prefs.brightnessFor(lux);
        return prefs.manualBri;
    }

    private void setBacklight(float percent) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        Live.backlight = percent;
        float v = Math.max(0.01f, Math.min(1f, percent / 100f));   // never 0: some phones turn the screen off at 0
        if (Math.abs(lp.screenBrightness - v) > 0.001f) {
            lp.screenBrightness = v;
            getWindow().setAttributes(lp);
        }
    }

    private void updateClock() {
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR_OF_DAY);
        int m = now.get(Calendar.MINUTE);
        int[] d = new int[4];
        int ampm = 0;
        if (prefs.h24) {
            d[0] = h / 10;
            d[1] = h % 10;
        } else {
            int h12 = h % 12;
            if (h12 == 0) h12 = 12;
            d[0] = h12 >= 10 ? 1 : -1;    // no leading zero: " 4:23"
            d[1] = h12 % 10;
            if (prefs.ampm) ampm = h >= 12 ? 2 : 1;
        }
        d[2] = m / 10;
        d[3] = m % 10;
        boolean colon = !prefs.blink || now.get(Calendar.SECOND) % 2 == 0;
        clock.setColours(prefs.digitColourNow(now), prefs.bgColourNow(now));   // changes through the day if that's on
        clock.setTime(d, colon, ampm, h >= 12, now.get(Calendar.SECOND));

        // Nudge the digits a few pixels each minute to spread AMOLED wear.
        if (prefs.shift && m != lastShiftMinute) {
            lastShiftMinute = m;
            int range = (int) (getResources().getDisplayMetrics().density * 6);
            clock.setTranslationX(random.nextInt(range * 2 + 1) - range);
            clock.setTranslationY(random.nextInt(range * 2 + 1) - range);
        } else if (!prefs.shift) {
            clock.setTranslationX(0);
            clock.setTranslationY(0);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        lux = event.values[0];
        Live.lux = lux;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 19) {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LOW_PROFILE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        applyPrefs();                   // pick up anything changed in Settings (also starts the mic if needed)
        hideSystemUi();
        WebServer.sync(this);

        if (prefs.powerSave && !powerSaveDone) {
            powerSaveDone = true;
            PowerSaver.apply(this, new PowerSaver.Callback() {
                @Override public void done(String report) { Live.powerReport = report; }
            });
        }

        registerReceiver(batteryReceiver, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        handler.post(ticker);
        handler.post(dimmer);
        if (lightSensor != null) {
            sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        AudioReactor.stop();
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) { }
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(dimmer);
        if (lightSensor != null) sensorManager.unregisterListener(this);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    /** It's a clock: the back button does nothing. */
    @Override
    public void onBackPressed() {
        Toast.makeText(this, "Long-press the clock for settings", Toast.LENGTH_SHORT).show();
    }
}
