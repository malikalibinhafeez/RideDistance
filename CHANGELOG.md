# Changelog

All notable changes to RideDistance are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.3.0] - 2026-12-21

### Added

- Preferred areas ("Apna Area"): Settings list of area names
  (unlimited). When a ride's drop-off address contains a saved
  area, the bubble and panel show a star "Apna Area" marker.
  Text matching only; never taps or accepts a ride.

### Fixed

- OCR decimal guard: a ride bubble reading "7,1 km" misread as
  "71 km" (Rs/km 1.9 on device) is corrected to 7.1 km when the
  fare makes the long value implausible, or blanked rather than
  shown wrong.

### Changed

- Simple Rs/km display (v1.2.2): bubble badge and panel no longer
  change colour (green/yellow/red) by rate; the number is always
  shown in plain RankHive yellow.

### Added

- Anonymous install/active counting (v1.2.1): first-open and
  once-a-day ping with only a random install ID, app version, event
  type and date to rankhive.website, so installs and daily active
  riders can be counted. No name, phone, location or device
  identifiers; disclosed on Home and in the README; remote-config
  `analyticsEnabled` kill-switch.

### Fixed

- Ride distance blank/wrong on most offers (forensic fix): the
  overlay now hides itself during the OCR screenshot (the panel was
  covering/dimming the map bubble and its own numbers were read
  back), screenshot scheduling can no longer be silently skipped by
  the timing gate + dedupe, bubble colour sampling is line-level
  with looser thresholds, stale values from previous offers are
  rejected unless colour-confirmed, and screenshot/OCR failures are
  recorded in a Home "Debug — last detect" card instead of being
  swallowed. Home also warns when the running accessibility service
  lacks the screenshot capability (toggle it OFF/ON once).

### Changed

- The panel no longer auto-opens when a ride is detected. Detection
  and OCR run silently, the floating bubble shows a badge with Rs/km
  (or the fare), and the rider taps the bubble to see the full panel.
  A new offer updates the badge/panel in place; back on the request
  list the badge clears. Panel buttons: one big full-width Minimize
  at the bottom and a corner cross that hides the bubble completely;
  no Close button next to Minimize to tap by mistake. Panel is more
  compact (narrower, smaller type) while Minimize/cross tap targets
  stay large. Bubble badge and panel Rs/km carry a colour cue
  (green >= 35, yellow 25-35, red-ish < 25). Settings gains a
  "Panel auto-open" toggle, off by default. OCR now waits ~900ms
  for the map bubble to render and retries once ~1.2s later, which
  was the main cause of blank ride values on device.

### Fixed

- Detection accuracy from real-device screenshots: the fare-card
  pickup token ("~1,1 km") is now always the pickup, never the ride
  (courier offers showed it as Ride); the request-list screen no
  longer false-triggers the panel with mixed/stale data, and stale
  numbers clear when the offer screen goes away; OCR ride values are
  only trusted from the yellow-green map bubble (blue bubble =
  pickup), with an upscaled retry and proactive OCR model download,
  so a misread can no longer put a wrong ride distance on the panel;
  courier place names parse as addresses.

