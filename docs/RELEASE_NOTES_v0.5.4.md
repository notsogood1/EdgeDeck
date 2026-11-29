**EdgeDeck v0.5.4** fixes chats failing to start with LFM3-Omni-2B on GPU ([#14](https://github.com/notsogood1/EdgeDeck/issues/14)). Installs over v0.5.3 in place.

> [!IMPORTANT]
> Small patch release: only this fix. EdgeDeck ships no model.

## 🐛 Fixes
* **"Could not create conversation" with LFM3-Omni-2B on GPU** ([#14](https://github.com/notsogood1/EdgeDeck/issues/14)):
    * **What was seen:** the model loaded on GPU, but every message, even "Hi", failed with `audio_litert_compiled_model_executor.cc … litert_compiled_model.h:2090`.
    * **Cause:** LiteRT-LM builds the audio encoder (`CompiledModel::Create`) when a conversation starts. EdgeDeck's Settings offered GPU as an audio backend and passed it through, and LiteRT-LM failed to build the audio encoder with GPU options.
    * **Evidence for CPU:** the model's manifest says audio runs on the CPU, and Google's AI Edge Gallery always passes `audioBackend = CPU`.
    * **Fix:** the audio encoder runs on CPU, or on NPU only when the file's audio section is NPU-compiled. A stored GPU choice becomes CPU, and the loaded engine says so. Settings now offers audio on CPU or NPU.
* **Error message:** "Could not create conversation" now names the main, vision and audio backends the engine was built with.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.5.4.apk` — release build, `com.edgedeck.app` 0.5.4 (15), arm64-v8a, minSdk 31 | 136,083,437 bytes | `e6d7cccdca456164e593dec8b172e8ba6fb10f31452e6d1b789424cb7f0015ee` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `e6d7cccdca456164e593dec8b172e8ba6fb10f31452e6d1b789424cb7f0015ee`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 446 unit tests passing (JVM) · Stack unchanged from v0.5.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.5.3...v0.5.4
