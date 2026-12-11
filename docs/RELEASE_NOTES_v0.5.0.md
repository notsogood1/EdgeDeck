**EdgeDeck v0.5.0** keeps working when you leave the app. Model downloads, imports and a reply in progress carry on in the background and finish, and the model stays loaded so you can come back and continue. It also adds a crash log that shows what went wrong the next time the app opens. Installs over v0.4.4 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> Not yet tested on a phone. The NPU dispatch fix from v0.4.4 ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)) is still waiting for on-device confirmation. EdgeDeck ships no model.

## 🔥 What's New: v0.5.0
* **📥 Downloads and imports keep going when you leave** ([#11](https://github.com/notsogood1/EdgeDeck/issues/11)):
    * A Hugging Face download or a file import continues in the background, with the screen off too. A foreground service shows a progress notification with **Cancel**; cancelling a download keeps the partial file.
    * The service holds a partial wake lock, plus a Wi-Fi lock while downloading, and stops as soon as nothing is running.
    * Imports now run app-wide instead of on the Library screen, so closing the screen doesn't stop them.
* **🔁 Automatic resume**: a dropped connection resumes the download from where it stopped (HTTP Range, partial file re-checked) after 5, 15, 30, 60 and 120 s, then reports the failure. After the app is closed completely, the partial file can still be resumed from the Library.
* **💬 Replies keep going too**: generation runs app-wide, so a reply finishes and is saved even if you leave the chat or the app. The notification has **Stop**.
* **🧠 The model stays loaded** ([#4](https://github.com/notsogood1/EdgeDeck/issues/4)): leaving the app never unloads it. An optional **Unload model in the background** setting (default **Never**) frees memory after a time you choose, counted only once nothing is running.
* **🧾 Crash log** ([#12](https://github.com/notsogood1/EdgeDeck/issues/12)): after a crash, the next start shows **"EdgeDeck closed unexpectedly"** with a **Copy** button (also in Settings → About → Crash log). It covers:
    * uncaught Java/Kotlin exceptions, with the stack trace;
    * native crashes, with readable strings from the tombstone (signal, abort message, symbols);
    * ANRs, with the ANR trace;
    * kills for low memory or a signal while EdgeDeck was in use, with memory at exit.

  Reports stay on the phone.

## 🔧 Changes
* New permissions for the background service: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_SPECIAL_USE` (on-device inference), `WAKE_LOCK` and `POST_NOTIFICATIONS` (asked once, when background work first starts). Still no `REQUEST_INSTALL_PACKAGES`.
* The download list shows "Connection lost · resuming in N s (retry x of 5)" while it waits.

## 🐛 Fixes
* Imports and replies stopped when their screen was closed. They now keep running.

## ⚠️ Known issues
* Android 15+ limits download/import services to about 6 hours a day. EdgeDeck then pauses the download (partial kept).
* If Android kills the app anyway, an interrupted import or reply has to be restarted. A download can be resumed.
* Once nothing is running, EdgeDeck is an ordinary background app, and Android may close it under memory pressure.
* See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.5.0.apk` — release build, `com.edgedeck.app` 0.5.0 (11), arm64-v8a, minSdk 31 | 136,076,397 bytes | `c177b1b1e45440fab67950266c37cffd2fe9aebfa8edd7a30378347b509e3a24` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `c177b1b1e45440fab67950266c37cffd2fe9aebfa8edd7a30378347b509e3a24`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 438 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.4.4...v0.5.0
