# Desk Clock

A full-screen clock app for an old Android phone (built for a Samsung Galaxy S2, GT-I9100). Set it as the home app and the phone boots straight into the clock.

- **Hours and minutes only**, drawn as seven-segment digits as large as the screen allows. No date, no seconds.
- **Time over Wi-Fi:** Android keeps the system clock in sync with internet time servers (NTP), and the app just shows it.
- **Light sensor dimming:** the backlight dims in proportion to the room light and never goes below the "darkest" setting, so the clock stays visible with the lights off. Dimming never changes the colour (colours can change through the day if you want, see Effects).
- **Low power:** it only redraws when something changes. An optional power-saving mode turns off the mobile radio, Bluetooth, GPS and NFC but leaves Wi-Fi on. Most of that needs root.
- **Settings** (long-press the clock), modelled on the ESP32 [bedside_clock](https://github.com/Electrik-rich546456/bedside_clock):
  - Digit colour and background colour (quick swatches or red/green/blue sliders)
  - 12 or 24-hour, AM/PM label, AM/PM background glow, blinking colon, screen orientation (auto from the tilt sensor, landscape or upside down)
  - Small shift every minute to stop AMOLED burn-in
  - Automatic brightness on or off, darkest and brightest levels, **Set dark now** / **Set bright now** calibration, manual brightness
  - Power saving on start, or **Apply power saving now** with a report of what worked
- **Digit position and size:** move the whole number block across or up/down and make it smaller, e.g. to leave room for AM / PM. On the web page you can drag the digits in the preview, which is drawn exactly like the phone (same seven-segment shapes, sizes and positions), so what you see there is what the clock shows.
- **Battery gauge** on the clock face: a small battery with its % in a corner of your choice, in the digit colour. A lightning bolt inside means charging; two bars mean the charge limit is holding.
- **Battery & phone** details on both settings screens, updated live: level, cell voltage (`voltage_now`), the fuel gauge's resting voltage where the kernel shows it, state (charging, held by the charge limit, on battery), power source, health, battery and CPU temperature, charge-limit status and the web address.
- Both settings screens fold up: tap a card's title to open or close it, and which ones are open is remembered. On the phone, colour pickers stay folded until you tap them.
- Back button does nothing. Runs on Android 4.1 and up with no extra libraries.

## Clock styles

Settings → **Clock style** → "How the time looks" (on the phone or the web page):

![The nine clock styles](docs/clock-styles.png)

*Top: seven-segment, modern thin, bold. Middle: dot matrix, nixie tubes, flip clock. Bottom: neon, analogue, words. (Pictures from the web page's preview.)*

- **Seven-segment:** the original look.
- **Modern thin** and **Bold:** large modern fonts; digits cross-fade when they change.
- **Dot matrix (LED):** round LEDs that fade on and off one by one.
- **Nixie tubes:** each digit in a glass tube with a fine mesh, glowing like a neon wire.
- **Flip clock:** split cards; the top flap falls to show the new number.
- **Neon:** glowing outlined digits.
- **Analogue:** clock face with hour, minute and (optional) second hand.
- **Words:** "twenty-three minutes / past / ten", "quarter / to / eleven", "ten / o'clock".
- **LCARS (own colours):** a starship-panel frame like the LCARS lights page: gold header elbow with the date, a rail block, and a blue footer elbow holding the AM/PM and battery pills; condensed gold digits on deep purple. The AM/PM can stay in the footer, or (untick **LCARS: AM / PM in the footer bar**) be a free pill you place anywhere with its own across / down / size sliders or by dragging it in the web preview; that place is kept separately from the other styles. This style uses its own palette instead of your colours; switch to any other style and your colours come back unchanged.

Every style uses your digit and background colours (including through the day), the digit position and size, the AM/PM label, battery gauge, glow and music movement. In the seven digit styles each digit moves on its own; analogue and words move as one. The colon, the AM/PM label and (in LCARS) the date, the header, the left rail and the footer move too, smaller or bigger pieces a little less. **Show the unlit parts** adds faint unlit segments or LEDs, all ten numerals inside each nixie tube, or the numbers 12/3/6/9 on the analogue face. **Analogue: second hand** can be turned off.

## Effects

- **Colour through the day:** the digits blend smoothly between four colours: night (midnight), morning (6 am), midday and evening (6 pm).
- **Background through the day:** the background can blend between its own four colours the same way (defaults: black at midnight, dark blue at 6 am, light at noon, dark amber at 6 pm).
- **Smooth digit changes:** segments fade in and out instead of switching.
- **Seconds bar:** a thin line along the bottom edge that fills up over each minute.
- **Portrait:** an orientation setting with hours above minutes and the colon between them.
- **Ambient background:** two soft colour clouds drift slowly behind the digits, turning through the rainbow every 20 minutes. Lit pixels cost power on AMOLED, so keep the strength low.

## Music

"React to music" listens to the music through the phone's microphone, a lead in the headset jack, or straight from a Linux PC over Wi-Fi (see below), and measures it the way the **projectM / Milkdrop** visualiser does: for bass, mids and treble, the current loudness divided by that band's own average over the last few seconds, so values sit around 1.0 and rise above it on hits, plus a smoothed version. The movement uses ideas from **scottlawsonbc/audio-reactive-led-strip**: levels are squared for contrast and smoothed with a fast-rise / slow-fall filter, so the digits move with the music instead of being kicked about at random.

For a microphone in a room, each band also learns the background noise (fan, hum), and the phone's own auto-gain and noise suppression are switched off. Anything not clearly above the background counts as silence, so the clock goes still when the music stops.

**Move the digits on:** *Hits* (whenever the bass jumps), *The beat* (tracks the tempo, 70-200 BPM, and moves on every predicted beat with beat 1 of the bar harder; sync offsets for the mic and for Wi-Fi make up for the delay) or *Both* (the beat plus big hits in between). While the tempo isn't locked the beat modes use hits. The web page shows the BPM and how sure it is.

Music settings come in three tabs (three cards on the phone): **Basic**, **Advanced** (band edges, what counts as a hit, spring stiffness and damping, stagger, swell, glow mix, frame rate) and **Super advanced** (projectM's loudness rates, every audio-reactive-led-strip filter, the noise gate, and capture: FFT size, hop, sample rate, audio source, window, phone processing). Changed values show in blue, each has a reset, and each tab has "Reset to defaults". The defaults are the values the clock always used.

**Sound from the PC (no script, no wiring):** PipeWire's built-in RTP sink appears on the PC as an ordinary output called "Desk Clock (S2)" that you wire up in a patchbay (qpwgraph, Helvum...). The clock listens on UDP port 46000; while sound arrives it uses that instead of the microphone, and goes back to the mic 1.5 s after it stops. Put this in `~/.config/pipewire/pipewire.conf.d/desk-clock.conf` (change the IP to the phone's), then `systemctl --user restart pipewire`:

```
context.modules = [
  { name = libpipewire-module-rtp-sink
    args = {
      destination.ip   = "192.168.1.214"
      destination.port = 46000
      sess.name        = "Desk Clock"
      audio.format     = "S16BE"
      audio.rate       = 48000
      audio.channels   = 1
      audio.position   = [ MONO ]
      stream.props = {
        node.name        = "desk-clock"
        node.description = "Desk Clock (S2)"
        media.class      = "Audio/Sink"
      }
    }
  }
]
```

The same file is in [`extras/desk-clock.conf`](extras/desk-clock.conf). In qpwgraph, wire your output's `monitor_FL` and `monitor_FR` to **Desk Clock (S2): send_MONO**. The music status then shows "Listening (Wi-Fi from the PC…) – input -18 dB" (or "silent" if nothing is wired in); if it reads 0 dB or says **CLIPPING**, turn **Input gain: Wi-Fi from the PC** down (or up if it's very quiet) until loud parts read about -6 to -3 dB. The microphone / jack has its own gain slider. **Listen to** chooses the source: Automatic (Wi-Fi from the PC, falling back to the microphone when nothing comes in), Wi-Fi only (the microphone is never opened) or Microphone / jack only.

`extras/` also has an unrelated bonus: `all-rooms-sender.conf` / `all-rooms-receiver.conf`, a PipeWire multi-room stereo stream (24-bit, 48 kHz, multicast) for other Linux PCs in the house.

**Line-in:** a lead with a microphone contact (4-pole TRRS) in the headset jack takes over from the built-in mic; the status shows "(headset jack)" or "(phone mic)". Don't connect a line output straight to the mic contact: it expects tens of millivolts and carries a bias voltage. Use a divider and a capacitor (e.g. L and R through 10 k each to a point with 220 Ω to ground, then 10 µF to the mic contact, plus 2.2 k from the mic contact to ground so the phone detects the plug), and leave the phone's headphone contacts unconnected.

- **Music analysis** (choose in settings):
  - **projectM / Milkdrop:** each band compared with its own recent average. Sharp, punchy reactions to hits.
  - **audio-reactive-led-strip:** that project's pipeline: 24 bands from 200 Hz to 10 kHz, squared, one shared auto-gain (instant rise, slow fall), smoothing, then each band against its own slow peak (its "energy" effect). Smoother, follows the overall energy.
  - **Mix:** projectM's punchy hits move the digits, the LED strip's smooth energy drives the swell and background glow.
- **Movement:** each digit is a little body on springs (side to side, up and down, towards you, squash, and three 3D tilts with perspective); so are the colon, the AM/PM label and, in the LCARS style, the date, header, rail and footer. Each has its own stiffness and damping so they move out of step. Modes: **Bounce together**, **Knock about 3D** (default), **Zoom pulse**, **Jelly**, **Ripple** (each hit rolls left to right), **Tumble**, and **Automatic** (a different mode every ~30 s, switching on a hit). The whole clock also swells slightly with the smoothed bass.
- The background glows with the mids and treble. Sliders set sensitivity, movement and glow strength, and the web page has live level meters.

Each block of sound is analysed and thrown away: nothing is recorded or sent. The microphone only runs while the setting is on and the clock is on screen.

## Web settings page

While the clock is running it serves a settings page at `http://<phone-ip>:8080` (the address is shown in the phone's settings screen). It has the same settings as the phone, live light, battery and CPU temperature readings, and the power-saving button.

- User name `admin`, starting password `supersafeclockpasss1234`. Change it on the page: anyone who reads this repo knows the default.
- "Reset web password to the default" in the phone's settings screen puts it back if you forget it.
- The page can be switched off in the phone's settings screen.

## Updates

- **Automatic:** once a day (about 3 am) the clock checks the GitHub releases and, if there's a newer build, downloads it and installs it with root (`pm install -r`), then restarts. Switch it off in settings if you prefer.
- **Check now:** a button on the web page and in the phone's settings screen.
- **Upload an APK:** on the web page, as a backup. Android 4.4's own HTTPS is too old for GitHub, so the updater brings its own: Conscrypt (modern TLS) and an up-to-date list of trusted root certificates.
- **Private repo?** Add a fine-grained GitHub token (read-only Contents on Desk-clock) under Updates on the web page. It's stored only on the phone.
- Watch the updater with `adb logcat -s DeskClock`.
- Android only accepts an update signed with the same key, so only real Desk Clock builds can replace it. Without root, Android's installer opens and needs a tap.

## Charge limit (rooted Galaxy S2)

For a clock that's always on its charger, charging can stop at a set level (default 80%) and start again at a lower one (default 60%), so the battery isn't held full all the time. It uses the S2 battery driver's factory test switch `/sys/class/power_supply/battery/batt_test_value`: writing `3` makes the driver report "overheat" and switch the charger off, `0` puts it back to normal. Turning the limit off or unplugging always restores normal charging. Off by default.

**No root prompts or toasts (optional):** the switch belongs to the system, so the clock asks root each time it flips it. On ROMs with init.d support you can make the switch writable at every boot instead; the clock then writes it directly and never calls `su` for charging:

```
adb shell "su -c 'mount -o remount,rw /system; echo >> /system/etc/init.d/battery; echo chmod 666 /sys/class/power_supply/battery/batt_test_value >> /system/etc/init.d/battery; chmod 755 /system/etc/init.d/battery; mount -o remount,ro /system'"
adb shell "su -c 'chmod 666 /sys/class/power_supply/battery/batt_test_value'"
```

The first line adds it to an init.d script for future boots (here one called `battery`; it's created if missing, but then needs a `#!/system/bin/sh` first line; the empty `echo` first stops the line being glued onto the end of a file that has no final line break). The second applies it now. Any app could then switch charging off, which is fine on a phone used only as a clock.

While it holds, Android shows battery health as "overheat" (that's the switch, not a real temperature) and the phone runs from the battery: the S2 can't run from USB alone with charging off. So the battery drifts down to the lower level, then charges back up. The settings screens explain this in the Health and State lines.

## Running without the original battery (Galaxy S2)

The S2 won't charge or run properly from USB alone: its power chip (MAX8997) needs to see a battery. A single 18650 Li-ion cell works:

- Battery contacts, counted from the right: **1 = +**, **2 = battery detect**, **3 = −**, 4 = unused. Check with a meter on your phone before connecting anything.
- Put a **1.5 kΩ resistor from the detect contact to −**. Without it the kernel logs "batt not detected" and won't charge.
- Use a healthy cell: one that sags straight to cut-off under load has high internal resistance and will cause reboots.
- With the charge limit on, Android shows health "overheat" while it holds (see above). That's expected.

## Tips

- **Shut down cleanly** before cutting power (`adb shell reboot -p`), or use `adb reboot`. Pulling power while Android runs can lose recent settings, both the clock's and Android's own (e.g. which apps are disabled).
- **Back up the clock's settings:** they're in `/data/data/com.electrikrich.deskclock/shared_prefs/clock.xml` (root needed):
  ```
  adb shell "su -c 'cp /data/data/com.electrikrich.deskclock/shared_prefs/clock.xml /sdcard/clock.xml'"
  adb pull /sdcard/clock.xml
  ```
- **Root manager on CyanogenMod / Slim based ROMs:** root is managed inside Settings and has no menu entry on some ROMs (`su -v` shows `com.android.settings`). Open it with:
  ```
  adb shell "su -c 'am start -n com.android.settings/.SubSettings -e :android:show_fragment com.koushikdutta.superuser.PolicyNativeFragment'"
  ```
  There you can stop the "su granted" toast for Desk Clock (it uses root for the charge limit, unless the switch is made writable: see Charge limit). Keep its access on **Allow**.
- On Slim ROMs, keep `com.slim.ota` enabled or Slim Center crashes Settings.

## Versions

The version is visible in three places:

- **In the app:** at the top of the settings screen ("Desk Clock v1.0.7"), and under Android's Settings → Apps → Desk Clock.
- **APK file name:** `desk-clock-v1.0.7.apk`.
- **GitHub release:** each build gets its own release, `Desk Clock v1.0.7`, with `desk-clock-v1.0.7.apk` and `desk-clock-v1.0.7.zip` attached.

How the number is made:

- `version.properties` holds the main version (`VERSION_NAME=1.0`). Change it by hand when you want to (1.1, 2.0…).
- The last part is the GitHub Actions run number. It's also the internal `versionCode`, so it always goes up and every new APK **installs over the old one** without losing settings.

## Building

Every push to `main` builds a signed APK with GitHub Actions and publishes it as a new release in the **Releases** section (tag `v1.0.N`). Nothing goes into Actions artifact storage, so it doesn't use the shared artifact quota.

### Signing key (one-time setup)

The signing key is **not** stored in the repo, so nobody else can sign updates. The build reads it from four repository secrets. Add them under **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the keystore file, base64-encoded on one line |
| `KEYSTORE_PASSWORD` | keystore password |
| `KEY_ALIAS` | `deskclock` |
| `KEY_PASSWORD` | key password |

Keep a backup of the keystore and passwords. If they're lost, a new key means uninstalling the old app before the new one will install.

## Setting it up on the phone

1. Install the APK (allow "Unknown sources" in Settings → Security).
2. Press Home and choose **Desk Clock**, then **Always**.
3. Long-press the clock → set the colours, then calibrate the light sensor: **Set dark now** with the lights off and **Set bright now** with them on.
4. Tick power saving and press **Apply power saving now**. Grant root if asked.

To go back to the normal home screen: long-press the clock → **Choose home app**. On older Android: Settings → Apps → Desk Clock → Clear defaults.
