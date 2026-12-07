# Pocket Office — System

System feature module for Pocket Office on the Gemini PDA.

Part of [Pocket Office](https://github.com/tader/pocket-office-launcher), an experimental Psion/EPOC-inspired office environment for Android 8.1 and later.

## Checkout and build

Clone the required repositories beside this one, keeping their names:

```sh
git clone https://github.com/tader/pocket-office-system.git
git clone https://github.com/tader/pocket-office-core.git
git clone https://github.com/tader/pocket-office-toolkit.git
cd pocket-office-system/android
./gradlew :system:assembleDebug
```

Requires JDK 17, Android SDK 36 and the checked-in Gradle wrapper. Set `ANDROID_HOME` or an untracked `android/local.properties`. Native builds also require Rust with `aarch64-linux-android` and `x86_64-linux-android` targets, NDK 28.2.13676358 and CMake 3.22.1.

This repository contains an Android library module hosted by the launcher; it does not produce a standalone app APK. Its module boundary and package names are preserved.

Run module tests with `cd android && ./gradlew :system:testDebugUnitTest`.


Local configuration, credentials, device data, screenshots and build outputs are excluded. This is a source snapshot of work in progress.

## CI and release delivery

GitHub Actions checks every branch and pull request. Release Please manages versioned releases and artifact delivery. See [CI/CD, dependency pins, signing, and server images](https://github.com/tader/pocket-office-launcher/blob/main/docs/ci-cd.md).

## App store

Open **App store** from System's right rail or the Extra menu. It checks stable GitHub Releases from the curated `tader/pocket-office-*` repositories. Pocket Office updates and standalone FreeCell and Chat APKs can be installed when a compatible stable release is available. Other feature modules are included in Pocket Office and open directly. Standalone Chat uses `nl.tader.pocketoffice.chat` and the Pocket Office publisher certificate. A bound server needs a catalog that includes Chat to show its release status.

Downloads require GitHub's SHA-256 asset digest. Before asking Android to install, the store checks the package, version, Android/CPU compatibility and signing-certificate continuity for updates. Android always confirms installation. Grant Pocket Office permission to install apps when prompted, return to the store and tap Install. A verified download survives reopening the store. No Pocket Office account credentials are sent to GitHub.

The current experimental publisher certificate is pinned per package for first installs and updates. Only APKs using that certificate are offered to Android. Automatic signing-key rotation is not supported; adopting a production identity requires an explicit migration. The certificate fixture in tests is public certificate data only, matching the published APK; no signing key is stored here.
