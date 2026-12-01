<p align="center">
  <img src="docs/store/icon-512.png" width="128" alt="Recorder icon">
</p>

<h1 align="center">مسجل (Recorder)</h1>

<p align="center">Offline voice recorder for Android. No internet permission: everything stays on the device.</p>

<table align="center">
  <tr>
    <td align="center"><img src="docs/store/screenshots/01-recording.jpg" width="220" alt="Recording in progress"></td>
    <td align="center"><img src="docs/store/screenshots/02-playback.jpg" width="220" alt="Playback and edit view"></td>
    <td align="center"><img src="docs/store/screenshots/03-idle.jpg" width="220" alt="Idle record screen"></td>
  </tr>
</table>

- Kotlin + Jetpack Compose (Material 3 Expressive), Hilt, Room, DataStore, Media3
- Arabic (RTL) and English (LTR) UI, per-app language picker
- Phone: portrait only. Tablet (sw600dp+): adaptive portrait + landscape
- Record in the background (foreground service), pause/resume, bookmarks, trim/split editor, trash with 30-day restore, WAV/M4A/Opus output

## Build

`./gradlew :app:assembleRelease` - signing needs `REC_KEYSTORE` (path to the keystore) and `REC_STORE_PASS` env vars; the release APK lands in `app/build/outputs/apk/release/`.

Releases are built by GitHub Actions (`.github/workflows/release.yml`) and UI screenshots across phone/tablet x ar/en by `.github/workflows/screenshots.yml`.
