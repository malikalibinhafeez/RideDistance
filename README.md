# RideDistance

RideDistance is a lightweight Android app for inDrive bike riders in Pakistan. It shows a
small floating button **automatically when inDrive opens**, reads a ride request screen only
when you tap the bubble (with Android's one-shot screen-capture consent), recognises text
on-device with ML Kit, and calculates **actual road distance** using OSRM. Ride details stay
in memory; nothing is uploaded.

> The overlay never taps, accepts, rejects, or otherwise interacts with inDrive buttons.
> There is no continuous screen recording and no continuous GPS tracking.

**Download:** [RideDistance-arm64.apk](https://github.com/malikalibinhafeez/RideDistance/releases/latest/download/RideDistance-arm64.apk)
(8 MB, recommended) · [Universal APK](https://github.com/malikalibinhafeez/RideDistance/releases/latest/download/RideDistance-universal.apk)
(11.3 MB, also works on older 32-bit ARM phones)

## What is included

- Works on **Android 5.0 (API 21) and newer**, including Android 14/15.
- Dark Jetpack Compose dashboard with permission status and overlay controls.
- Bubble appears automatically when inDrive is in the foreground and hides over other apps
  (uses the one-time *Usage access* permission; no usage history is stored).
- Draggable floating overlay: **tap to read the ride**, hold to expand the panel.
- One-tap flow: OCR + address lookup + road-distance calculation. When both addresses have
  one clear match, the result appears without opening another screen; otherwise a review
  screen opens so the rider can correct the pickup/drop-off.
- One-shot MediaProjection capture: consent is requested for **each** read, the overlay is
  briefly hidden so it cannot cover inDrive text, and the projection is released as soon as
  the bitmap is captured.
- On-device OCR with the bundled Google ML Kit Latin model (works offline).
- OCR label review screen; if pickup/drop-off cannot be detected you get
  “Location not detected. Please select manually.”
- Manual OpenStreetMap selection and Nominatim search; manual calculation always works.
- OSRM road distance for rider → pickup, pickup → drop-off, and the total.
- Low data use: rider → pickup → drop-off is fetched in **one** OSRM request, route geometry
  is simplified, and recent address/route results are cached in memory.
- Route map with OSM tiles, markers, polyline, attribution, and a disk tile cache.
- Settings: KM/meters, map zoom, overlay opacity, bubble size, OCR/GPS/auto-calculate
  toggles, service URLs, clear tile cache, About, MIUI background tips.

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
| Release APK (arm64-v8a, release-signed) | `dist/RideDistance-arm64.apk` | 8.0 MB (8,355,389 bytes) |
| Release APK (universal ARM, release-signed) | `dist/RideDistance-universal.apk` | 11.3 MB (11,879,743 bytes) |

SHA-256:

```text
932f211bae2d5c324b2685b7a12a3cd4b7ce5eeddfaddcecbba33d087d426c4f  RideDistance-arm64.apk
ae56deb886b173252942884917f99d30711ac14b95c4931c95d7ef61d235a741  RideDistance-universal.apk
```

Both release APKs include only ARM ABIs (`arm64-v8a`, plus `armeabi-v7a` in the universal
APK) and use compressed native libraries. That keeps the download well under 15 MB. The
arm64-only APK is recommended for current phones such as the Redmi 10C; the universal APK
also covers older 32-bit ARM phones. x86/x86_64 emulators and Android 4.x are not supported.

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

1. Increase `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build and create the downloadable APKs:

   ```bash
   ./gradlew assembleRelease
   ./scripts/sign-release.sh
   ```

3. Publish a new GitHub Release with the **same asset names**
   (`RideDistance-arm64.apk`, `RideDistance-universal.apk`).
4. Share the same `releases/latest/download/RideDistance-arm64.apk` link. Android offers an
   in-place update because the package name and signing key are unchanged.

Never change `applicationId` or the signing key after riders install the app.

## First-time permissions

1. **Display over other apps** — Home → *Grant display-over-other-apps permission*, then
   enable RideDistance and return.
2. **Usage access** — tap *Grant usage access for auto-show* and enable RideDistance under
   *Apps with usage access*. This is what lets the bubble appear only over inDrive. Without
   it the bubble stays visible over every app (still usable, but less tidy).
3. **Location** — tap *Grant location*. Choose “While using the app”. GPS is requested
   only when you calculate or refresh.
4. **Notifications** — Android 13+ asks for POST_NOTIFICATIONS. This is used for the
   persistent overlay notification and the screen-capture consent prompt.
5. **Screen capture** — only when you tap the bubble. Android shows its own consent dialog
   every time. No screenshot is taken if you deny it.

On Android 14+, if location permission is denied, the overlay itself needs one-time
screen-capture consent to start (Android requires a valid foreground-service type). The
rider can still use the manual calculator without granting anything.

### Xiaomi / MIUI (Redmi 10C)

Open Home → *Xiaomi / MIUI background tips* in the app. Recommended:
Autostart ON, battery saver “No restrictions”, lock the app in Recent Apps, and allow
overlay + usage access + location. RideDistance does not attempt to bypass MIUI restrictions.

## Usage

1. Open RideDistance, grant the permissions above, and tap **Start Overlay** once.
2. Open inDrive. The floating bubble appears automatically and hides when you leave inDrive.
3. When a ride request appears, **tap the bubble once**. On the first read, approve Android's
   screen-capture dialog. The bubble hides during capture so it does not cover the request.
4. RideDistance reads the screen on-device and looks up the pickup and drop-off:
   - If each address has **one clear match**, the distance is calculated immediately and the
     panel opens with the result — no extra confirmation screen.
   - If an address is ambiguous or missing, the confirmation screen opens. Pick the correct
     match or choose the location manually.
   If nothing is detected you will see: “Location not detected. Please select manually.”
5. The overlay shows:
   - Pickup Distance: rider location → pickup
   - Drop-off Distance: pickup → drop-off
   - Total Distance: sum of the two routed segments
6. **Hold the bubble** to open the full panel (Calculate, Manual Edit, Show Route, Minimize,
   Close).
7. **Show Route** opens the OpenStreetMap screen with the route line.
8. **Manual Edit** opens the map search. You can search Pakistani areas/roads/societies,
   tap the map, and drag markers. GPS is not required for manual selection.
9. **Minimize** collapses the bubble; **Close** stops the service.

**Auto-show, not auto-accept:** the bubble opens by itself over inDrive, but reading the ride
still needs one tap. Android 14+ requires fresh screen-capture consent for each capture, and
silently watching the screen would be a privacy and inDrive-account risk. RideDistance does
not use an AccessibilityService to click inDrive buttons.

**Demo mode** on Home loads clearly labelled sample Lahore locations. Distances shown in
demo mode are still real OSRM route calculations between those sample coordinates; no
numbers are invented.

## Privacy and data use

- No login, account, Firebase, analytics, or server-side ride storage.
- OCR runs locally with the bundled Google ML Kit text model.
- Screenshots are kept only in memory, processed once, and recycled immediately.
- Usage access is used only to check whether inDrive is the current foreground app. No usage
  history is stored, analysed, or uploaded.
- No continuous screen recording and no continuous GPS polling.
- Preferences are stored in DataStore; ride details are not persisted.
- OSRM and Nominatim are the only network services used by default. Both base URLs can be
  changed in Settings → Services (advanced).
- To reduce mobile data, recent address lookups and route results are cached in memory for a
  short time. Caches disappear when the process is stopped.

## Technical notes

- Kotlin, Jetpack Compose + Material 3, MVVM with lightweight repositories.
- WindowManager overlay (draggable, orientation-safe), MediaProjection, ML Kit.
- osmdroid + OpenStreetMap tiles with local tile cache; attribution is shown in the map UI.
- Retrofit/OkHttp for configurable OSRM routing and Nominatim geocoding.
- `minSdk 21` (Android 5.0) and `targetSdk 35`. The app is tested against Android SDK 35
  APIs; older Android versions use guarded fallbacks (legacy overlay window type and
  string-based system-service lookups).
- Foreground service declares `mediaProjection|location`. The service starts with the
  location type when location permission is granted; otherwise it starts with the
  mediaProjection type after an explicit one-time consent. The projection type is upgraded
  before `getMediaProjection()` is called, as Android 14 requires.
- A fresh consent Intent is requested for every capture. `getMediaProjection()` is called
  once per consent, `createVirtualDisplay()` is called once, and the projection is released
  immediately after the bitmap is read.
- Auto-show uses `UsageStatsManager.queryEvents()` every 1.5 seconds while the overlay runs.
  It reads only the latest foreground package name; it does not store a usage history.
- OSRM's standard `driving` profile is **not** motorcycle-specific. The routing layer is
  isolated behind `RoutingManager` so a motorcycle provider can be added.
- Rider → pickup → drop-off is requested as one OSRM route with two legs. Route geometry is
  requested in simplified form, and recent route/geocoding responses are cached in memory
  with a short TTL to avoid duplicate requests.
- Distance format honours the setting; below 1 KM it shows meters. Results are labelled
  “calculated road distance”, not exact distance.

## Testing checklist (run on the physical device)

1. Install APK; open Home; verify status cards.
2. Grant overlay, usage access, location and notifications; start overlay.
3. Open inDrive; verify the bubble appears automatically and hides over other apps.
4. Return to RideDistance; verify the bubble hides. Reopen inDrive; verify it returns.
5. Tap the bubble; approve capture; verify OCR runs and the result appears without opening
   another screen when the match is clear.
6. Test an ambiguous or missing address; verify the confirmation screen opens and manual
   selection still works.
7. Manual pickup search (e.g. “Liberty Market Lahore”); select result.
8. Manual drop-off search (e.g. “DHA Phase 5 Lahore”); select result.
9. Tap Calculate; verify pickup/drop-off/total and route line.
10. Disable GPS and repeat — pickup distance must be unavailable, not fabricated.
11. Enable airplane mode and calculate — an error must be shown, no stale result reused.
12. Deny capture; verify the “Location not detected / manual” path.
13. Rotate the screen; verify the bubble is clamped on screen.
14. Stop overlay; restart app; verify Home status.
15. Monitor battery/memory over a short ride; no continuous capture or GPS must occur.
16. Test once on Android 5/6 if available, to confirm the legacy overlay window and
    string-based service lookups.

## Known limitations

- **Physical-device testing was not available in this build environment.** Compilation,
  release minification/R8, APK signing, manifest inspection, and live OSRM/Nominatim
  responses were verified; on-device behaviour (MIUI restrictions, the actual inDrive
  screen layout, MediaProjection timing, GPS accuracy) remains unverified and must be
  checked on a real phone.
- **Reading a ride needs one tap.** Android 14+ requires fresh screen-capture consent for
  every capture. True zero-tap reading would need an AccessibilityService or continuous
  screen capture, which RideDistance deliberately does not use because of privacy, inDrive
  terms/account risk, and battery use.
- OCR uses label/text heuristics. inDrive layouts, fonts or Urdu-only screens may not be
  detected; manual selection is always available.
- Public Nominatim usage is rate-limited to about one request per second by the app. For
  heavy use, configure your own geocoding service.
- Public OSRM may be unavailable or rate-limited. The app shows an error instead of a
  made-up distance.
- MIUI may stop background services aggressively; the in-app tips describe the supported
  settings to reduce this.
- Route geometry is the OSRM driving profile; it is not a bike-specific or traffic-aware
  route.
- The release APKs support ARM phones only (`arm64-v8a`, `armeabi-v7a`). x86/x86_64
  emulators and Android 4.x are not supported.

## License

[MIT](LICENSE) © 2026 Malik Ali Bin Hafeez
