# Building Vdex

Vdex is a native Android app written in Jetpack Compose, Kotlin, and C++20. Flutter is no longer used.

## Toolchain

- JDK 17 (Temurin or OpenJDK 17)
- Android SDK Platform 36 (`platforms;android-36`)
- Android Build-Tools `36.0.0`
- Android NDK `28.2.13676358`
- CMake `3.22.1`

## Debug APK

```bash
cd android
./gradlew :app:assembleGithubDebug
```

Output: `build/app/outputs/apk/github/debug/app-github-debug.apk`

## Release APK

Copy `.env.example` to `.env` (or export the variables in your shell) and point `DEXTOP_KEYSTORE_FILE` at your release keystore relative to the repo root:

```bash
export DEXTOP_KEYSTORE_FILE=dextop-release.jks
export DEXTOP_KEY_ALIAS=your-alias
export DEXTOP_STORE_PASSWORD=your-store-password
export DEXTOP_KEY_PASSWORD=your-key-password

cd android
./gradlew :app:assembleGithubRelease
```

Output: `build/app/outputs/apk/github/release/app-github-release.apk`

## Unit tests

```bash
cd android
./gradlew :app:testGithubDebugUnitTest
```
