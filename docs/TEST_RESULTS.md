# Build & test results (2026-11-27, Raspberry Pi 4 build host)

Command: `./gradlew assembleDebug :domain:test testDebugUnitTest --continue`
Result: **BUILD SUCCESSFUL** — **150 unit tests, 0 failures, 0 errors, 0 skipped.**

## APK
- `~/edgedeck/EdgeDeck-debug.apk` (copy of `EdgeDeck/app/build/outputs/apk/debug/app-debug.apk`)
- 90,247,813 bytes, sha256 `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d`
- `com.edgedeck.app.debug` 0.1.0 (1), minSdk 31, targetSdk 37, compileSdk 37.2, arm64-v8a only
- Signed with the debug key, APK Signature Scheme v2 (`apksigner verify`: Verifies)
- Native libs: `libLiteRt.so` (LiteRT 2.4.0), `liblitertlm_jni.so` (LiteRT-LM 0.20.0), `liblitert_jni.so`,
  `libLiteRtClGlAccelerator.so` (GPU), `libLiteRtDispatch_GoogleTensor.so` + `libLiteRtCompilerPlugin_google_tensor.so` (Tensor 2.4.0)
- Permissions: none requested by EdgeDeck; only AndroidX's signature-level `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. No INTERNET.
- Optional native libs declared: `libOpenCL.so`, `libedgetpu_util.so`, `libedgetpu_litert.so` (+ vendor entries merged from LiteRT).

## Unit tests (JUnit4, JVM; no Robolectric, no device)
| Module | Class | Tests |
|---|---|---|
| domain | DefaultCompatibilityCheckerTest | 16 |
| domain | BackendStatusRulesTest (ladder, ERROR, NPU telemetry ≠ TPU proof, physical verification) | 9 |
| domain | VersionsTest | 4 |
| data | ModelImporterTest (progress, SHA-256, cancel cleanup, extension, space, duplicates, inspector failure) | 10 |
| data | DataStoreModelLibraryRepositoryTest | 6 |
| data | LibraryRecoveryTest (partials removed, orphans adopted, duplicates dropped) | 2 |
| data | JsonStoreSerializerTest | 5 |
| data | DataStoreConversationRepositoryTest | 4 |
| data | SimpleRepositoriesTest (settings, session, perf-log cap) | 4 |
| inference | GenerationLogicTest (history mapping, chunk accumulation, stats, BenchmarkInfo marks, TPU hook parsing, textproto) | 14 |
| app | ChatLogicTest | 12 |
| app | ChatViewModelTest (streaming, stop, stop timeout, errors without fake text, send refused when not ready) | 7 |
| app | LibraryViewModelTest (import progress/cancel/failure, backend picker rules) | 11 |
| app | SessionControllerTest (explicit backend, **failure never retried on another backend**, null≠0) | 8 |
| app | HomeStateTest | 9 |
| app | PerformanceStateTest | 5 |
| app | BackendStatusTextTest | 5 |
| app | MetricsTest (Unavailable never 0, TPU/phase lines, sources) | 7 |
| app | FormatTest | 7 |
| app | SettingsOptionsTest | 4 |
| app | NavRoutesTest | 1 |

Earlier separate runs: domain/data/inference also passed against LiteRT-LM 0.18.1 before the 0.20.0 upgrade.

## aapt2 (native, linux-arm64)
`smoketest/run.sh`: compile, link (binary + proto) against android-37.0, dump badging/resources/xmltree,
daemon mode — all pass (`toolchain/aapt2-build/smoketest.log`). AGP 9.5.3 used it for the full build.

## Not run
- Instrumented/UI tests on a device or emulator: none available (no Pixel 10 attached; no arm64 emulator images run on this host).
- CPU / GPU / TPU inference, `.litertlm` import on device, TPU failure/no-fallback on device, telemetry on device:
  **not executed** — see PIXEL10_INSTALL.md for the exact steps. No inference result or metric in these docs comes from a device.
