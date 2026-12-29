# Building from Source

Vdex is a pure native Android project built with Gradle, Jetpack Compose, Kotlin, and C++20. Flutter is no longer used.

## Toolchain requirements

- **JDK:** 17 (Temurin or OpenJDK 17)
- **Android SDK Platform:** 36 (`platforms;android-36`)
- **Android Build-Tools:** `36.0.0`
- **Android NDK:** `28.2.13676358`
- **CMake:** `3.22.1`

## Project layout

| Path | Role |
| --- | --- |
| `android/app/` | Main Vdex application (`com.varifocal.vdex`), Compose UI, Vbook shell, AOSP panels |
| `android/app/src/main/cpp/` | Native C++20 `evdev`/`uinput` input engine and `EVIOCGRAB` mouse grabber |
| `android/cardex/` | CarDex Android Auto companion module |
| `android/cardexdriving/` | CarDex driving companion module |
| `android/hidden-stubs/` | Hidden Android framework API stubs |

## Debug APK

```bash
cd android
./gradlew :app:assembleGithubDebug
```

Output: `android/app/build/outputs/apk/github/debug/app-github-debug.apk` (or `build/app/outputs/apk/github/debug/` depending on root build dir).

## Release APK

Copy `.env.example` to `.env` or export the signing variables in your shell (`DEXTOP_KEYSTORE_FILE` is resolved relative to the repo root):

```bash
export DEXTOP_KEYSTORE_FILE=dextop-release.jks
export DEXTOP_KEY_ALIAS=your-alias
export DEXTOP_STORE_PASSWORD=your-store-password
export DEXTOP_KEY_PASSWORD=your-key-password

cd android
./gradlew :app:assembleGithubRelease
```

Optional build variable:
- `DEXTOP_CAST_RECEIVER_APP_ID`: Custom Google Cast Web Receiver App ID (defaults to `BABD4047`).

## Unit tests

```bash
cd android
./gradlew :app:testGithubDebugUnitTest
```
