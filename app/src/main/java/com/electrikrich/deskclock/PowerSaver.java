package com.electrikrich.deskclock;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;

/**
 * Switches off everything a clock doesn't need, keeping Wi-Fi on for the time sync.
 *
 * Without root: turns Bluetooth off and makes sure Wi-Fi is on.
 * With root:    also airplane mode (mobile radio off) with Wi-Fi excluded, GPS/location off,
 *               mobile data off, NFC off. Each command is tried and the result reported, because
 *               which ones exist depends on the Android version the ROM is based on.
 */
public final class PowerSaver {

    private static final String[] ROOT_CMDS = {
            // Airplane mode should leave Wi-Fi alone
            "settings put global airplane_mode_radios cell,bluetooth,nfc,wimax",
            "settings put global airplane_mode_on 1",
            "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true",
            "svc data disable",
            "svc nfc disable",
            // Location / GPS off (older and newer Android use different settings)
            "settings put secure location_providers_allowed -gps",
            "settings put secure location_providers_allowed -network",
            "settings put secure location_mode 0",
            // Wi-Fi back on in case airplane mode took it down
            "svc wifi enable",
    };

    public interface Callback { void done(String report); }

    public static void apply(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder r = new StringBuilder();

                try {
                    BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
                    if (bt != null && bt.isEnabled()) bt.disable();
                    r.append("Bluetooth: off\n");
                } catch (Throwable t) {
                    r.append("Bluetooth: couldn't change (").append(t.getClass().getSimpleName()).append(")\n");
                }

                r.append(runRoot());

                try {
                    WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
                    if (wm != null && !wm.isWifiEnabled()) wm.setWifiEnabled(true);
                    r.append("Wi-Fi: on\n");
                } catch (Throwable t) {
                    r.append("Wi-Fi: couldn't change\n");
                }

                if (cb != null) cb.done(r.toString().trim());
            }
        }).start();
    }

    private static String runRoot() {
        StringBuilder r = new StringBuilder();
        Process p = null;
        try {
            p = Runtime.getRuntime().exec("su");
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            for (String cmd : ROOT_CMDS) {
                os.writeBytes(cmd + " >/dev/null 2>&1 && echo 'OK   " + cmd + "' || echo 'FAIL " + cmd + "'\n");
            }
            os.writeBytes("exit\n");
            os.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = in.readLine()) != null) r.append(line).append('\n');
            int code = p.waitFor();
            if (r.length() == 0) r.append("Root: refused or not available (exit ").append(code).append(")\n");
        } catch (Throwable t) {
            r.append("Root: not available - radio and GPS left as they are\n");
        } finally {
            if (p != null) p.destroy();
        }
        return r.toString();
    }
}
