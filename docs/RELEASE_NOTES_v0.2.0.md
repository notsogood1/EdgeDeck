## EdgeDeck Release Notes: Version 0.2.0

[← Back to README](../README.md)

EdgeDeck 0.2.0 adds an in-app Hugging Face model browser, in-app updates from GitHub Releases, a Chat quick model
switcher with per-model settings, and the first release-signed build (`com.edgedeck.app`).

> [!IMPORTANT]
> **Not yet tested on a physical Pixel 10.** CPU, GPU and Tensor G5 TPU/NPU execution are unverified on a
> device, and so is the in-app TPU hook telemetry. EdgeDeck ships no model.

**Stack:** LiteRT-LM 0.20.0 · LiteRT 2.4.0 · Google Tensor dispatch 2.4.0 (Tensor SDK v2.2) · AGP 9.5.3 ·
Kotlin 2.4.21 · Gradle 9.9.3 · minSdk 31 / targetSdk 37 / compileSdk 37.2 · arm64-v8a

---

## Major features and improvements

### Models
* **Hugging Face model browser**: Search the Hugging Face Hub for LiteRT-LM models from the Library screen. Results
  are listed and sortable like Hugging Face's own model list, showing name, author, downloads, likes, size and
  files.
* **Resumable, verified downloads**: `.litertlm` downloads resume after an interruption, and the finished file's
  SHA-256 is checked against the value Hugging Face publishes before anything is imported. Verified files go through
  the existing import pipeline (verification, duplicate check, `ModelInfo` inspection).
* **Target SoC from the LiteRT build stamp**: When LiteRT-LM's `ModelInfo` reports no SoC, EdgeDeck reads the
  bundle's LiteRT build stamp (TFLite metadata entry `LiteRtStamp`: SoC manufacturer and model, e.g.
  `Google` / `Tensor_G5`). The filename (`_Google_Tensor_G5`) is used only as a last resort and is clearly marked as
  a fallback.

### Chat
* **Quick model switcher**: Switch models directly from Chat.
* **Per-model settings**: Backend, generation parameters and system prompt are remembered per model and applied when
  that model is loaded. The remembered backend is an explicit choice: there is still no automatic fallback.

### Updates
* **In-app updates from GitHub Releases**: EdgeDeck checks for a new release only when you ask, or on start if you
  opt in. Before installing, it verifies the APK's SHA-256, package name (`com.edgedeck.app`) and signing
  certificate against the installed app, then hands it to Android's standard update prompt. Nothing installs
  silently.
* **Release-signed build**: v0.2.0 is the first release build, `com.edgedeck.app`, signed with the EdgeDeck release
  key. In-place updates work from v0.2.0 onward.

### Backends
* **Simpler backend ladder**: Unavailable → Available → Supported → Initialized → Inference active → Telemetry
  confirmed, plus Error. When Tensor TPU hook metrics are observed, they are quoted in the NPU telemetry evidence as
  supporting detail.

---

## Breaking changes

* **New package for release builds**: v0.1.0 was a debug build (`com.edgedeck.app.debug`, debug key). It cannot be
  updated in place to `com.edgedeck.app`. Install the v0.2.0 release APK once; the two apps can coexist. Their data
  is separate, so models and chats from v0.1.0 do not carry over.
* **"Physically verified" removed**: The backend ladder no longer has a *Physically verified* level. *Telemetry
  confirmed* is now the highest level.
* **New permissions**: `INTERNET` and `REQUEST_INSTALL_PACKAGES` are now declared. `INTERNET` is used only for
  user-initiated Hugging Face and GitHub actions; there is no telemetry or analytics.

---

## Bug fixes and other changes

* Documentation restyled; all docs now share one layout and link back to the README.
* Model import docs now describe startup recovery (partial imports removed, orphaned model files re-adopted as
  "Recovered model").

---

## Known issues

* **No on-device testing.** Nothing in this release has run on a Pixel 10. See
  [Pixel 10 install](PIXEL10_INSTALL.md) for the verification steps.
* **TPU execution unverified.** Whether the Tensor G5 NPU initializes with the official bundle is unknown.
* **In-app TPU hook telemetry unverified.** The Google Tensor dispatch hooks (`LITERT_VENDOR_HOOK_ARGS`) are
  documented for CLI tools; whether they work inside an app is untested.
* **Signing key continuity.** Future in-place updates require the same release key.
* Full list: [Known limitations](KNOWN_LIMITATIONS.md).

---

## Getting a model

EdgeDeck ships no model. Download `gemma-4-E2B-it_Google_Tensor_G5.litertlm` (3,206,299,658 bytes, SHA-256
`72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191`) from
[`litert-community/gemma-4-E2B-it-litert-lm`](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm),
either with the in-app Hugging Face browser or manually. See [Model import](MODEL_IMPORT.md).

---

## Assets

| Property | Value |
| :--- | :--- |
| Asset | `EdgeDeck-v0.2.0.apk` (release build, `com.edgedeck.app`, arm64-v8a) |
| Size | 69,233,835 bytes |
| SHA-256 | `97f8ac34ea0afc42e0e8c6cd2037bb0167efd1ab7b190c73b02b9dc43be3ba52` |
| Signing certificate SHA-256 | `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` |
| Unit tests | 278 passing (JVM; no device tests) |


Verify with `sha256sum <APK file>`. Install with `adb install -r <APK file>`; full steps in
[Pixel 10 install](PIXEL10_INSTALL.md).
