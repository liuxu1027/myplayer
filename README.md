# MyPlayer

[简体中文](README.zh-CN.md)

MyPlayer is an Android audio/video player built with Kotlin, Jetpack Compose and libmpv (via mpv-android / FFmpeg). It is made for local media first: a media library with categories, resume playback, subtitles, gestures, picture-in-picture and background playback — with a Chinese/English interface.

## Download

Get the APK from [GitHub Releases](https://github.com/liuxu1027/myplayer/releases/latest).

- Android 6.0+ (minSdk 23), **arm64-v8a only**
- Video thumbnails need Android 10+ (system `ContentResolver.loadThumbnail`); on Android 6–9 a play-icon placeholder is shown instead. Playback is unaffected.

## Features

- Local media library, file browsing and categories (movies / TV shows / audio / other)
- Playback history with resume position, including when opening from the library list
- Subtitle tracks, external subtitles (same-name files auto-load) and subtitle styling
- Playback speed, long-press temporary speed boost, video/audio adjustments
- Swipe gestures: horizontal seek with preview, vertical volume/brightness
- Playback lock to prevent accidental touches when changing hands
- Picture-in-picture, background playback and notification controls
- Chinese / English UI (follow system, or pick in Settings)
- Private space: files are hidden by renaming and gated by an in-app PIN (6–8 digits, PBKDF2 with random salt, escalating wait after failed attempts)

### Private space — security boundary

The private space is **not an encrypted vault**: files are hidden by renaming, their contents are not encrypted. Anyone with storage access, root, or another file manager may still reach them. The PIN hashing and lockout only raise the cost of guessing the PIN locally; they do not replace file encryption or device security. App backup is disabled, so private-space records and settings do not migrate with Android backup — settings will not auto-restore either.

### Network playback

Direct HTTP/HTTPS playback has been verified on a real device, but compatibility depends on the protocols compiled into libmpv/FFmpeg, TLS, redirects, authentication and site restrictions. Not every network address or streaming site is guaranteed to work.

## Building

- JDK 17, compileSdk / targetSdk 35, minSdk 23
- NDK `30.0.16248370`, CMake `3.22.1`, ABI `arm64-v8a`
- Native libmpv comes from a pinned [mpv-android](https://github.com/mpv-android/mpv-android) build; prepare the native dependencies first, then:

```bash
gradle :app:assembleDebug
gradle :app:assembleRelease
```

Release builds require a dedicated signing key (`RELEASE_KEYSTORE_FILE`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) and fail without one — they never fall back to a debug signature. GitHub Actions builds libmpv and the APK in two workflows; without the signing secrets CI still runs lint and unit tests and builds a debug APK, but publishes no release APK.

Forks can build the same player with GitHub Actions; note your build will be signed with your own key, so it cannot install over the official APK — uninstall first, or configure your own signing secrets for releases.

## License

MyPlayer is licensed under the [GNU General Public License v3.0](LICENSE). It uses libmpv/FFmpeg via mpv-android; mpv, FFmpeg and their dependencies keep their own licenses and copyright notices.

- Upstream: https://github.com/mpv-android/mpv-android
- Upstream build notes: https://github.com/mpv-android/mpv-android/blob/master/buildscripts/README.md
