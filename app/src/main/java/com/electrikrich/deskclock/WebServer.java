package com.electrikrich.deskclock;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Small web settings page, like the ESP32 bedside clock's, on http://<phone-ip>:8080
 *
 *   GET  /              the page
 *   GET  /api/state     settings + live status as JSON
 *   POST /api/save      JSON of settings to change (applied to the clock straight away)
 *   POST /api/lightcal  {"which":"dark"|"bright"}  use the current light reading
 *   POST /api/power     run power saving, returns the report
 *
 * Optional HTTP Basic password (user "admin").
 */
public final class WebServer {

    private static WebServer instance;

    private final Context app;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);   // one can be busy streaming levels
    private volatile ServerSocket server;
    private volatile boolean running;

    private WebServer(Context c) {
        app = c.getApplicationContext();
    }

    /** Start or stop the server to match the setting. Safe to call often. */
    public static synchronized void sync(Context c) {
        boolean want = Prefs.load(c).webOn;
        if (want && instance == null) {
            instance = new WebServer(c);
            instance.start();
        } else if (!want && instance != null) {
            instance.stop();
            instance = null;
        }
    }

    private void start() {
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "web");
        t.setDaemon(true);
        t.start();
    }

    private void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        pool.shutdownNow();
    }

    private void loop() {
        while (running) {
            try {
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(Prefs.WEB_PORT));
                while (running) {
                    final Socket s = server.accept();
                    pool.execute(new Runnable() {
                        @Override public void run() { handle(s); }
                    });
                }
            } catch (Exception e) {
                // port busy or socket closed: wait and retry unless stopped
                try { if (server != null) server.close(); } catch (Exception ignored) { }
                if (!running) return;
                try { Thread.sleep(5000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    // ------------------------------------------------------------------ HTTP

    private void handle(Socket s) {
        try {
            s.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String path = parts[1];
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);

            Map<String, String> headers = new HashMap<String, String>();
            String line;
            while ((line = readLine(in)) != null && line.length() > 0) {
                int c = line.indexOf(':');
                if (c > 0) headers.put(line.substring(0, c).trim().toLowerCase(Locale.US), line.substring(c + 1).trim());
            }
            int len = 0;
            try { len = Integer.parseInt(headers.containsKey("content-length") ? headers.get("content-length") : "0"); }
            catch (NumberFormatException ignored) { }
            OutputStream out = s.getOutputStream();
            if (!authorised(headers.get("authorization"))) {
                send(out, 401, "text/plain", "Password needed".getBytes("UTF-8"),
                        "WWW-Authenticate: Basic realm=\"Desk Clock\"\r\n");
                return;
            }
            if ("POST".equals(method) && "/api/upload".equals(path)) {
                upload(out, in, len);
                return;
            }
            len = Math.min(len, 64 * 1024);
            byte[] body = new byte[len];
            int off = 0;
            while (off < len) {
                int n = in.read(body, off, len - off);
                if (n < 0) break;
                off += n;
            }

            route(out, method, path, new String(body, 0, off, "UTF-8"));
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private boolean authorised(String header) {
        String pass = Prefs.load(app).webPass;
        if (pass == null || pass.length() == 0) return true;
        if (header == null || !header.startsWith("Basic ")) return false;
        try {
            String dec = new String(Base64.decode(header.substring(6).trim(), Base64.DEFAULT), "UTF-8");
            return dec.equals(Prefs.WEB_USER + ":" + pass);
        } catch (Exception e) {
            return false;
        }
    }

    private void route(OutputStream out, String method, String path, String body) throws Exception {
        if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
            send(out, 200, "text/html; charset=utf-8", page(), null);
        } else if ("GET".equals(method) && "/api/levels".equals(path)) {
            streamLevels(out);
        } else if ("GET".equals(method) && "/api/tune".equals(path)) {
            sendJson(out, new JSONObject().put("table", Tune.table()));
        } else if ("GET".equals(method) && "/api/state".equals(path)) {
            sendJson(out, state());
        } else if ("POST".equals(method) && "/api/save".equals(path)) {
            save(new JSONObject(body.length() == 0 ? "{}" : body));
            sendJson(out, state());
        } else if ("POST".equals(method) && "/api/lightcal".equals(path)) {
            JSONObject j = new JSONObject(body.length() == 0 ? "{}" : body);
            float lux = Live.lux;
            if (lux < 0) {
                sendJson(out, new JSONObject().put("error", "No light reading yet - is the clock on screen?"));
                return;
            }
            String key = "bright".equals(j.optString("which")) ? Prefs.BRIGHT_LUX : Prefs.DARK_LUX;
            Prefs.sp(app).edit().putFloat(key, lux).apply();
            sendJson(out, state());
        } else if ("POST".equals(method) && "/api/update".equals(path)) {
            new Thread(new Runnable() {
                @Override public void run() { Updater.checkAndInstall(app, true); }
            }, "update").start();
            Thread.sleep(300);
            sendJson(out, state());
        } else if ("POST".equals(method) && "/api/power".equals(path)) {
            final CountDownLatch done = new CountDownLatch(1);
            PowerSaver.apply(app, new PowerSaver.Callback() {
                @Override public void done(String report) {
                    Live.powerReport = report;
                    done.countDown();
                }
            });
            done.await(30, TimeUnit.SECONDS);
            sendJson(out, state());
        } else {
            send(out, 404, "text/plain", "Not found".getBytes("UTF-8"), null);
        }
    }

    /** Live music levels as a server-sent event stream, ~20 per second, for the meters. */
    private void streamLevels(OutputStream out) throws Exception {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n").getBytes("ISO-8859-1"));
        out.flush();
        long end = System.currentTimeMillis() + 10 * 60 * 1000;   // the page reconnects after 10 minutes
        while (running && System.currentTimeMillis() < end) {
            String msg = "data: " + AudioReactor.meter(AudioReactor.hitBass) + "," + AudioReactor.meter(AudioReactor.hitMid)
                    + "," + AudioReactor.meter(AudioReactor.hitTreb) + "," + (AudioReactor.music ? 1 : 0)
                    + "," + AudioReactor.bpm + "," + Math.round(AudioReactor.beatConf * 100)
                    + "," + AudioReactor.status + "\n\n";
            out.write(msg.getBytes("UTF-8"));   // throws when the browser closes the page: that ends the stream
            out.flush();
            Thread.sleep(50);
        }
    }

    /** APK uploaded from the web page: save it and install it. */
    private void upload(OutputStream out, InputStream in, int len) throws Exception {
        if (len <= 0 || len > 50 * 1024 * 1024) {
            sendJson(out, new JSONObject().put("error", "No file, or the file is too big"));
            return;
        }
        java.io.File f = new java.io.File(app.getCacheDir(), "upload.apk");
        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
        byte[] buf = new byte[16384];
        int left = len;
        while (left > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, left));
            if (n < 0) break;
            fo.write(buf, 0, n);
            left -= n;
        }
        fo.close();
        if (left > 0) {
            sendJson(out, new JSONObject().put("error", "Upload was cut short"));
            return;
        }
        // Quick sanity check: an APK is a zip file, which starts with "PK".
        java.io.FileInputStream fi = new java.io.FileInputStream(f);
        int b1 = fi.read(), b2 = fi.read();
        fi.close();
        if (b1 != 'P' || b2 != 'K') {
            sendJson(out, new JSONObject().put("error", "That doesn't look like an APK file"));
            return;
        }
        Live.updateNote = "Uploaded APK received";
        sendJson(out, state());
        out.flush();
        Updater.install(app, f, "the uploaded APK");
    }

    private byte[] page() throws Exception {
        InputStream in = app.getAssets().open("web/index.html");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toByteArray();
    }

    // ------------------------------------------------------------------ settings <-> JSON

    private JSONObject state() throws Exception {
        Prefs p = Prefs.load(app);
        JSONObject j = new JSONObject();
        j.put("version", Prefs.version(app));
        j.put(Prefs.DIGIT_COL, hex(p.digitCol));
        j.put(Prefs.BG_COL, hex(p.bgCol));
        j.put(Prefs.H24, p.h24);
        j.put(Prefs.AMPM, p.ampm);
        j.put(Prefs.LBL_X, p.lblX);
        j.put(Prefs.LBL_Y, p.lblY);
        j.put(Prefs.LBL_SIZE, p.lblSize);
        j.put(Prefs.GLOW, p.glow);
        j.put(Prefs.GLOW_AM_COL, hex(p.glowAmCol));
        JSONObject defs = new JSONObject();
        for (String k : Prefs.COLOUR_KEYS) defs.put(k, hex(Prefs.defaultColour(k)));
        j.put("colDefaults", defs);
        j.put(Prefs.GLOW_PM_COL, hex(p.glowPmCol));
        j.put(Prefs.GLOW_STR, p.glowStr);
        j.put(Prefs.BLINK, p.blink);
        j.put(Prefs.ORIENT, p.orient);
        j.put(Prefs.TOD_ON, p.todOn);
        j.put(Prefs.TOD_MORN, hex(p.todMorn));
        j.put(Prefs.TOD_NOON, hex(p.todNoon));
        j.put(Prefs.TOD_EVE, hex(p.todEve));
        j.put(Prefs.TOD_NIGHT, hex(p.todNight));
        j.put(Prefs.BG_TOD_ON, p.bgTodOn);
        j.put(Prefs.BG_NIGHT, hex(p.bgNight));
        j.put(Prefs.BG_MORN, hex(p.bgMorn));
        j.put(Prefs.BG_NOON, hex(p.bgNoon));
        j.put(Prefs.BG_EVE, hex(p.bgEve));
        j.put("digitNow", hex(p.digitColourNow(java.util.Calendar.getInstance())));
        j.put(Prefs.FADE, p.fade);
        j.put(Prefs.MUSIC, p.music);
        j.put(Prefs.MUSIC_SENS, p.musicSens);
        j.put(Prefs.MUSIC_KNOCK, p.musicKnock);
        j.put(Prefs.MUSIC_PULSE, p.musicPulse);
        j.put(Prefs.MUSIC_STYLE, p.musicStyle);
        j.put(Prefs.MUSIC_METHOD, p.musicMethod);
        j.put(Prefs.MUSIC_TIMING, p.musicTiming);
        j.put(Prefs.MUSIC_SOURCE, p.musicSource);
        j.put(Prefs.FACE, p.face);
        j.put(Prefs.FACE_GHOST, p.faceGhost);
        j.put(Prefs.FACE_SECHAND, p.faceSecHand);
        j.put(Prefs.NET_GAIN, p.netGain);
        j.put(Prefs.MIC_GAIN, p.micGain);
        j.put(Prefs.LC_LBL_FOOTER, p.lcLblFooter);
        j.put(Prefs.LC_LBL_X, p.lcLblX);
        j.put(Prefs.LC_LBL_Y, p.lcLblY);
        j.put(Prefs.LC_LBL_SIZE, p.lcLblSize);
        j.put("bpm", AudioReactor.bpm);
        j.put("beatConf", Math.round(AudioReactor.beatConf * 100));
        j.put("lvBass", AudioReactor.meter(AudioReactor.hitBass));
        j.put("lvMid", AudioReactor.meter(AudioReactor.hitMid));
        j.put("lvHigh", AudioReactor.meter(AudioReactor.hitTreb));
        j.put("musicNow", AudioReactor.music);
        j.put("micStatus", AudioReactor.status);
        j.put(Prefs.SECBAR, p.secBar);
        j.put(Prefs.SECBAR_H, p.secBarH);
        j.put(Prefs.AMBIENT, p.ambient);
        j.put(Prefs.AMBIENT_STR, p.ambientStr);
        j.put(Prefs.SHIFT, p.shift);
        j.put(Prefs.AUTO_ON, p.autoOn);
        j.put(Prefs.AUTO_MIN, p.autoMin);
        j.put(Prefs.AUTO_MAX, p.autoMax);
        j.put(Prefs.MANUAL_BRI, p.manualBri);
        j.put(Prefs.DARK_LUX, Math.round(p.darkLux));
        j.put(Prefs.BRIGHT_LUX, Math.round(p.brightLux));
        j.put(Prefs.POWER_SAVE, p.powerSave);
        j.put(Prefs.CHG_ON, p.chgOn);
        j.put(Prefs.CHG_STOP, p.chgStop);
        j.put(Prefs.CHG_START, p.chgStart);
        j.put("hasPass", p.webPass.length() > 0);
        j.put(Prefs.DIG_X, p.digX);
        j.put(Prefs.DIG_Y, p.digY);
        j.put(Prefs.DIG_SIZE, p.digSize);
        j.put("tv", Tune.values());
        j.put(Prefs.BATT_ON, p.battOn);
        j.put(Prefs.BATT_POS, p.battPos);
        j.put(Prefs.BATT_SIZE, p.battSize);

        // live status
        j.put("lux", Live.lux < 0 ? JSONObject.NULL : Math.round(Live.lux));
        j.put("backlight", Live.backlight < 0 ? JSONObject.NULL : Math.round(Live.backlight));
        float cpu = Status.cpuTemp();
        j.put("cpuTemp", Float.isNaN(cpu) ? JSONObject.NULL : Math.round(cpu * 10) / 10.0);
        Status s = Status.read(app);
        j.put("battPct", s.percent());
        j.put("battMv", s.voltageMv);
        j.put("battTemp", s.tempTenths <= -1000 ? JSONObject.NULL : s.tempTenths / 10.0);
        j.put("battStatus", s.statusText());
        j.put("plugged", s.pluggedText());
        j.put("cellMv", s.cellMv());
        j.put("restMv", Status.restingMv());
        j.put("battState", s.stateText(app));
        j.put("battHealth", s.healthText(app));
        j.put("chgSupported", ChargeLimiter.supported());
        j.put("chgNote", Live.chargeNote);
        j.put("powerReport", Live.powerReport);
        j.put(Prefs.AUTO_UPDATE, p.autoUpdate);
        j.put("updateNote", Live.updateNote);
        j.put("hasToken", Prefs.sp(app).getString(Prefs.GH_TOKEN, "").length() > 0);
        j.put("ip", Status.ip(app) == null ? "" : Status.ip(app));
        j.put("time", System.currentTimeMillis());
        return j;
    }

    private void save(JSONObject j) {
        SharedPreferences.Editor e = Prefs.sp(app).edit();
        if (j.has(Prefs.DIGIT_COL)) e.putInt(Prefs.DIGIT_COL, colour(j.optString(Prefs.DIGIT_COL), 0xFFFFFFFF));
        if (j.has(Prefs.BG_COL)) e.putInt(Prefs.BG_COL, colour(j.optString(Prefs.BG_COL), 0xFF000000));
        if (j.has(Prefs.GLOW_AM_COL)) e.putInt(Prefs.GLOW_AM_COL, colour(j.optString(Prefs.GLOW_AM_COL), 0xFFFFD24A));
        if (j.has(Prefs.GLOW_PM_COL)) e.putInt(Prefs.GLOW_PM_COL, colour(j.optString(Prefs.GLOW_PM_COL), 0xFFFF7A1A));
        if (j.has(Prefs.LBL_X)) e.putInt(Prefs.LBL_X, Prefs.clamp(j.optInt(Prefs.LBL_X), 0, 100));
        if (j.has(Prefs.LBL_Y)) e.putInt(Prefs.LBL_Y, Prefs.clamp(j.optInt(Prefs.LBL_Y), 0, 100));
        if (j.has(Prefs.LBL_SIZE)) e.putInt(Prefs.LBL_SIZE, Prefs.clamp(j.optInt(Prefs.LBL_SIZE), 3, 40));
        if (j.has(Prefs.ORIENT)) e.putInt(Prefs.ORIENT, Prefs.clamp(j.optInt(Prefs.ORIENT), 0, 3));
        if (j.has(Prefs.DIG_X)) e.putInt(Prefs.DIG_X, Prefs.clamp(j.optInt(Prefs.DIG_X), 0, 100));
        if (j.has(Prefs.DIG_Y)) e.putInt(Prefs.DIG_Y, Prefs.clamp(j.optInt(Prefs.DIG_Y), 0, 100));
        if (j.has(Prefs.DIG_SIZE)) e.putInt(Prefs.DIG_SIZE, Prefs.clamp(j.optInt(Prefs.DIG_SIZE), 40, 100));
        if (j.has(Prefs.BATT_POS)) e.putInt(Prefs.BATT_POS, Prefs.clamp(j.optInt(Prefs.BATT_POS), 0, 3));
        if (j.has(Prefs.BATT_SIZE)) e.putInt(Prefs.BATT_SIZE, Prefs.clamp(j.optInt(Prefs.BATT_SIZE), 3, 15));
        String[] cols = {Prefs.TOD_MORN, Prefs.TOD_NOON, Prefs.TOD_EVE, Prefs.TOD_NIGHT};
        for (String k : cols) if (j.has(k)) e.putInt(k, colour(j.optString(k), 0xFFFFFFFF));
        String[] bgCols = {Prefs.BG_NIGHT, Prefs.BG_MORN, Prefs.BG_NOON, Prefs.BG_EVE};
        for (String k : bgCols) if (j.has(k)) e.putInt(k, colour(j.optString(k), 0xFF000000));
        if (j.has(Prefs.MUSIC_SENS)) e.putInt(Prefs.MUSIC_SENS, Prefs.clamp(j.optInt(Prefs.MUSIC_SENS), 1, 100));
        if (j.has(Prefs.MUSIC_KNOCK)) e.putInt(Prefs.MUSIC_KNOCK, Prefs.clamp(j.optInt(Prefs.MUSIC_KNOCK), 1, 100));
        if (j.has(Prefs.MUSIC_METHOD)) e.putInt(Prefs.MUSIC_METHOD, Prefs.clamp(j.optInt(Prefs.MUSIC_METHOD), 0, 2));
        if (j.has(Prefs.FACE)) e.putInt(Prefs.FACE, Prefs.clamp(j.optInt(Prefs.FACE), 0, Prefs.FACE_NAMES.length - 1));
        if (j.has(Prefs.FACE_GHOST)) e.putBoolean(Prefs.FACE_GHOST, j.optBoolean(Prefs.FACE_GHOST));
        if (j.has(Prefs.FACE_SECHAND)) e.putBoolean(Prefs.FACE_SECHAND, j.optBoolean(Prefs.FACE_SECHAND));
        if (j.has(Prefs.NET_GAIN)) e.putInt(Prefs.NET_GAIN, Prefs.clamp(j.optInt(Prefs.NET_GAIN), -30, 30));
        if (j.has(Prefs.MIC_GAIN)) e.putInt(Prefs.MIC_GAIN, Prefs.clamp(j.optInt(Prefs.MIC_GAIN), -30, 30));
        if (j.has(Prefs.LC_LBL_FOOTER)) e.putBoolean(Prefs.LC_LBL_FOOTER, j.optBoolean(Prefs.LC_LBL_FOOTER));
        if (j.has(Prefs.LC_LBL_X)) e.putInt(Prefs.LC_LBL_X, Prefs.clamp(j.optInt(Prefs.LC_LBL_X), 0, 100));
        if (j.has(Prefs.LC_LBL_Y)) e.putInt(Prefs.LC_LBL_Y, Prefs.clamp(j.optInt(Prefs.LC_LBL_Y), 0, 100));
        if (j.has(Prefs.LC_LBL_SIZE)) e.putInt(Prefs.LC_LBL_SIZE, Prefs.clamp(j.optInt(Prefs.LC_LBL_SIZE), 3, 40));
        if (j.has(Prefs.MUSIC_TIMING)) e.putInt(Prefs.MUSIC_TIMING, Prefs.clamp(j.optInt(Prefs.MUSIC_TIMING), 0, 2));
        if (j.has(Prefs.MUSIC_SOURCE)) e.putInt(Prefs.MUSIC_SOURCE, Prefs.clamp(j.optInt(Prefs.MUSIC_SOURCE), 0, 2));
        if (j.has(Prefs.MUSIC_STYLE)) e.putInt(Prefs.MUSIC_STYLE, Prefs.clamp(j.optInt(Prefs.MUSIC_STYLE), 0, 6));
        if (j.has(Prefs.MUSIC_PULSE)) e.putInt(Prefs.MUSIC_PULSE, Prefs.clamp(j.optInt(Prefs.MUSIC_PULSE), 0, 100));
        if (j.has(Prefs.SECBAR_H)) e.putInt(Prefs.SECBAR_H, Prefs.clamp(j.optInt(Prefs.SECBAR_H), 1, 10));
        if (j.has(Prefs.AMBIENT_STR)) e.putInt(Prefs.AMBIENT_STR, Prefs.clamp(j.optInt(Prefs.AMBIENT_STR), 1, 100));
        if (j.has(Prefs.GLOW_STR)) e.putInt(Prefs.GLOW_STR, Prefs.clamp(j.optInt(Prefs.GLOW_STR), 1, 100));
        String[] bools = {Prefs.H24, Prefs.AMPM, Prefs.BLINK, Prefs.SHIFT, Prefs.AUTO_ON,
                Prefs.POWER_SAVE, Prefs.CHG_ON, Prefs.GLOW, Prefs.AUTO_UPDATE, Prefs.TOD_ON, Prefs.BG_TOD_ON, Prefs.FADE, Prefs.SECBAR, Prefs.AMBIENT, Prefs.MUSIC, Prefs.BATT_ON};
        for (String k : bools) if (j.has(k)) e.putBoolean(k, j.optBoolean(k));
        if (j.has(Prefs.AUTO_MIN)) e.putInt(Prefs.AUTO_MIN, Prefs.clamp(j.optInt(Prefs.AUTO_MIN), 1, 100));
        if (j.has(Prefs.AUTO_MAX)) e.putInt(Prefs.AUTO_MAX, Prefs.clamp(j.optInt(Prefs.AUTO_MAX), 1, 100));
        if (j.has(Prefs.MANUAL_BRI)) e.putInt(Prefs.MANUAL_BRI, Prefs.clamp(j.optInt(Prefs.MANUAL_BRI), 1, 100));
        if (j.has(Prefs.CHG_STOP)) e.putInt(Prefs.CHG_STOP, Prefs.clamp(j.optInt(Prefs.CHG_STOP), 30, 100));
        if (j.has(Prefs.CHG_START)) e.putInt(Prefs.CHG_START, Prefs.clamp(j.optInt(Prefs.CHG_START), 20, 95));
        JSONObject tv = j.optJSONObject("tune");
        if (tv != null) {
            java.util.Iterator<String> it = tv.keys();
            while (it.hasNext()) {
                String k = it.next();
                int i = Tune.index(k);
                if (i >= 0) e.putFloat("t_" + k, Tune.clamp(Tune.ALL[i], (float) tv.optDouble(k, Tune.ALL[i].def)));
            }
        }
        if (j.has("tuneReset")) Tune.reset(e, j.optInt("tuneReset"));
        String np = j.optString("newPass", "");
        if (np.length() > 0) e.putString(Prefs.WEB_PASS, np);
        if (j.optBoolean("clearPass", false)) e.putString(Prefs.WEB_PASS, "");
        String tok = j.optString("ghToken", "").trim();
        if (tok.length() > 0) e.putString(Prefs.GH_TOKEN, tok);
        if (j.optBoolean("clearToken", false)) e.putString(Prefs.GH_TOKEN, "");
        e.apply();
        if (j.has(Prefs.CHG_ON) || j.has(Prefs.CHG_STOP) || j.has(Prefs.CHG_START)) {
            new Thread(new Runnable() {
                @Override public void run() { ChargeLimiter.check(app); }
            }).start();
        }
    }

    private static String hex(int c) {
        return String.format(Locale.US, "#%06x", c & 0xFFFFFF);
    }

    private static int colour(String s, int fallback) {
        try { return Color.parseColor(s) | 0xFF000000; } catch (Exception e) { return fallback; }
    }

    // ------------------------------------------------------------------ low level

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) break;
        }
        return (c < 0 && sb.length() == 0) ? null : sb.toString();
    }

    private static void sendJson(OutputStream out, JSONObject j) throws Exception {
        send(out, 200, "application/json; charset=utf-8", j.toString().getBytes("UTF-8"), null);
    }

    private static void send(OutputStream out, int code, String type, byte[] body, String extra) throws Exception {
        String reason = code == 200 ? "OK" : code == 401 ? "Unauthorized" : "Not Found";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n"
                + (extra == null ? "" : extra)
                + "\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.write(body);
        out.flush();
    }
}
