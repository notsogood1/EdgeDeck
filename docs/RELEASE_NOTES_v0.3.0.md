**EdgeDeck v0.3.0** adds Qualcomm Snapdragon support: one APK now runs on both the Pixel 10 (Tensor G5) and the US Galaxy S26 (Snapdragon 8 Elite Gen 5, SM8850), choosing the NPU path at runtime from the device's SoC. Same release key and package (`com.edgedeck.app`) — installs over v0.2.x in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> Not yet tested on a Galaxy S26, and NPU execution is still unverified on both phones. EdgeDeck ships no model.

## 🔥 What's New: v0.3.0
* **🐉 Snapdragon / Hexagon NPU**: LiteRT's Qualcomm dispatch (2.4.0) plus Qualcomm's QNN runtime 2.52.0 (= QAIRT 2.52.0.261104, the version LiteRT 2.4.0 pins) are bundled, with Hexagon V73/V75/V79/V81 libraries for SM8550 → SM8850. The NPU row reads **NPU (Hexagon)** on Snapdragon and **TPU / NPU (Tensor)** on Pixel.
* **🎮 Adreno GPU and CPU** on Snapdragon through the existing GPU (OpenCL) and CPU paths.
* **🧭 SoC-aware compatibility**: Snapdragon detection (`QTI`/`Qualcomm`, `SM8850`, incl. "for Galaxy" `-Ax` variants), Hexagon generation, vendor checks (a Tensor model on Snapdragon — or an `sm8750` model on SM8850 — is NPU-incompatible, with both names shown), and each missing Qualcomm runtime file named.
* **🤗 Snapdragon models in the Hugging Face browser**: filename hints such as `sm8850` / `QCS8275`, with "matches this device" when the SoC equals yours. Test model for the S26 NPU: `litert-community/Gemma3-1B-IT` → `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm`.

## 🔧 Changes
* **APK size**: ~124 MiB (Qualcomm QNN runtime bundled; Qualcomm AI Hub Model License, redistributed as part of the app).
* **Engine**: before an NPU load on Snapdragon, `ADSP_LIBRARY_PATH` is set to the app's native library dir plus the vendor DSP paths (logged); Tensor telemetry hooks only on Tensor.
* **Build host**: Gradle capped (one worker, 1.28 GB heap) for the Raspberry Pi build host.

## 🐛 Fixes
* None reported against v0.2.1.

## ⚠️ Known issues
* Galaxy S26: SoC strings, DSP-library access, QNN loading from the app and NPU execution were unverified at the time. See the [historical Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md). The current install guide covers Pixel 10 only.
* Qwen3.5 has no NPU path (hybrid Gated DeltaNet layers); it runs on the GPU only.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.3.0.apk` — release build, `com.edgedeck.app` 0.3.0 (4), arm64-v8a, minSdk 31 | 130,456,001 bytes | `67888942db72ead45b61572df0dcc3bf26379e3d10d6b41a2693bb7847c31d7c` |

SHA-256: `67888942db72ead45b61572df0dcc3bf26379e3d10d6b41a2693bb7847c31d7c`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as v0.2.x) · 304 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.0, Tensor dispatch 2.4.0, Qualcomm dispatch 2.4.0, QNN 2.52.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.2.1...v0.3.0
