**EdgeDeck v0.4.2** fixes NPU engine creation that v0.4.1 broke on the Pixel 10: on the NPU, the context window and activation precision are no longer passed, so the model's built-in values are used. Installs over v0.4.1 in place.

> [!NOTE]
> **Historical release record:** Qualcomm/S26 runtime details and device-support claims in this note are not current. The current source targets Pixel 10 / Google Tensor G5 for NPU use.

> [!IMPORTANT]
> The fix is based on the runtime error and the LiteRT-LM 0.20.0 source; v0.4.2 has not yet been retested on a phone. EdgeDeck ships no model.

## 🔥 What's New: v0.4.2
* **🧠 NPU uses the model's own context and precision**: on Backend.NPU, `EngineConfig.maxNumTokens` and `activationDataType` are left unset. NPU bundles are AOT-compiled for fixed context sizes (the official Gemma 4 E2B Tensor_G5 bundle: 640/1024/1536/4096) and precision, and the runtime picks them itself. Settings hides both controls while the preferred backend is NPU and explains why; on CPU and GPU they work as in v0.4.1 (up to 128K for dynamic-context models).
* **🔎 NPU-compiled sections per model**: the Library lists which sections of a model file are AOT-compiled for the NPU (those whose operator codes contain LiteRT's `DISPATCH_OP`). Official Tensor_G5 Gemma 4 E2B: text decoder, MTP drafter, vision encoder, audio encoder and audio adapter.
* **🎛️ Encoder backend check**: a vision or audio encoder runs on the NPU only if its section is NPU-compiled; otherwise an NPU choice uses LiteRT-LM's default (vision GPU, audio CPU), and Home says so after the load. The official bundle's encoders are NPU-compiled, so NPU encoders stay on the NPU there.

## 🔧 Changes
* Home shows the loaded engine's context, encoder backends and any load notes.
* Models imported earlier are re-inspected once at start to read their NPU-compiled sections.

## 🐛 Fixes
* NPU load of `gemma-4-E2B-it_Google_Tensor_G5` on a Pixel 10 failed in v0.4.1 with `LiteRtLmJniException: Failed to create engine: UNKNOWN: llm_litert_npu_compiled_model_executor.cc:3555 > … > litert_compiled_model.cc:578`. The failure is in the text decoder's NPU executor, which v0.4.1 configured with a context override (and optionally an activation precision) from Settings. v0.4.2 passes neither on the NPU.

## ⚠️ Known issues
* Untested on a phone, including whether this fully resolves the Pixel 10 NPU failure. See [Known limitations](https://github.com/notsogood1/EdgeDeck/blob/main/docs/KNOWN_LIMITATIONS.md).

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.4.2.apk` — release build, `com.edgedeck.app` 0.4.2 (8), arm64-v8a, minSdk 31 | 135,924,889 bytes | `fee6f48fb249a4992a0fb130c27a8d8d382b7c6e84cd3a5791579ca170a25ac2` |

SHA-256: `fee6f48fb249a4992a0fb130c27a8d8d382b7c6e84cd3a5791579ca170a25ac2`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 425 unit tests passing (JVM) · Stack: LiteRT-LM 0.20.0, LiteRT 2.4.1, Tensor dispatch 2.4.1, Qualcomm dispatch 2.4.1, QNN 2.52.0, CameraX 1.7.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.4.1...v0.4.2
