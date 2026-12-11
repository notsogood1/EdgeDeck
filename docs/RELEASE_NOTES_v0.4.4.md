**EdgeDeck v0.4.4** fixes the cause of the Pixel 10 NPU load failure ([#1](https://github.com/notsogood1/EdgeDeck/issues/1)). LiteRT was loading the Qualcomm dispatch library on the Tensor G5. Now each phone only ever sees its own. This release also makes the NPU encoder fallback impossible to miss, and licenses EdgeDeck under the Mozilla Public License 2.0. Installs over v0.4.3 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> The cause comes from v0.4.3's on-device diagnostics; the fix itself hasn't been retested on a phone yet. EdgeDeck ships no model.

## 🔥 What's New: v0.4.4
* **🎯 One dispatch library per SoC**:
    * v0.4.3's diagnostics showed `Multiple dispatch libraries found, loading the first one: …/libLiteRtDispatch_Qualcomm.so` on the Pixel 10. Since v0.3.0 the single APK carries both dispatch libraries, and LiteRT loads the first `libLiteRtDispatch*.so` in the directory passed to `Backend.NPU`.
    * EdgeDeck now passes a per-SoC directory (`filesDir/litert_dispatch/<google_tensor|qualcomm>/`). It holds symlinks to only the matching dispatch library and that vendor's compiler plugin (plus the QNN libraries on Snapdragon). A Tensor phone never sees the Qualcomm dispatch, and a Snapdragon phone never sees the Google Tensor one.
    * Home shows **NPU dispatch library**. The NPU diagnostics show the directory passed to LiteRT, its contents, and the library LiteRT actually loaded.
* **👀 Visible encoder fallback**: if the first NPU attempt fails and EdgeDeck changes the encoders (the text decoder always stays on the NPU), it's never silent:
    * A dialog right after the load names the change ("Vision moved to GPU", "Audio moved to CPU" or "Images and audio off, text only") and the original error.
    * The same change and error also appear on Home, in the Backend status card and on the chat screen.
    * After a text-only fallback, the image, camera and mic buttons are disabled with a reason, and Live mode drops the camera and voice input.
* **📜 Mozilla Public License 2.0**: EdgeDeck's source is now under MPL-2.0 ([LICENSE](https://github.com/notsogood1/EdgeDeck/blob/main/LICENSE)). Bundled libraries keep their own licenses, listed in [THIRD_PARTY_NOTICES.md](https://github.com/notsogood1/EdgeDeck/blob/main/THIRD_PARTY_NOTICES.md):
    * LiteRT, LiteRT-LM, the Tensor and Qualcomm dispatch runtimes, and the Jetpack/Kotlin libraries are Apache-2.0.
    * The QNN runtime is under the Qualcomm AI Hub Model License.
    * Play Core and Play services components are under Google's SDK terms.

## 🔧 Changes
* The wording on Home, the Library and Settings now matches the behaviour: the main backend is never switched, and on the NPU only the encoders can change, always shown.

## 🐛 Fixes
* [#1](https://github.com/notsogood1/EdgeDeck/issues/1): NPU engine creation failed on the Pixel 10 (`litert_compiled_model.cc:578`) because the Qualcomm dispatch was loaded on the Tensor G5.
* After an NPU text-only fallback (v0.4.3), the image and mic buttons stayed enabled. They're now disabled for that load.

## ⚠️ Known issues
* LiteRT keeps the first dispatch library it loads for the life of the process. This matters only for a phone that already ran an NPU load with an older version in the same process; restarting the app clears it. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.4.4.apk` — release build, `com.edgedeck.app` 0.4.4 (10), arm64-v8a, minSdk 31 | 135,980,761 bytes | `8f97f5c322b704a279ca809ad36ffabe9783bba1ba87b22a33e843b41b0e1d9b` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `8f97f5c322b704a279ca809ad36ffabe9783bba1ba87b22a33e843b41b0e1d9b`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 433 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.4.3...v0.4.4