- Ride distance / total / Rs-per-km were blank on a real device: inDrive
  draws the ride distance only in the Google Maps bubble ("30 min /
  12,9 km") on the map canvas, so it never appears in the accessibility
  text tree (pickup and fare were correct). When the ride leg is missing
  from the text, auto-detect now takes one screenshot of the offer screen
  before the panel expands and OCRs the bubble on-device (ML Kit
  unbundled Latin model via Google Play, so the APK stays small; Android
  11+). The image is processed in memory and recycled, never stored or
  uploaded; any failure falls back to the previous partial panel.

### Removed

- Dead code from the pre-simplification app, now that auto-detect reads
  inDrive's own on-screen numbers: screen capture + ML Kit OCR, manual
  map/pin selection (osmdroid), Nominatim geocoding, OSRM routing, GPS
  location, demo mode and their screens, settings, permissions
  (location, media-projection/location foreground-service types) and
  dependencies (ML Kit, osmdroid, Play Services Location, Retrofit,
  Navigation Compose; material-icons-extended slimmed to core). The
  address text parser auto-detect relies on moved to
  `autodetect/RideTextParser.kt`. Home is now just overlay start/stop,
  auto-detect status, updates/announcements and branding; Settings
  keeps distance format, panel transparency and bubble size. No change
  to auto-detect, panel, update or remote-config behaviour.

### Changed

- Re-themed to the RankHive brand (black + honey yellow): app theme, overlay
  panel, launcher icon (yellow hexagon with lightning arrow) and map markers.
  Home screen and overlay now carry "free by RankHive" branding with a link to
  rankhive.website. RideDistance is a free project by RankHive; not affiliated
  with inDrive.

### Added

- In-app updates via GitHub Releases: the app checks on launch (throttled
  to once per 6 hours, plus a manual "Check for updates" button), shows an
  update card with release notes, downloads the arm64 APK and opens the
  installer — future features (ads, login) reach riders without sending
  files or reinstalling. Version bumped to 1.1.0 (versionCode 2).
- Remote config (`config/app-config.json` on main): announcement, banner
  and minimum-supported-version can be changed for all installed apps with
  no update; `adsEnabled` is parsed/stored for future ads. Last good config
  is cached for offline display.
- MIT license.
- Auto-detect rides: an optional accessibility service (inDrive window only, only
  while the overlay is running) reads the pickup distance, ride distance and fare
  inDrive already shows on a ride-offer screen and instantly pops the overlay open
  with Pickup / Ride / Total / Fare / Rs-per-km — no geocoding, routing, GPS or
  network in the auto path, and nothing read is logged, stored or sent anywhere.
  The overlay panel is now just those numbers plus Minimize/Close.

### Fixed

- Auto-detect address matching: real inDrive addresses often do not geocode
  as written, so resolution now tries cleaned query variants (parenthetical
  and house numbers removed, abbreviations expanded) and, when an address
  still cannot be matched, falls back to inDrive's own on-screen pickup/ride
  distances instead of showing nothing.
- Map taps now set the selected target: tapping the map with "Drop-off"
  selected no longer overwrites the pickup.
- A stale last-known GPS fix (older than 5 minutes) is no longer used for the
  pickup distance/total; the drop-off leg is still calculated and the rider is
  told to select pickup manually.
- Android 14 foreground-service types: the idle overlay runs as
  location/specialUse and the mediaProjection type is claimed only during a
  consented one-shot capture, then downgraded. Foreground-service type
  failures are caught instead of crashing, starting the overlay no longer
  demands screen-capture consent, and a failed overlay display stops the
  service instead of leaving a zombie notification with no bubble.
- The exported launcher activity no longer honours a capture intent extra
  (any app could pop the consent dialog) and route extras are whitelisted.
- `scripts/sign-release.sh` refuses to sign release APKs with the debug
  keystore when `signing/keystore.properties` is missing (explicit
  `--allow-debug-key` override) and passes passwords via the environment
  instead of the command line.
- Removed dead Urdu-script OCR labels: the bundled ML Kit model is
  Latin-script only, so Urdu-script screens fall back to manual selection.
- OSRM/Nominatim HTTP errors (NoRoute, NoSegment, rate limits, blocks) now
  show friendly messages instead of raw "HTTP 400" text.
- Nominatim policy compliance: search/reverse results are cached, requests
  are serialized at ~1 per second for their whole duration, and map search
  runs on explicit submit instead of autocomplete. A calculation now uses a
  single combined OSRM request (rider → pickup → drop-off) with throttling.
- Floating bubble crash on attach (`ViewTreeLifecycleOwner not found`):
  lifecycle/view-model/saved-state owners are now set on the overlay root
  view as well as the ComposeView, so the bubble actually appears.
- Start/Stop Overlay buttons are always tappable, stopping resets the
  status flags, and overlay-start failures show a message instead of
  crashing.
- Search/geocode races: stale results can no longer overwrite newer ones in
  map and capture-review search; confirm cannot double-fire.
- A calculation in flight can no longer land on a new/cleared ride
  (generation guard), calculations time out after 45 s instead of hanging,
  clearing a ride also clears pending OCR, demo mode no longer reuses the
  old real GPS rider, and errors clear stale distances.
- Approximate-only location permission is shown as such on Home instead of
  "GPS ready"; the notification-permission dialog no longer races overlay
  start; capture consent survives rotation and is not requested when OCR is
  disabled; the captured bitmap is recycled only after ML Kit finishes.
- OCR heuristics: lines are read top-to-bottom, same-area pickup/drop-off
  are kept, fare/ETA lines are not mistaken for addresses, labels must
  start a line or carry punctuation, and "A → B" lines split into
  pickup/drop-off.
- Overlay drag: smooth float movement with a touch-slop threshold, position
  saved once on drag end, no tap on cancelled gestures, and the ✕ no longer
  double-fires with the header.
- Settings survive a corrupted DataStore file (defaults instead of crash),
  zoom/opacity/bubble values are clamped, and custom service URLs must be
  valid https URLs or they are rejected with an on-screen error.

## [1.0.0] - 2026-12-15

First public release for inDrive bike riders in Pakistan.

### Added

- Dark Jetpack Compose dashboard with permission status, overlay controls, and demo mode.
- Draggable floating overlay that stays above inDrive while the rider uses the app.
- One-shot MediaProjection capture: consent is requested for every read, the overlay is
  hidden during capture, and the projection is released immediately afterwards.
- On-device Google ML Kit OCR for English/Latin ride-request text, with a review screen for
  confirming or correcting detected pickup and drop-off locations.
- Manual OpenStreetMap selection with Nominatim search, map taps, and draggable markers.
  Manual calculation works without GPS, OCR, or a detected ride screen.
- OSRM road-distance calculation for rider → pickup, pickup → drop-off, and the total.
- Route map with OpenStreetMap tiles, markers, polyline, attribution, and a disk tile cache.
- Settings for units, map zoom, overlay opacity and size, OCR/GPS toggles, service URLs,
  tile-cache clearing, and MIUI background tips.
- Clear error states for denied permissions, failed OCR, unavailable GPS, and network
  failures. Distances are never fabricated or reused from a stale request.

### Technical

- Kotlin, Jetpack Compose + Material 3, MVVM with lightweight repositories.
- `minSdk` 26, `targetSdk` 35, compiled and validated with Android SDK 35.
- Release build minified with R8; dex reduced from about 64 MB to 3.9 MB.
- Universal APK (45 MB) and arm64-v8a APK (15 MB), signed with a dedicated 4096-bit RSA
  release key. Future releases must use the same application ID and signing key.
- No login, Firebase, analytics, backend, or screenshot upload. OCR is local and ride
  details stay in memory.

### Notes

- Physical-device testing on the Redmi 10C was not available in the build environment.
  Compilation, R8 shrinking, APK signing, manifest inspection, and live OSRM/Nominatim
  responses were verified. On-device behaviour (MIUI restrictions, inDrive screen layout,
  MediaProjection timing, GPS accuracy) still needs a physical-device pass.
- OSRM's public `driving` profile is not motorcycle-specific; the routing layer is isolated
  so a motorcycle provider can be added later.
- Public OSRM and Nominatim services may be rate-limited or unavailable. The app reports an
  error instead of inventing a distance.

[1.0.0]: https://github.com/malikalibinhafeez/RideDistance/releases/tag/v1.0.0
