# Known limitations

## Not verified (no physical Pixel 10 was available)
- **No on-device testing of any kind.** The APK was built and unit-tested on a Raspberry Pi; it has not been installed on a phone.
- **Tensor G5 TPU/NPU path unverified.** Wiring: `Backend.NPU(nativeLibraryDir)` → libLiteRt 2.4.0 → `libLiteRtDispatch_GoogleTensor.so` 2.4.0 (extracted, `useLegacyPackaging`) → vendor `libedgetpu_litert.so`. Whether initialization succeeds on a Pixel 10 with the official bundle is unknown until tested.
- **APP TELEMETRY: UNVERIFIED.** TPU tile time / energy come from the Google Tensor dispatch hooks (`LITERT_VENDOR_HOOK_ARGS`), which Google documents only for CLI tools. EdgeDeck sets the variable in-process before an NPU load and parses the dump files if they appear. If the dispatch library ignores it in an app, those metrics stay "Unavailable" and NPU cannot reach *Physically verified* (by design).
- The dispatch library may read `LITERT_VENDOR_HOOK_ARGS` once per process; toggling the setting may need an app restart.
- GPU availability is inferred from `libOpenCL.so` on vendor paths; the real GPU init result is only known after a load.
- `Build.SOC_MODEL` on Pixel 10 is compared (normalized) with the bundle's `Tensor_G5`; the actual string reported by the phone has not been observed.
- Whether the Tensor_G5 bundle also runs on CPU/GPU is whatever `ModelInfo.supportedBackends` reports after import; not tested.

## By design
- LiteRT-LM exposes no per-op delegate placement. "Telemetry confirmed" means the runtime returned BenchmarkInfo for a generation on an engine initialized with that backend; for NPU this alone is not called TPU proof.
- No automatic backend fallback. A failed NPU/GPU init is shown as *Error*; the user picks another backend.
- No models are bundled; the official Gemma 4 E2B Tensor_G5 bundle must be imported (3.2 GB; needs ~3.3 GB free for the app-private copy).
- One engine (one loaded model) at a time; switching chats rebuilds the native conversation from stored history (re-prefill).
- Text chat only; vision/audio inputs of Gemma 4 are not exposed.
- Settings are limited to options LiteRT-LM 0.20.0 accepts.

## Build host
- aapt2 is a native build from AOSP android-17.0.0_r1 (version 2.20) via `android.aapt2FromMavenOverride`; not Google's Maven binary (see AAPT2_ARM64.md). AGP prints an "experimental option" warning for it.
- Building on a Raspberry Pi 4: a clean `assembleDebug` takes ~12 min, a from-source aapt2 ~1.5–2 h.
- The debug APK is ~90 MB (LiteRT, GPU accelerator, LiteRT-LM JNI, Tensor dispatch + compiler plugin), unminified, debug-signed.
- `androidx.work` is pulled in transitively by `litert-api`; its permissions are removed from the manifest. Its components remain declared but unused.

## Data
- Compatibility reports are computed when the Library is shown, not persisted.
- A corrupt metadata file is replaced with an empty default; model files on disk are re-adopted at next start as "Recovered model" (startup recovery), partial imports are deleted.
- Performance log keeps the newest 500 records.
