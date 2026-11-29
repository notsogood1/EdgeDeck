**EdgeDeck v0.5.2** warns about web builds of models, which gave garbled replies on a Pixel 10 ([#13](https://github.com/notsogood1/EdgeDeck/issues/13)). Installs over v0.5.1 in place.

> [!IMPORTANT]
> Small patch release: only this change. **If you downloaded `gemma-4-E4B-it-gpu.litertlm`, download `gemma-4-E4B-it.litertlm` (same repository) and use that on GPU or CPU.** EdgeDeck ships no model.

## 🐛 Fixes
* **Garbled replies from `gemma-4-E4B-it-gpu` on GPU** ([#13](https://github.com/notsogood1/EdgeDeck/issues/13)):
    * **Cause:** that file is the **web build** for LiteRT-LM.js / WebGPU, as the model card says. Its text decoder is a GPU Artisan section (`tf_lite_artisan_text_decoder`, `backend_constraint=gpu_artisan`) instead of the standard `tf_lite_prefill_decode` model that Google's Gallery app uses on Android. With `Backend.GPU`, LiteRT-LM 0.20.0 switches to its GPU_ARTISAN executor by itself, and that path produced gibberish on the Pixel 10.
    * **Not the cause:** EdgeDeck's settings. Sampling 0.8 / top-K 40 / top-P 0.95, context and precision at model defaults, and the chat template from the bundle.
    * **Library:** shows *Build: Web GPU build … not the Android model* with a warning.
    * **Compatibility check:** warns on GPU, naming the Android file, and marks CPU/NPU incompatible (no standard decoder). The GPU load isn't blocked.
    * **Hugging Face browser:** `-gpu` / `-web` files get a warning before download that names the file without the suffix.
    * Models already imported are re-inspected once at start.

## 📦 Assets
| File | Size | SHA-256 |
| :--- | ---: | :--- |
| `EdgeDeck-v0.5.2.apk` — release build, `com.edgedeck.app` 0.5.2 (13), arm64-v8a, minSdk 31 | 136,081,325 bytes | `11c9722a109e0ac151233e1737f79214d9cbf32a95c09cfc32e23700fd088b0e` |
| `LICENSE` — Mozilla Public License 2.0 | | |
| `THIRD_PARTY_NOTICES.md` — licenses of bundled libraries | | |

SHA-256: `11c9722a109e0ac151233e1737f79214d9cbf32a95c09cfc32e23700fd088b0e`
Signing certificate SHA-256: `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (same as previous releases) · 444 unit tests passing (JVM) · Stack unchanged from v0.5.0.

**Full Changelog**: https://github.com/notsogood1/EdgeDeck/compare/v0.5.1...v0.5.2
