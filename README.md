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

- **Auto:** turn on the Cardo. TrixRide arms itself and waits, for as long as the Cardo stays connected, until you
  ride off; the waiting time isn't saved. The ride ends 2 minutes after the Cardo disconnects, or after 20 minutes parked.
  If a recording never reached ~16 mph or half a mile, you're asked to **Keep** or **Discard** it (nothing is deleted
  automatically). A Cardo that was already connected is picked up when you open the app, restart the phone or update.
- **Manual:** *Start ride / Stop ride* on the home screen, or *Stop* in the notification. Manual rides are always kept
  (they end themselves after 30 minutes parked).
- **Auto-start log** (bottom of Settings) shows what happened each time the Cardo connected.
- Google Maps can run at the same time; it doesn't interfere. Keep the phone on USB power for long rides.

## 5. Home screen and rides

- **Home:** this week's rides (tap *Month* for the full calendar), month totals, Lifetime and Medals cards, and recent
  trips. The cog opens Settings, where you can also set your bike's name.
- **Ride screen:** stats, a map colored magenta (slow / upright) to cyan (fast / deep lean), the Lean section with the
  dial, lean counter and graph, speed and braking graphs, **Notes** (saved automatically; a note icon shows on the trip
  card), and GPX/CSV export.
- **Lifetime:** totals, fun comparisons, personal records and 60 medals (bronze, silver, gold) for distance, rides,
  corners, climbing, habits and Utah places. Medals are worked out from all your saved rides, including older ones,
  and you get a notification when a ride unlocks one. Speed isn't rewarded with medals.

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
