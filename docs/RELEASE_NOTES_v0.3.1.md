**EdgeDeck v0.3.1** updates the LiteRT runtime to 2.4.1 and both NPU dispatch runtimes (Google Tensor, Qualcomm) to 2.4.1. Same single APK for the Pixel 10 and the US Galaxy S26; installs over v0.3.0 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> NPU execution is still unverified on both phones; nothing has been tested on a Galaxy S26. EdgeDeck ships no model.

## 🔥 What's New: v0.3.1
* **⬆️ LiteRT 2.4.1**: `litert` / `litert-gpu` 2.4.1 under LiteRT-LM 0.20.0 (still the latest LiteRT-LM). Checked: `libLiteRt.so` 2.4.1 exports all 50 LiteRt symbols LiteRT-LM 0.20.0's JNI imports, and none were removed versus 2.4.0.
* **⬆️ Dispatch 2.4.1**: `litert-npu-runtime-google-tensor` and `litert-npu-runtime-qualcomm` 2.4.1, both exporting the versioned `LiteRtDispatchQueryInterface` ABI.

## 🔧 Changes
* **About screen** lists every runtime: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0 (v0.3.0 showed only the Tensor pieces).
* Qualcomm QNN runtime stays at 2.52.0 (latest on Maven Central).

## 🐛 Fixes
* About screen version list (above).

## ⚠️ Known issues
* Same as v0.3.0: S26 SoC strings, `libcdsprpc.so` access, QNN loading and NPU execution unverified. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.3.1.apk` — release build, `com.edgedeck.app` 0.3.1 (5), arm64-v8a, minSdk 31 | 130,458,101 bytes | `9f73c542d0c1e3bea4a8289bf349ee0ca654b6af9b51c8c786462bf8b43bba3d` |

SHA-256: `9f73c542d0c1e3bea4a8289bf349ee0ca654b6af9b51c8c786462bf8b43bba3d`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as v0.2.x/v0.3.0) · 304 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.3.0...v0.3.1
