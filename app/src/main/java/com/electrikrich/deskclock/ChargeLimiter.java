package com.electrikrich.deskclock;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.DataOutputStream;
import java.io.File;

/**
 * Optional charge limit for a clock that lives on its charger.
 *
 * Uses the Galaxy S2 battery driver's factory test switch (sec_battery_u1.c):
 * writing 3 to batt_test_value makes the driver report "overheat", which turns the charger off;
 * writing 0 returns to normal and charging restarts by itself. Needs root.
 *
 * Above chgStop % the charger is switched off; at or below chgStart % it's switched back on.
 * Turning the limit off, or unplugging, always puts the driver back to normal.
 */
public final class ChargeLimiter {

    public static final String SWITCH = "/sys/class/power_supply/battery/batt_test_value";
    private static final String HOLD = "3";     // pretend "too hot" = charger off
    private static final String NORMAL = "0";

    public static boolean supported() {
        return new File(SWITCH).exists();
    }

    /** Call regularly (the clock calls it every minute) and whenever settings change. */
    public static synchronized void check(Context c) {
        if (!supported()) {
            Live.chargeNote = "Not available on this phone";
            return;
        }
        SharedPreferences sp = Prefs.sp(c);
        Prefs p = Prefs.load(c);
        boolean paused = sp.getBoolean(Prefs.CHG_PAUSED, false);
        Status s = Status.read(c);
        int pct = s.percent();
        boolean plugged = s.plugged != 0;

        if (!p.chgOn || !plugged) {
            if (paused) {
                if (write(NORMAL)) sp.edit().putBoolean(Prefs.CHG_PAUSED, false).apply();
            }
            Live.chargeNote = !p.chgOn ? "Off - normal charging" : "Unplugged";
            return;
        }
        if (pct < 0) return;

        if (!paused && pct >= p.chgStop) {
            if (write(HOLD)) {
                sp.edit().putBoolean(Prefs.CHG_PAUSED, true).apply();
                Live.chargeNote = "Holding at " + pct + "% (charging off until " + p.chgStart + "%)";
            } else {
                Live.chargeNote = "Couldn't switch charging off - root refused?";
            }
        } else if (paused && pct <= p.chgStart) {
            if (write(NORMAL)) {
                sp.edit().putBoolean(Prefs.CHG_PAUSED, false).apply();
                Live.chargeNote = "Charging to " + p.chgStop + "%";
            }
        } else {
            Live.chargeNote = paused
                    ? "Holding (charging off until " + p.chgStart + "%)"
                    : "Charging to " + p.chgStop + "%";
        }
    }

    private static boolean write(String value) {
        Process proc = null;
        try {
            proc = Runtime.getRuntime().exec("su");
            DataOutputStream os = new DataOutputStream(proc.getOutputStream());
            os.writeBytes("echo " + value + " > " + SWITCH + "\nexit\n");
            os.flush();
            return proc.waitFor() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (proc != null) proc.destroy();
        }
    }
}
