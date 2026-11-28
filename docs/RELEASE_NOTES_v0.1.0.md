# EdgeDeck v0.1.0 — DEBUG BUILD

**This is a debug build** (debug-signed, unminified, `com.edgedeck.app.debug`). Not for production.

Asset: `EdgeDeck-debug.apk` — arm64-v8a, minSdk 31, targetSdk 37
SHA-256: `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d`
(verify: `sha256sum EdgeDeck-debug.apk`)

Stack: LiteRT-LM 0.20.0 · LiteRT 2.4.0 · Google Tensor dispatch 2.4.0 (Tensor SDK v2.2) · AGP 9.5.3 · Kotlin 2.4.21 · Compose BOM 2026.11.01.

Status:
- Builds; 150 JVM unit tests pass.
- **Not tested on a physical Pixel 10.** CPU/GPU/TPU inference and TPU telemetry are unverified on device.
- No model included; get `gemma-4-E2B-it_Google_Tensor_G5.litertlm` from Hugging Face (see README).

Install: `adb install -r EdgeDeck-debug.apk` — full steps in docs/PIXEL10_INSTALL.md.
