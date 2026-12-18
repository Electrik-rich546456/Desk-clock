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
 * writing 0 returns to normal and charging restarts by itself. Needs root, unless the switch
 * is made writable at boot (chmod 666 in an init.d script), then it writes it directly.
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

        // The driver's switch goes back to 0 on every reboot, but "paused" is remembered.
        // If they disagree, put the hold back on so the app and the charger match again.
        if (paused && pct > p.chgStart) {
            String now = readSwitch();
            if (now != null && !now.equals(HOLD)) {
                if (write(HOLD)) {
                    Live.chargeNote = "Holding at " + pct + "% (charging off until " + p.chgStart + "%) - hold re-applied";
                } else {
                    Live.chargeNote = "Couldn't switch charging off - root refused?";
                }
                return;
            }
        }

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
                    ? "Holding at " + pct + "% (charging off until " + p.chgStart + "%)"
                    : "Charging to " + p.chgStop + "%";
        }
    }

    /** Current value of the switch ("0", "3", ...), or null if it can't be read. */
    private static String readSwitch() {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader(SWITCH));
            String v = r.readLine();
            return v == null ? null : v.trim();
        } catch (Exception e) {
            // Not readable without root on some ROMs: ask su.
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) { }
        }
        Process proc = null;
        try {
            proc = Runtime.getRuntime().exec(new String[] { "su", "-c", "cat " + SWITCH });
            java.io.BufferedReader o = new java.io.BufferedReader(new java.io.InputStreamReader(proc.getInputStream()));
            String v = o.readLine();
            proc.waitFor();
            return v == null ? null : v.trim();
        } catch (Exception e) {
            return null;
        } finally {
            if (proc != null) proc.destroy();
        }
    }

    private static boolean write(String value) {
        // Without root first: works when the switch has been made writable at boot
        // (chmod 666 in an init.d script), so no su call, prompt, toast or log entry.
        if (writeDirect(value)) return true;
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

    private static boolean writeDirect(String value) {
        File f = new File(SWITCH);
        if (!f.canWrite()) return false;
        java.io.FileOutputStream out = null;
        try {
            out = new java.io.FileOutputStream(f);
            out.write((value + "\n").getBytes("US-ASCII"));
            out.flush();
        } catch (Exception e) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) { }
        }
        return value.equals(readSwitch());
    }
}
