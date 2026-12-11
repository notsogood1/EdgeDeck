**EdgeDeck v0.4.1** shows each model's KV-cache precision and real context limit, adds an activation-precision setting, and raises the context window to 128K where the model allows it. Installs over v0.4.0 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> Not yet tested on a phone; NPU execution is still unverified on both devices. EdgeDeck ships no model.

## 🔥 What's New: v0.4.1
* **🧮 KV-cache type per model**: read from the bundle's prefill/decode signatures (`kv_cache_k_*` / `kv_cache_v_*` inputs) and shown on each Library card — e.g. the official Gemma 4 E2B Tensor_G5 bundle: **INT8**, cache 640/1024/1536/4096. LiteRT-LM 0.20.0 has **no runtime KV-cache quantization**: the type is fixed when the model is converted, so EdgeDeck shows it rather than offering a switch that would do nothing.
* **📏 Context window up to 128K**: Settings adds 64K and 128K.
    * Fixed-KV bundles (every NPU bundle, and statically exported CPU/GPU bundles) are clamped to their KV-cache length at load.
    * Dynamic-context bundles (`ModelInfo.isDynamicContext()`, typical for CPU/GPU) go up to the model's trained context (`ModelInfo.maxContextTokens`).
    * The Library shows each model's limit and where it came from; Settings warns that 64K–128K needs a lot of RAM.
* **🎚️ Activation precision**: new setting for `EngineConfig.activationDataType` (runtime default, FP16, FP32, INT16, INT8). This is activation precision, not KV quantization; a value the model or backend can't use fails the load with the runtime's message.

## 🔧 Changes
* Engine logs and reports when a requested context was clamped, and why.

## 🐛 Fixes
* None reported against v0.4.0.

## ⚠️ Known issues
* Large contexts are untested on device; the runtime may still reject or run out of memory at sizes the model nominally allows. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.4.1.apk` — release build, `com.edgedeck.app` 0.4.1 (7), arm64-v8a, minSdk 31 | 135,915,761 bytes | `81a60d26f5acf4b1300c8164b1333c50498f2da72a0a5dc371c96afeff7127cd` |

SHA-256: `81a60d26f5acf4b1300c8164b1333c50498f2da72a0a5dc371c96afeff7127cd`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 420 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.4.0...v0.4.1
