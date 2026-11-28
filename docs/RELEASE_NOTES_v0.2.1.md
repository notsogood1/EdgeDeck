**EdgeDeck v0.2.1** removes in-app installation and strips unused components from the manifest, after Google Play Protect blocked v0.2.0 as "Harmful app" on a Pixel. Same release key and package (`com.edgedeck.app`) — installs over v0.2.0 in place.

> [!IMPORTANT]
> Not yet tested on a physical Pixel 10, and not yet re-checked by Play Protect. CPU, GPU and Tensor G5 TPU/NPU execution are unverified on device. EdgeDeck ships no model.

## 🔥 What's New: v0.2.1
* **🔎 Check-only updates**: Settings → Updates still checks GitHub Releases (when you ask, or on launch if you opt in). For a newer release it shows the version, notes, APK file name and the full published SHA-256, with an **Open release page** button. EdgeDeck no longer downloads or installs APKs itself.

## 🔧 Changes
* **Permissions (Breaking for the updater)**: `REQUEST_INSTALL_PACKAGES` removed; `INTERNET` remains, used only for user-initiated Hugging Face and GitHub actions.
* **Manifest surface**: the update `FileProvider` is gone, and components merged from LiteRT's transitive dependencies that EdgeDeck never uses are stripped with `tools:node="remove"`: Google Play Core asset delivery (2 services, the install-session receiver, the dialog activity), WorkManager (services, receivers, startup initializer) and Room's invalidation service. The app now declares one activity, the androidx-startup provider and the profile-installer receiver.
* **Docs**: README, architecture, limitations and Pixel 10 install updated for manual updates.

## 🐛 Fixes
* **Play Protect "Harmful app blocked" (v0.2.0)**: removes the most likely trigger — a sideloaded, newly signed app that downloads APKs and asks to install packages. Whether Play Protect accepts v0.2.1 is untested.

## ⚠️ Known issues
* No on-device testing yet; TPU execution and in-app TPU hook telemetry are unverified. See [Pixel 10 install](https://github.com/notsogood1/EdgeDeck/blob/main/docs/PIXEL10_INSTALL.md) and [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).
* v0.1.0 (`com.edgedeck.app.debug`) still needs a one-time install of the release build.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.2.1.apk` — release build, `com.edgedeck.app` 0.2.1 (3), arm64-v8a, minSdk 31 | 69,158,515 bytes | `00a6764995947df05a5156dac24ed39dbfb5f00ac8ff19df2c3cc99704be70c2` |

SHA-256: `00a6764995947df05a5156dac24ed39dbfb5f00ac8ff19df2c3cc99704be70c2`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as v0.2.0) · 265 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.0, Tensor dispatch 2.4.0 (Tensor SDK v2.2).

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.2.0...v0.2.1
