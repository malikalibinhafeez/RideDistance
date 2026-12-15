# Changelog

All notable changes to RideDistance are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.1.0] - 2026-12-15

### Added

- Optional **Auto-show over inDrive** using Usage access (`PACKAGE_USAGE_STATS`) so the
  floating bubble appears automatically when inDrive is in the foreground and hides in
  other apps.
- One-tap bubble capture and **Auto-calculate after reading** setting: tapping the bubble
  reads the ride immediately (long-press opens the panel), and confident single matches
  calculate road distance directly without opening the review screen.
- Combined `RoutingManager.routeThrough` request (`rider → pickup → drop-off`) with
  simplified geometry and short-lived in-memory caches for routes and geocoding to reduce
  mobile data usage.
- Unit tests for package matching, OCR query matching, and multi-leg route short-circuiting.

### Changed

- Lowered `minSdk` from 26 (Android 8.0) to 21 (Android 5.0) and narrowed native ABIs to
  `arm64-v8a` and `armeabi-v7a` with compressed native libraries for smaller rider downloads.
- Updated `CaptureReviewViewModel` to expand the active overlay panel on confirmation, and
  switched About/User-Agent version strings to `BuildConfig.VERSION_NAME`.
- Added MIT license.

### Fixed

- Matched both legacy `inDriver` and `inDrive` Android package names.
- Ignored `com.android.systemui` during foreground detection and refreshed overlay visibility
  after capture consent so auto-calculated results appear immediately over inDrive.
- Tightened auto-calculate address verification to reject city-only false positives.
- Scoped route and geocoding caches by configured base URL and short-circuited identical
  coordinates to zero distance.

### Technical

- `versionCode` 2, `versionName` 1.1.0, `minSdk` 21, `targetSdk` 35, Android SDK 35.
- Same `applicationId` (`com.ridedistance.app`) and 4096-bit RSA release key as 1.0.0, so
  1.1.0 installs in place over 1.0.0.
- Release assets:
  - `RideDistance-arm64.apk` — 8,355,389 bytes (~8.0 MB), SHA-256
    `932f211bae2d5c324b2685b7a12a3cd4b7ce5eeddfaddcecbba33d087d426c4f`
  - `RideDistance-universal.apk` — 11,879,743 bytes (~11.3 MB), SHA-256
    `ae56deb886b173252942884917f99d30711ac14b95c4931c95d7ef61d235a741`
- Both APKs are ARM-only (universal = `arm64-v8a` + `armeabi-v7a`) with compressed native
  libraries. x86/x86_64 and Android 4.x are not supported.

### Notes

- Physical-device testing was still not available in the build environment. Compilation,
  unit tests (21 passing), R8 shrinking, APK signing, manifest inspection, and live
  OSRM/Nominatim responses were verified. On-device behaviour (MIUI restrictions, the actual
  inDrive screen layout, MediaProjection timing, usage-access events, GPS accuracy) still
  needs a physical-device pass.
- Zero-tap reading when a ride appears is intentionally not implemented. Android 14+
  requires fresh screen-capture consent per capture; doing it silently would need an
  AccessibilityService or continuous screen capture, with privacy and inDrive-account risk.
  The bubble appears automatically over inDrive, and reading a ride takes one tap.
- Public OSRM and Nominatim services may be rate-limited or unavailable. The app reports an
  error instead of inventing a distance.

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

[1.1.0]: https://github.com/malikalibinhafeez/RideDistance/releases/tag/v1.1.0
[1.0.0]: https://github.com/malikalibinhafeez/RideDistance/releases/tag/v1.0.0
