# TrixRide

An Android app that records motorcycle rides in the background: speed, distance, route, lean angle,
acceleration/braking and cornering g. Rides can start automatically when your Cardo connects.
Everything stays on the phone (no account, no server).

Works on Android 13 and newer (tested design targets: Pixel 10 Pro XL, Galaxy S25).

---

## 1. Getting the app

Every push to `main` is built automatically by GitHub Actions (see `.github/workflows/build.yml`).
On your phone, open this repository's **Releases** page, tap the newest `TrixRide-1.N.apk`, and install it.
The first time, Android asks to allow installs from your browser; allow it and tap the file again.
Updates install over the previous version and keep your rides and settings.

All builds (GitHub and Android Studio) are signed with the same key (`app/trixride-debug.keystore`),
so any build can update any other. The version number shows at the bottom of the Setup screen.

## 2. Building yourself (optional)

Open the project folder in Android Studio (Gradle JDK: Java 21), then **Build → Build APK(s)**.
Local builds are version 1.1, so they won't install over a newer GitHub build without uninstalling first.

## 3. In-app setup (on each phone)

The Setup screen opens on first launch (and is always available from the main screen). Work down the list:

1. **Location**: allow, and choose *Precise*.
2. **Allow all the time**: needed so a ride can start on its own while the phone is in your pocket or Maps is open.
3. **Notifications**: shows the "Recording ride" notification with a Stop button.
4. **Nearby devices**: lets the app see your Cardo connect.
5. **Battery: unrestricted**.
   - **Galaxy only (5b):** App info → Battery → *Unrestricted*. Then Settings → Battery (or Device care → Battery) →
     *Background usage limits*: add TrixRide to **Never sleeping apps** and turn off **Put unused apps to sleep**.
6. **Choose Cardo**: pick the headset from your paired devices (pair it in Bluetooth settings first).
7. **Zero the lean angle**: phone in the handlebar mount, bike held upright off the kickstand, engine off, tap *Zero now*, hold still 2 s.
8. **Units**: mph by default; tap to switch to km/h.

## 4. Riding

- **Auto:** turn on the Cardo, ride. Recording starts when it connects and ends 2 minutes after it disconnects
  (or after 10 minutes parked). If an auto-recording never reached ~16 mph or never leaned past 10°, it is discarded,
  so wearing the Cardo for something else doesn't leave junk rides.
- **Manual:** *Start ride / Stop ride* on the main screen, or *Stop* in the notification. Manual rides are always kept
  (they end themselves after 30 minutes parked).
- Google Maps can run at the same time; it doesn't interfere.
- Keep the phone on USB power for longer rides. Navigation + GPS + sensors work it hard, especially in the sun.

## 5. Viewing rides

Tap a ride for its summary: a header, the route map colored by speed or lean (green → red), a grid of stats
(distance, moving/total time, top/average speed, climb, braking, acceleration, cornering force), a **Lean** section
(dial with your deepest lean each way, the lean counter, depth breakdown, a smoothed lean-over-time graph and a few
facts), and speed and braking graphs.

The **lean counter** counts each separate corner where the bike leaned past a threshold (30° by default; change it
to 25/30/35/40° in Setup), split left vs right, with a breakdown at 20°+, 30°+, 40°+ and 45°+ and a few fun facts
(time spent leaned over, longest sweeper, which way you favored). A lean counts once it passes the threshold at
riding speed and ends when the bike comes back 5° under it, so hovering right at the line isn't counted twice. It's
calculated from the saved ride data, so changing the threshold updates every past ride too. **Export GPX** (for Strava, Google Earth, etc.) and **Export CSV** (all data at 10 samples/s)
save to *Downloads/TrixRide* and open the share sheet. Long-press a ride in the list to delete it.

---

## How the numbers are calculated

- **Speed / distance / route:** phone GPS (about 1 update per second). Distance ignores GPS jitter while stopped.
- **Lean angle:** gyroscope roll rate (fast and smooth) blended with a reference that combines the accelerometer tilt
  and the lean a corner requires at that speed and turn rate, `atan(speed × turn rate / g)`. The accelerometer
  alone would read ~0° in a steady corner, which is why the second term is needed. The app also re-learns the mount
  angle while you ride, so a mount that shifted or a missed "Zero" corrects itself after a minute or so of riding.
  Expect roughly ±1–2° in steady corners; quick flicks may read slightly low for a moment.
- **Accel / braking (g):** accelerometer along the direction of travel, with its slow bias (hills, mount angle)
  corrected against GPS speed changes.
- **Cornering g:** speed × turn rate.
- Lean and cornering stats only count above ~9 mph, so parking-lot turns (where the bars turn a lot and the
  handlebar-mounted phone turns with them) don't skew the numbers.

## Troubleshooting

- **Auto-start didn't happen:** open Setup and check steps 2, 4, 5 (and 5b on Samsung) are all done and the right
  Cardo is chosen. If Android blocks the start, you'll get a "Cardo connected — tap to start" notification instead.
- **Lean looks off by a constant amount:** redo *Zero* with the bike truly upright, or just ride a few minutes; it self-corrects.
- **Map is blank:** map tiles download from OpenStreetMap, so the phone needs data. The ride data itself is never affected.

## Files

```
app/src/main/java/com/trixride/
  RideRecordingService.kt   background recording (foreground service), auto-stop rules
  RideRecorder.kt           per-ride stats + 10 Hz CSV writing, ride/no-ride check
  MotionFusion.kt           lean / g-force sensor fusion
  BluetoothTriggerReceiver.kt  Cardo auto-start
  MainActivity.kt           ride list, start/stop
  SetupActivity.kt          permissions, Samsung steps, Cardo picker, zeroing, units
  RideDetailActivity.kt     summary, map, graphs, export
  ChartView.kt, Storage.kt, Ui.kt
```
Ride data lives in the app's private storage: `files/rides/<date_time>/summary.json` and `samples.csv`.
