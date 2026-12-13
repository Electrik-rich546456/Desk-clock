package com.electrikrich.deskclock;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Updates Desk Clock from the GitHub releases (or from an APK uploaded on the web page).
 *
 * Install is silent with root ("pm install -r"), then the clock is restarted.
 * Without root, Android's installer is opened and asks for a tap.
 * Android only installs an update signed with the same key, so only real Desk Clock builds can replace it.
 */
public final class Updater {

    private static final String TAG = "DeskClock";

    private static void note(String msg) {
        Live.updateNote = msg;
        android.util.Log.i(TAG, "update: " + msg);
    }

    private static final String LATEST = "https://api.github.com/repos/Electrik-rich546456/Desk-clock/releases/latest";
    private static final int AUTO_HOUR = 3;                      // daily check around 3 am
    private static final long AUTO_GAP = 20L * 60 * 60 * 1000;    // at most once every 20 hours

    private static volatile boolean busy = false;

    private Updater() { }

    /** Called every minute by the clock: runs the daily check if it's due. */
    public static void maybeAuto(Context c) {
        Prefs p = Prefs.load(c);
        if (!p.autoUpdate || busy) return;
        SharedPreferences sp = Prefs.sp(c);
        long last = sp.getLong(Prefs.UPD_LAST, 0);
        if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) != AUTO_HOUR) return;
        if (System.currentTimeMillis() - last < AUTO_GAP) return;
        checkAndInstall(c, false);
    }

    /**
     * Check GitHub and install a newer release if there is one.
     * @param manual true when started from a button (reports "up to date" too)
     */
    public static synchronized void checkAndInstall(Context c, boolean manual) {
        if (busy) { note("Already checking..."); return; }
        busy = true;
        Context app = c.getApplicationContext();
        Prefs.sp(app).edit().putLong(Prefs.UPD_LAST, System.currentTimeMillis()).apply();
        try {
            note("Checking GitHub...");
            JSONObject rel = new JSONObject(new String(get(app, LATEST), "UTF-8"));
            String tag = rel.optString("tag_name", "");
            int latestCode = buildNumber(tag);
            int mine = myVersionCode(app);
            if (latestCode <= mine) {
                note("Up to date (" + Prefs.version(app) + ", latest " + tag + ")");
                return;
            }
            String url = null;
            JSONArray assets = rel.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.optString("name").endsWith(".apk")) {
                    // The API url works for private repos (with a token); the browser url only for public ones.
                    url = a.optString("url", a.optString("browser_download_url"));
                    break;
                }
            }
            if (url == null) { note(tag + " has no APK attached"); return; }
            note("Downloading " + tag + "...");
            File f = new File(app.getCacheDir(), "update.apk");
            OutputStream out = new FileOutputStream(f);
            out.write(get(app, url));
            out.close();
            install(app, f, tag);
        } catch (javax.net.ssl.SSLException e) {
            note("Couldn't connect to GitHub securely (" + SecureHttps.engine + "): "
                    + e.getMessage() + ". Use \"Upload an APK\" on the web page instead.");
        } catch (Exception e) {
            android.util.Log.w(TAG, "update failed", e);
            note("Update check failed: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage()));
        } finally {
            busy = false;
        }
    }

    /** Install an APK file: silently with root, otherwise via Android's installer. */
    public static void install(Context app, File apk, String label) {
        note("Installing " + label + " - the clock will restart");
        String tmp = "/data/local/tmp/deskclock-update.apk";
        String restart = "am start -n " + app.getPackageName() + "/.ClockActivity";
        // Run detached so it carries on after Android stops this app to replace it.
        String script = "cat '" + apk.getAbsolutePath() + "' > " + tmp + " && chmod 644 " + tmp
                + " && pm install -r " + tmp + " ; rm -f " + tmp + " ; sleep 2 ; " + restart;
        // ("nohup" isn't on every Android build, so ignore hang-ups inside the script instead.)
        if (runRoot("sh -c \"trap '' HUP; " + script + "\" >/dev/null 2>&1 &")) return;

        // No root: hand it to Android's installer (needs a tap on the phone).
        try {
            apk.setReadable(true, false);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
            note("No root - tap Install on the phone to finish updating to " + label);
        } catch (Exception e) {
            note("Couldn't start the installer: " + e.getClass().getSimpleName());
        }
    }

    /** Tag "v1.1.10" -> 10 (the build number is the versionCode). */
    static int buildNumber(String tag) {
        try {
            String[] parts = tag.replaceFirst("^v", "").split("\\.");
            return Integer.parseInt(parts[parts.length - 1]);
        } catch (Exception e) {
            return -1;
        }
    }

    @SuppressWarnings("deprecation")
    static int myVersionCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    private static boolean runRoot(String cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec("su");
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            os.writeBytes(cmd + "\nexit\n");
            os.flush();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }

    // ------------------------------------------------------------------ HTTPS (with TLS 1.2 on Android 4.x)

    private static byte[] get(Context app, String url) throws Exception {
        for (int hop = 0; hop < 5; hop++) {
            HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
            c.setSSLSocketFactory(SecureHttps.factory(app));
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "DeskClock-Updater");
            boolean api = url.contains("api.github.com");
            boolean asset = api && url.contains("/releases/assets/");
            c.setRequestProperty("Accept", asset ? "application/octet-stream" : (api ? "application/vnd.github+json" : "*/*"));
            String token = Prefs.sp(app).getString(Prefs.GH_TOKEN, "");
            if (api && token.length() > 0) c.setRequestProperty("Authorization", "Bearer " + token);
            android.util.Log.i(TAG, "update: GET " + url + (api && token.length() > 0 ? " (with token)" : ""));
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                url = c.getHeaderField("Location");
                c.disconnect();
                if (url == null) throw new Exception("redirect without location");
                continue;
            }
            android.util.Log.i(TAG, "update: HTTP " + code);
            if (code == 404 && api && Prefs.sp(app).getString(Prefs.GH_TOKEN, "").length() == 0)
                throw new Exception("HTTP 404 - the repo is private, so add a read-only GitHub token on the web page (Updates)");
            if (code == 401 || code == 403) throw new Exception("HTTP " + code + " - the GitHub token was refused (expired, or no access to Desk-clock?)");
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 50 * 1024 * 1024) throw new Exception("download too large");
            }
            in.close();
            c.disconnect();
            return b.toByteArray();
        }
        throw new Exception("too many redirects");
    }

    /** Android 4.1-4.4 support TLS 1.2 but leave it switched off by default; GitHub needs it. */
    static final class Tls12 extends SSLSocketFactory {
        private final SSLSocketFactory base;

        Tls12(SSLSocketFactory base) { this.base = base; }

        private Socket on(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                List<String> want = new ArrayList<String>();
                List<String> supported = Arrays.asList(ss.getSupportedProtocols());
                for (String p : new String[]{"TLSv1.2", "TLSv1.1"}) if (supported.contains(p)) want.add(p);
                if (!want.isEmpty()) ss.setEnabledProtocols(want.toArray(new String[0]));
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return base.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return base.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws java.io.IOException {
            return on(base.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws java.io.IOException {
            return on(base.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws java.io.IOException {
            return on(base.createSocket(host, port, local, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws java.io.IOException {
            return on(base.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress a, int port, InetAddress local, int localPort) throws java.io.IOException {
            return on(base.createSocket(a, port, local, localPort));
        }
    }
}
