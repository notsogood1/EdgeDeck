**EdgeDeck v0.2.0** brings models from Hugging Face straight into the app, in-app updates from GitHub Releases, a quick model switcher in Chat, and the first release-signed build (`com.edgedeck.app`).

> [!IMPORTANT]
> Not yet tested on a physical Pixel 10: CPU, GPU and Tensor G5 TPU/NPU execution and in-app TPU telemetry are unverified on device. EdgeDeck ships no model.

## 🔥 What's New: v0.2.0
* **🤗 Hugging Face model browser**: Search LiteRT-LM models from the Library ("Hugging Face" tab), sorted by downloads, likes or recently updated; rows show name, author, downloads, likes, size and files.
    * Resumable `.litertlm` downloads, verified against the SHA-256 Hugging Face publishes, then imported through the existing pipeline.
* **⬆️ In-app updates**: Settings → Updates checks GitHub Releases when you ask (or on launch, if you opt in). The APK's SHA-256, package name and signing certificate are verified before Android's standard update prompt appears. Nothing installs silently.
* **🔀 Quick model switcher**: Switch models from the Chat top bar, with an explicit backend per model.
    * Backend, generation parameters and system prompt are remembered per model. A backend is remembered only after a successful load and is never swapped for another one automatically.
* **🧩 Target SoC from the bundle**: When LiteRT-LM's `ModelInfo` reports no SoC, EdgeDeck reads the bundle's LiteRT build stamp (TFLite metadata `LiteRtStamp`, e.g. `Google` / `Tensor_G5`); the file name is a clearly marked last resort. The source is shown in the UI.

## 🔧 Changes
* **Release-signed build (Breaking)**: Release builds are now `com.edgedeck.app`, signed with the EdgeDeck release key; in-place updates work from v0.2.0 onward. v0.1.0 (`com.edgedeck.app.debug`) cannot update in place — install v0.2.0 once; the apps coexist with separate data.
* **Backend ladder**: "Physically verified" removed. The ladder is Unavailable → Available → Supported → Initialized → Inference active → Telemetry confirmed, plus Error; TPU hook metrics appear as detail under Telemetry confirmed.
* **Permissions**: `INTERNET` (only for user-initiated Hugging Face and GitHub actions — no telemetry or analytics) and `REQUEST_INSTALL_PACKAGES` (updates).
* **Docs**: README and docs restyled; new [release notes](https://github.com/notsogood1/EdgeDeck/blob/main/docs/RELEASE_NOTES_v0.2.0.md) layout.

## 🐛 Fixes
* **Supported by model**: no longer *Unknown* for the official Tensor_G5 bundle when `ModelInfo` omits the SoC — the build stamp supplies it.
* **Startup recovery**: partial files of tracked Hugging Face downloads are kept for resume instead of being deleted.
* **About screen**: privacy text updated for the new network use.

## ⚠️ Known issues
* No on-device testing yet; TPU execution and in-app TPU hook telemetry are unverified. See [Pixel 10 install](https://github.com/notsogood1/EdgeDeck/blob/main/docs/PIXEL10_INSTALL.md) and [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.2.0.apk` — release build, `com.edgedeck.app` 0.2.0 (2), arm64-v8a, minSdk 31 | 69,233,835 bytes | `97f8ac34ea0afc42e0e8c6cd2037bb0167efd1ab7b190c73b02b9dc43be3ba52` |

SHA-256: `97f8ac34ea0afc42e0e8c6cd2037bb0167efd1ab7b190c73b02b9dc43be3ba52`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` · 278 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.0, Tensor dispatch 2.4.0 (Tensor SDK v2.2).
Model (not included): [`gemma-4-E2B-it_Google_Tensor_G5.litertlm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) — SHA-256 `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191`.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.1.0...v0.2.0
