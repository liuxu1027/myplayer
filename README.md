# MyPlayer

A clean Android player application shell using Kotlin + Jetpack Compose, targeting **minSdk 23** and **arm64-v8a** as the intended native ABI.

## Current state: Stage 0 scaffold

The repository now contains an initial arm64-v8a libmpv/JNI integration. The Android workflow downloads the native artifact, builds the JNI bridge with CMake, and packages a debug APK. Playback still requires device testing; a successful APK build alone does not prove runtime video output works.

## Upstream findings

The upstream `mpv-android` project states that it is not an importable AAR/library. Its README identifies `MPVLib`, `BaseMPVView`, and native code as the pieces an independent app must adapt. Its native dependencies must be built separately from Gradle using `buildscripts/download.sh` and `buildscripts/buildall.sh`. The upstream build documentation supports Linux/macOS and documents AArch64 with:

```bash
cd buildscripts
./download.sh
./buildall.sh --arch arm64 mpv
```

Sources:
- https://github.com/mpv-android/mpv-android
- https://github.com/mpv-android/mpv-android/blob/master/buildscripts/README.md

## Build this scaffold

```bash
gradle :app:assembleDebug
```

The GitHub Actions workflow builds and uploads a debug APK artifact.

## Project decisions

- App label: MyPlayer
- Application ID placeholder: `com.example.myplayer` (change before publishing)
- minSdk: 23 (Android 6.0)
- ABI target: arm64-v8a only when native libraries are added
- UI: Kotlin + Jetpack Compose
- Home: media-library-first layout with professional playback/settings entry points

## Network protocol plan

- HTTP / HTTPS / FTP: expected to be handled by libavformat/libmpv when built with the relevant protocols enabled; verify protocol configuration in the native build.
- SMB: implement a browser/provider layer (for example, an SMB client) and pass an opened stream/file descriptor or supported URL to the player. Do not assume libmpv has SMB enabled by default.
- WebDAV: implement a WebDAV browser/provider or use a compatible HTTP URL with authentication handling. Directory listing/authentication are app responsibilities.
- Android document picker (SAF) should be used for local files; broad storage permissions are intentionally not requested.

## Stage 1: native libmpv integration

1. Pin an upstream `mpv-android` commit and its dependency revisions rather than tracking a moving `master` in release builds.
2. Port/adapt upstream `MPVLib`, `BaseMPVView`, and the required JNI/native bridge under their applicable licenses.
3. Build/copy `libmpv.so` and all required shared libraries for `arm64-v8a` into `app/src/main/jniLibs/arm64-v8a/`.
4. Add the JNI wrapper and Surface/ANativeWindow lifecycle integration.
5. Replace `PlayerPlaceholder` with a real MPV-backed Android view.
6. Test on physical Android 6+ devices, especially seek, audio focus, rotation, subtitle rendering, and hardware decoding.

The upstream README explicitly warns that merely importing Gradle code is insufficient: native components must be built separately.

## Licensing

mpv-android is MIT-licensed, while mpv and its dependencies have their own licenses and build options. Preserve upstream notices and publish the exact dependency/license inventory with releases. FFmpeg configuration can affect licensing obligations.


## Stage 1: native core build workflow

A separate GitHub Actions workflow now builds the pinned upstream native dependency stack and mpv target for **arm64-v8a**:

- Upstream source: `mpv-android/mpv-android`
- Pinned upstream commit: `fdf74f6830c47dbaa8a22ac79726e8303f1db5af` (2026-09-17 build)
- Android NDK and dependency revisions are taken from that pinned upstream commit.
- Build command: `./buildall.sh --arch arm64 mpv`
- Output artifact: `libmpv-arm64-v8a` containing the native library and header archive.

Run it from **Actions → Build libmpv native libraries → Run workflow**. This workflow is intentionally separate from the MyPlayer APK workflow. The first successful run must be inspected to confirm the upstream build produces `prefix/arm64/lib/libmpv.so` and all required shared libraries before wiring them into `app/src/main/jniLibs/arm64-v8a/`.

The native artifact is a build output only; the current MyPlayer APK still does not load or play through libmpv. JNI/MPVLib adaptation and runtime integration are the next steps after the native build is verified.
