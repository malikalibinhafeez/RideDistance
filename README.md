# RideDistance

RideDistance is a lightweight Android app for inDrive bike riders in Pakistan. It shows a
small floating button over other apps, reads a ride request screen only when you explicitly
authorize a one-shot screen capture, recognises text on-device with ML Kit, and calculates
**actual road distance** using OSRM. Ride details stay in memory; nothing is uploaded.

> The overlay never taps, accepts, rejects, or otherwise interacts with inDrive buttons.
> There is no continuous screen recording and no continuous GPS tracking.

**Download:** [RideDistance-arm64.apk](https://github.com/malikalibinhafeez/RideDistance/releases/latest/download/RideDistance-arm64.apk)
(15 MB, recommended) · [Universal APK](https://github.com/malikalibinhafeez/RideDistance/releases/latest/download/RideDistance-universal.apk)
(45 MB)

## What is included

- Dark Jetpack Compose dashboard with permission status and overlay controls.
- Draggable floating overlay (expand, minimise, close) that stays above inDrive.
- One-shot MediaProjection capture: consent is requested for **each** read, the overlay is
  briefly hidden so it cannot cover inDrive text, and the projection is released as soon as
  the bitmap is captured.
- On-device OCR with the bundled Google ML Kit Latin model (works offline).
- Auto-detect (optional accessibility service): while the overlay is running, a ride
  offer opening in inDrive is read automatically — pickup distance, ride distance and
  total appear in the overlay with no tapping. It reads only the inDrive window,
  addresses are never logged or stored, and it never interacts with inDrive buttons.
  Enable it from the home screen card (Settings > Accessibility > Installed apps >
  RideDistance auto-detect).
- OCR label review screen; if pickup/drop-off cannot be detected you get
  “Location not detected. Please select manually.”
- Manual OpenStreetMap selection and Nominatim search; manual calculation always works.
- OSRM road distance for rider → pickup, pickup → drop-off, and the total.
- Route map with OSM tiles, markers, polyline, attribution, and a disk tile cache.
- Settings: KM/meters, map zoom, overlay opacity, bubble size, OCR/GPS toggles, service
  URLs, clear tile cache, About, MIUI background tips.

## Build

Requirements: Android Studio Ladybug or newer (or Gradle 8.7 + JDK 17), Android SDK
platform 35 and build-tools 35.0.0.

```bash
cd RideDistance
./gradlew assembleDebug
```

Verified build outputs from this project:

| Artifact | Path | Size |
|---|---|---|
| Debug APK (universal, debug-signed) | `app/build/outputs/apk/debug/app-debug.apk` | 63.3 MB |
| Release APK (universal, release-signed) | `dist/RideDistance-universal.apk` | 45.0 MB |
| Release APK (arm64-v8a only, release-signed) | `dist/RideDistance-arm64.apk` | 15.0 MB |

SHA-256:

```text
c91af392715ae9e57d0143b972c9856d356083e81fc640fbfce3dbe69fef9839  RideDistance-arm64.apk
7e6eecdc7e25a7ebdcbc56674e81af506efffc8d130edea96d231a3e52645075  RideDistance-universal.apk
01bb8b79468c8894668e06c8d1fc256983c8c8467a9dd23b020a99524c38515b  app-debug.apk
```

The debug APK is large because it keeps all four ABIs of the ML Kit native OCR engine and
does not shrink the extended Material icon set. The minified release build shrinks the dex
from about 64 MB to 3.9 MB. The arm64-only build is the recommended APK for the Redmi 10C
(arm64-v8a).

Release APKs are signed with a dedicated 4096-bit RSA release key stored in
`signing/ridedistance-release.jks`. The keystore and `signing/keystore.properties` are
gitignored and **must be backed up**. If that key is lost, existing installations cannot
receive updates signed by the same app and riders would have to uninstall first.

## Download for riders

The APK is published as a GitHub Release asset. Riders do not need a GitHub account:

```text
https://github.com/malikalibinhafeez/RideDistance/releases/latest/download/RideDistance-arm64.apk
```

The asset name is deliberately version-free, so the same “latest” link always serves the
newest build. Share that link with riders (WhatsApp, SMS, etc.). The universal APK is at
the same URL with `RideDistance-universal.apk`.

## Install

Copy the APK to the Redmi 10C and open it, or connect the phone with USB debugging and run:

```bash
adb install -r dist/RideDistance-arm64.apk
```

Android will ask for unknown-source installation permission on first install. Release
updates install over older release versions because the package name and signing key stay
the same. If a debug-key build was installed earlier, uninstall it once first.

## Publishing an update

Installed apps check GitHub Releases on launch (at most every 6 hours) and
offer a one-tap in-app update — no file needs to be sent to riders again.
To publish:

1. Increase `versionCode` and `versionName` in `app/build.gradle.kts`
   (e.g. `versionName = "1.2.0"`).
2. Build and create the downloadable APKs, signed with the **same release
   keystore as every previous release**:

   ```bash
   ./gradlew assembleRelease
   ./scripts/sign-release.sh
   ```

3. Create a GitHub Release tagged `vX.Y.Z` matching `versionName`
   (e.g. `v1.2.0`), with the **same asset names**
   (`RideDistance-arm64.apk`, `RideDistance-universal.apk`). The release
   notes are shown in the app's update card.
4. Done. Riders see "Update available" on the home screen, tap Update, and
   confirm the install. The first install for a new rider still uses the
   `releases/latest/download/RideDistance-arm64.apk` link.

Never change `applicationId` or the signing key after riders install the
app, and back up the release keystore — losing it ends in-place updates
for everyone.

## Remote config (no update needed)

`config/app-config.json` on the `main` branch is fetched by installed apps
on launch. Editing it changes behaviour for everyone with **no app
update**:

```json
{"announcement": "", "bannerText": "", "bannerUrl": "", "adsEnabled": false, "minSupportedVersion": "1.0.0"}
```

- `announcement` — yellow dismissible notice on the home screen.
- `bannerText` / `bannerUrl` — tappable banner card (https URL only).
- `adsEnabled` — reserved for future ads; parsed and stored, no ads yet.
- `minSupportedVersion` — builds older than this see a persistent
  "please update" card.

## First-time permissions

1. **Display over other apps** — Home → *Grant display-over-other-apps permission*, then
   enable RideDistance and return.
2. **Location** — tap *Grant location*. Choose “While using the app”. GPS is requested
   only when you calculate or refresh.
3. **Notifications** — Android 13+ asks for POST_NOTIFICATIONS. This is used for the
   persistent overlay notification and the screen-capture consent prompt.
4. **Screen capture** — only when you tap *Capture & Calculate*. Android shows its own
   consent dialog every time. No screenshot is taken if you deny it.

On Android 14+, if location permission is denied, the overlay itself needs one-time
screen-capture consent to start (Android requires a valid foreground-service type). The
rider can still use the manual calculator without granting anything.

### Xiaomi / MIUI (Redmi 10C)

Open Home → *Xiaomi / MIUI background tips* in the app. Recommended:
Autostart ON, battery saver “No restrictions”, lock the app in Recent Apps, and allow
overlay + location. RideDistance does not attempt to bypass MIUI restrictions.

## Usage

1. Open RideDistance and tap **Start Overlay**.
2. Open inDrive and receive a ride request.
3. Tap the floating bubble. It expands into a compact dark card.
4. Tap **Capture & Calculate**, approve Android's screen-capture dialog, then confirm/edit
   the detected addresses. If text is ambiguous, pick the correct match from the list.
   If nothing is detected you will see: “Location not detected. Please select manually.”
5. Tap **Calculate** (or confirm in the review screen). The overlay shows:
   - Pickup Distance: rider location → pickup
   - Drop-off Distance: pickup → drop-off
   - Total Distance: sum of the two routed segments
6. **Show Route** opens the OpenStreetMap screen with the route line.
7. **Manual Edit** opens the map search. You can search Pakistani areas/roads/societies,
   tap the map, and drag markers. GPS is not required for manual selection.
8. Tap the bubble to open the panel (it never opens by itself); the bubble badge shows Rs/km when a ride is detected. **Minimize** (big bottom button) collapses back to the bubble; the corner **✕** hides the bubble completely and stops the overlay.

**Demo mode** on Home loads clearly labelled sample Lahore locations. Distances shown in
demo mode are still real OSRM route calculations between those sample coordinates; no
numbers are invented.

## Privacy and data use

- No login or account, and no server-side ride storage.
- Anonymous install/active counting (v1.2.1+): on first open and once a
  day the app sends only a random install ID generated in the app, the
  app version, the event type and the date to
  `https://rankhive.website/api/ridedistance/ping`, so installs and daily
  active riders can be counted. No name, phone, location or device
  identifiers. Remote config `analyticsEnabled` can switch it off.
- Auto-detect reads the inDrive offer screen text only while the overlay is
  running. The ride distance is drawn on inDrive's map (not in the screen
  text), so when it is missing, one screenshot of the offer screen is taken
  and OCR'd on-device (ML Kit unbundled model, delivered by Google Play) to
  read that bubble. The image is kept only in memory, processed once, and
  recycled immediately — never stored or uploaded.
- No continuous screen recording and no GPS polling.
- Preferences are stored in DataStore; ride details are not persisted.
- Other network use is the GitHub update check / remote config and the
  anonymous counting ping above.

## Technical notes

- Kotlin, Jetpack Compose + Material 3, MVVM with lightweight repositories.
- WindowManager overlay (draggable, orientation-safe), MediaProjection, ML Kit.
- osmdroid + OpenStreetMap tiles with local tile cache; attribution is shown in the map UI.
- Retrofit/OkHttp for configurable OSRM routing and Nominatim geocoding.
- Foreground service declares `mediaProjection|location`. The service starts with the
  location type when location permission is granted; otherwise it starts with the
  mediaProjection type after an explicit one-time consent. The projection type is upgraded
  before `getMediaProjection()` is called, as Android 14 requires.
- A fresh consent Intent is requested for every capture. `getMediaProjection()` is called
  once per consent, `createVirtualDisplay()` is called once, and the projection is released
  immediately after the bitmap is read.
- OSRM's standard `driving` profile is **not** motorcycle-specific. The routing layer is
  isolated behind `RoutingManager.route(from, to)` so a motorcycle provider can be added.
- Distance format honours the setting; below 1 KM it shows meters. Results are labelled
  “calculated road distance”, not exact distance.

## Testing checklist (run on the physical device)

1. Install APK; open Home; verify status cards.
2. Grant overlay, location and notifications; start overlay.
3. Open inDrive; verify bubble stays visible; drag it; expand/minimise.
4. Manual pickup search (e.g. “Liberty Market Lahore”); select result.
5. Manual drop-off search (e.g. “DHA Phase 5 Lahore”); select result.
6. Tap Calculate; verify pickup/drop-off/total and route line.
7. Disable GPS and repeat — pickup distance must be unavailable, not fabricated.
8. Enable airplane mode and calculate — an error must be shown, no stale result reused.
9. Tap Capture & Calculate; approve; verify OCR review screen.
10. Deny capture; verify the “Location not detected / manual” path.
11. Rotate the screen; verify the bubble is clamped on screen.
12. Stop overlay; restart app; verify Home status.
13. Monitor battery/memory over a short ride; no continuous capture or GPS must occur.

## Known limitations

- **Physical-device testing was not available in this build environment.** Compilation,
  release minification/R8, APK signing, manifest inspection, and live OSRM/Nominatim
  responses were verified; on-device behaviour (MIUI restrictions, the actual inDrive
  screen layout, MediaProjection timing, GPS accuracy) remains unverified and must be
  checked on the Redmi 10C.
- OCR uses label/text heuristics with the Latin-script ML Kit model. inDrive layouts
  or fonts may not be detected, and Urdu-script screens cannot be read at all;
  manual selection is always available.
- Public Nominatim usage is rate-limited to about one request per second by the app. For
  heavy use, configure your own geocoding service.
- Public OSRM may be unavailable or rate-limited. The app shows an error instead of a
  made-up distance.
- MIUI may stop background services aggressively; the in-app tips describe the supported
  settings to reduce this.
- Route geometry is the OSRM driving profile; it is not a bike-specific or traffic-aware
  route.

## License

[MIT](LICENSE) © 2026 Malik Ali Bin Hafeez
