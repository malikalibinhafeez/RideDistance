# Changelog

All notable changes to RideDistance are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- MIT license.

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
