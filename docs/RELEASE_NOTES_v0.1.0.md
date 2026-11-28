**EdgeDeck v0.1.0** is the first build: on-device LLM chat for the Pixel 10 (Tensor G5) on LiteRT-LM 0.20.0 and LiteRT 2.4.0, with the Google Tensor dispatch runtime for the TPU/NPU path. **Debug build.**

> [!IMPORTANT]
> Debug build (`com.edgedeck.app.debug`, debug-signed). Not tested on a physical Pixel 10; CPU/GPU/TPU inference is unverified on device. Superseded by v0.2.0, which cannot update this build in place.

## 🔥 What's New: v0.1.0
* **💬 Chat**: Real streaming on-device inference with stop, multiple conversations and generation parameters.
* **📚 Library**: SAF import of `.litertlm` files with progress, cancel, SHA-256, duplicate detection, startup recovery and a per-backend compatibility verdict.
* **🧠 Backends**: Explicit CPU, GPU and TPU/NPU (Tensor G5) with an evidence ladder and no silent fallback.
* **📈 Performance**: Load time, TTFT, tok/s, memory and thermal — unmeasured values shown as *Unavailable*, never 0.

## 🔧 Changes
* **Stack**: LiteRT-LM 0.20.0 · LiteRT 2.4.0 · Tensor dispatch 2.4.0 · AGP 9.5.3 · Kotlin 2.4.21; local-first, no network permission.
* **Build host**: native linux-arm64 aapt2 built from AOSP `android-17.0.0_r1` ([details](https://github.com/notsogood1/EdgeDeck/blob/main/docs/AAPT2_ARM64.md)).

## 🐛 Fixes
* None — initial release.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-debug.apk` — debug build, `com.edgedeck.app.debug` 0.1.0 (1), arm64-v8a | 90,247,813 bytes | `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d` |

SHA-256: `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d`

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/commits/v0.1.0
