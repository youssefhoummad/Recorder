# مسجل (Recorder)

Offline voice recorder for Android. No internet permission: everything stays on the device.

- Kotlin + Jetpack Compose (Material 3 Expressive), Hilt, Room, DataStore, Media3
- Arabic (RTL) and English (LTR) UI, per-app language picker
- Phone: portrait only. Tablet (sw600dp+): adaptive portrait + landscape
- Record in the background (foreground service), pause/resume, bookmarks, trim/split editor, trash with 30-day restore, WAV/M4A/Opus output

## Build

`./gradlew :app:assembleRelease` - signing needs `REC_KEYSTORE` (path to the keystore) and `REC_STORE_PASS` env vars; the release APK lands in `app/build/outputs/apk/release/`.

Releases are built by GitHub Actions (`.github/workflows/release.yml`) and UI screenshots across phone/tablet x ar/en by `.github/workflows/screenshots.yml`.
