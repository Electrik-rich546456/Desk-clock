package com.electrikrich.deskclock;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;

/** Battery, CPU temperature and network details for the settings screens. */
public final class Status {

    private static final String[] CPU_TEMP_FILES = {
            "/sys/devices/platform/s5p-tmu/temperature",      // Galaxy S2 (Exynos 4210), whole degrees
            "/sys/class/thermal/thermal_zone0/temp",          // most other phones
    };

    public int level = -1, scale = 100, voltageMv = -1, tempTenths = -1000, status = -1, plugged = 0, health = -1;

    public static Status read(Context c) {
        Status s = new Status();
        Intent b = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            s.level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            s.scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            s.voltageMv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            s.tempTenths = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1000);
            s.status = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            s.plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            s.health = b.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        }
        return s;
    }

    private static final String BATT_DIR = "/sys/class/power_supply/battery/";
    /** Files that hold the fuel gauge's resting (open-circuit) voltage on various kernels. */
    private static final String[] OCV_FILES = {"batt_vfocv", "fg_vfocv", "voltage_ocv", "voltage_avg"};

    /** Live cell voltage in mV from the driver (voltage_now), or the Android figure if that can't be read. */
    public int cellMv() {
        int v = readMv(BATT_DIR + "voltage_now");
        return v > 0 ? v : voltageMv;
    }

    /** Fuel gauge's resting (open-circuit) voltage in mV, or -1 if this kernel doesn't expose it. */
    public static int restingMv() {
        for (String f : OCV_FILES) {
            int v = readMv(BATT_DIR + f);
            if (v > 0) return v;
        }
        return -1;
    }

    /** Reads a sysfs voltage that may be in µV or mV; returns mV, or -1. */
    private static int readMv(String path) {
        String v = readLine(path);
        if (v == null) return -1;
        try {
            long n = Long.parseLong(v.trim());
            if (n > 100000) n /= 1000;      // microvolts
            return (n > 1000 && n < 6000) ? (int) n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public boolean charging() {
        return status == BatteryManager.BATTERY_STATUS_CHARGING;
    }

    /** True while the clock's charge limit is holding charging off (and the phone is plugged in). */
    public static boolean held(Context c) {
        return Prefs.sp(c).getBoolean(Prefs.CHG_PAUSED, false);
    }

    /** Plain-English state, aware of the charge limit. */
    public String stateText(Context c) {
        if (plugged == 0) return "On battery";
        if (held(c)) return "Held by charge limit (running from the battery)";
        if (status == BatteryManager.BATTERY_STATUS_FULL) return "Full";
        if (charging()) return "Charging";
        return "Plugged in, not charging";
    }

    /** Health, explaining the "overheat" that the charge limit uses as its off switch. */
    public String healthText(Context c) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "Good";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return held(c) ? "Good (shows \"overheat\" while the charge limit holds)" : "Overheat";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "Dead";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "Over voltage";
            case BatteryManager.BATTERY_HEALTH_COLD: return "Cold";
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE: return "Failure (battery not detected?)";
            default: return "Unknown";
        }
    }

    public int percent() {
        return (level < 0 || scale <= 0) ? -1 : Math.round(level * 100f / scale);
    }

    public String statusText() {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "Charging";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "Discharging";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "Not charging";
            case BatteryManager.BATTERY_STATUS_FULL: return "Full";
            default: return "Unknown";
        }
    }

    public String pluggedText() {
        if ((plugged & BatteryManager.BATTERY_PLUGGED_AC) != 0) return "Charger";
        if ((plugged & BatteryManager.BATTERY_PLUGGED_USB) != 0) return "USB";
        return "Not plugged in";
    }

    /** CPU temperature in °C, or NaN if this phone doesn't expose one. */
    public static float cpuTemp() {
        for (String path : CPU_TEMP_FILES) {
            String v = readLine(path);
            if (v == null) continue;
            try {
                float t = Float.parseFloat(v.trim());
                if (t > 1000) t /= 1000f;       // millidegrees
                else if (t > 200) t /= 10f;     // tenths
                return t;
            } catch (NumberFormatException ignored) { }
        }
        return Float.NaN;
    }

    public static String readLine(String path) {
        File f = new File(path);
        if (!f.canRead()) return null;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            return r.readLine();
        } catch (Exception e) {
            return null;
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) { }
        }
    }

    /** Wi-Fi IP address, e.g. "192.168.1.214", or null if not connected. */
    public static String ip(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            WifiInfo info = wm.getConnectionInfo();
            int a = info == null ? 0 : info.getIpAddress();
            if (a == 0) return null;
            return String.format(Locale.UK, "%d.%d.%d.%d", a & 0xff, (a >> 8) & 0xff, (a >> 16) & 0xff, (a >> 24) & 0xff);
        } catch (Exception e) {
            return null;
        }
    }

    public static String webAddress(Context c) {
        String ip = ip(c);
        return ip == null ? null : "http://" + ip + ":" + Prefs.WEB_PORT;
    }
}
