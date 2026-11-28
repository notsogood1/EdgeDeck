## EdgeDeck Release Notes: Version 0.1.0

[← Back to README](../README.md)

EdgeDeck 0.1.0 is the first release: on-device LLM chat for the Pixel 10 (Tensor G5) on LiteRT-LM.

> [!WARNING]
> **This is a debug build** (debug-signed, unminified, `com.edgedeck.app.debug`). Not for production.
> v0.2.0 and later are release-signed `com.edgedeck.app` builds; see
> [Release notes v0.2.0](RELEASE_NOTES_v0.2.0.md).

**Stack:** LiteRT-LM 0.20.0 · LiteRT 2.4.0 · Google Tensor dispatch 2.4.0 (Tensor SDK v2.2) · AGP 9.5.3 ·
Kotlin 2.4.21 · Compose BOM 2026.11.01 · minSdk 31 / targetSdk 37 · arm64-v8a

---

## Major features and improvements

* **On-device chat** over LiteRT-LM 0.20.0 with streaming and Stop.
* **Explicit CPU, GPU and TPU/NPU (Google Tensor) backends**, with no automatic fallback.
* **Model library**: import through the Android file picker, SHA-256, duplicate detection, `ModelInfo` inspection
  and per-backend compatibility verdicts.
* **Honest metrics**: every value carries its source; unmeasured values show as *Unavailable*, never 0.
* **Local-first**: no network permission, no telemetry.

---

## Known issues

* **Not tested on a physical Pixel 10.** CPU/GPU/TPU inference and TPU telemetry are unverified on a device.
* No model included; get `gemma-4-E2B-it_Google_Tensor_G5.litertlm` from Hugging Face (see the
  [README](../README.md#get-a-model)).

---

## Assets

| | |
| :--- | :--- |
| Asset | `EdgeDeck-debug.apk` (arm64-v8a, minSdk 31, targetSdk 37) |
| SHA-256 | `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d` |
| Unit tests | 150 passed, 0 failed |

Verify with `sha256sum EdgeDeck-debug.apk`. Install with `adb install -r EdgeDeck-debug.apk`.
