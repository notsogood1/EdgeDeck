# Test results

[← Back to README](../README.md)

**Historical report:** these results describe the published EdgeDeck v0.5.5 source/APK on the Raspberry Pi 4 build host. They do not cover the current working tree, which adds an experimental API-server draft and removes the old Qualcomm NPU dependencies; those edits have not been compiled or tested. The recorded tests are JVM unit tests (JUnit4, kotlinx-coroutines-test); no Robolectric, no device.

---

## Summary

| Item | Result |
| :--- | :--- |
| Date | 2026-11-28 |
| Command | `./gradlew assembleRelease assembleDebug :domain:test testDebugUnitTest --continue` |
| Result | **BUILD SUCCESSFUL** — **452 unit tests, 0 failures, 0 errors, 0 skipped** |


---

## APK

| Property | Value |
| :--- | :--- |
| Package | `com.edgedeck.app` 0.5.5 (versionCode 16) |
| SDK levels | minSdk 31, targetSdk 37, compileSdk 37.2 |
| ABI | `arm64-v8a` only |
| Signing | Release key, APK Signature Scheme v2 + v3 |
| Native libs | `libLiteRt.so` (LiteRT 2.4.1), `liblitertlm_jni.so` (LiteRT-LM 0.20.0), `liblitert_jni.so`, `libLiteRtClGlAccelerator.so` (GPU), Google Tensor dispatch/compiler plugin 2.4.1, Qualcomm dispatch 2.4.1, QNN runtime 2.52.0 (bundled by default) |
| Permissions | `INTERNET` (user-initiated Hugging Face / GitHub actions), `CAMERA` and `RECORD_AUDIO` (runtime, for images/audio/Live), plus AndroidX's signature-level `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` |
| Optional native libs | `libOpenCL.so`, `libedgetpu_util.so`, `libedgetpu_litert.so` (+ vendor entries merged from LiteRT) |

| Property | Value |
| :--- | :--- |
| File | `EdgeDeck-v0.5.5.apk` (release build) |
| Size | 136,088,737 bytes |
| SHA-256 | `dedacd287136e70f1e6ae517b80e4ddaaf7842978eb49428ba860d6721e2714a` |
| Signing certificate SHA-256 | `ec36495d9802860840d5039eca5ef7cd2c2105cba7a7250317a374ec63a7d483` (CN=EdgeDeck, O=EdgeDeck) |
| `apksigner verify` | Verifies (APK Signature Scheme v3; v2 not required at minSdk 31) |


---

## Unit tests

| Module | Class | Tests |
| :--- | :--- | ---: |
| domain | AttachmentRulesTest | 4 |
| domain | BackendStatusRulesTest | 9 |
| domain | ContextLimitsTest | 9 |
| domain | DefaultCompatibilityCheckerTest | 16 |
| domain | ModelSettingsTest | 7 |
| domain | QualcommCompatibilityTest | 15 |
| domain | SocCatalogTest | 13 |
| domain | SocCatalogVariantSuffixTest | 1 |
| domain | VersionsTest | 4 |
| domain | WavFormatTest | 4 |
| domain | WebBuildTest | 3 |
| data | AttachmentFilesTest | 11 |
| data | BoundedReadTest | 2 |
| data | DataStoreConversationRepositoryTest | 6 |
| data | DataStoreModelLibraryRepositoryTest | 6 |
| data | DataStoreModelSettingsRepositoryTest | 5 |
| data | GitHubReleasesTest | 7 |
| data | HfApiParsingTest | 8 |
| data | HfFileDownloaderTest | 15 |
| data | ImportDownloadedTest | 5 |
| data | ImportLimitsTest | 2 |
| data | JsonStoreSerializerTest | 5 |
| data | LibraryRecoveryTest | 2 |
| data | ModelImporterTest | 10 |
| data | SimpleRepositoriesTest | 4 |
| data | UpdateRulesTest | 20 |
| inference | DispatchLibrarySelectionTest | 4 |
| inference | GenerationLogicTest | 14 |
| inference | KvCacheInfoTest | 5 |
| inference | LiteRtLmBundleReaderTest | 19 |
| inference | MultimodalLogicTest | 16 |
| inference | NpuLoadLadderTest | 3 |
| app | AttachmentLogicTest | 11 |
| app | BackendStatusTextTest | 5 |
| app | BackendVendorLabelTest | 2 |
| app | BackgroundWorkTest | 5 |
| app | ChatAttachmentsViewModelTest | 8 |
| app | ChatLogicTest | 12 |
| app | ChatModelSwitchTest | 8 |
| app | ChatRowsTest | 3 |
| app | ChatViewModelTest | 7 |
| app | DeviceSocRowsTest | 3 |
| app | EnergyVadTest | 10 |
| app | FileSocHintsTest | 3 |
| app | FormatTest | 7 |
| app | HfBrowserLogicTest | 7 |
| app | HfBrowserViewModelTest | 5 |
| app | HomeStateTest | 9 |
| app | IntroContentTest | 3 |
| app | LibraryModelSettingsTest | 5 |
| app | LibraryViewModelTest | 11 |
| app | LiveControllerTest | 12 |
| app | LiveLogicTest | 10 |
| app | MetricsTest | 7 |
| app | ModelSwitcherLogicTest | 7 |
| app | NavRoutesTest | 1 |
| app | PerformanceStateTest | 5 |
| app | SentenceSplitterTest | 8 |
| app | SessionControllerTest | 15 |
| app | SettingsOptionsTest | 5 |
| app | TtsOfflineOnlyTest | 1 |
| app | UpdateFormattingTest | 3 |
| **Total** | | **452** |

`LiteRtLmBundleReaderTest.officialTensorG5BundleCarriesStamp` ran against the real 3.2 GB Tensor_G5 bundle on the build host (not skipped): `LiteRtStamp` = Google / Tensor_G5.


---

## aapt2 (native, linux-arm64)

`smoketest/run.sh`: compile, link (binary + proto) against android-37.0, dump badging/resources/xmltree and daemon
mode all pass (`toolchain/aapt2-build/smoketest.log`). AGP 9.5.3 uses it for the full build. See
[aapt2 on ARM64](AAPT2_ARM64.md).

---

## Not run

| Area | Status |
| :--- | :--- |
| Instrumented/UI tests | None: no Pixel 10 attached, and no arm64 emulator images run on this host |
| CPU / GPU / TPU inference on device | **Not executed** |
| `.litertlm` import, Hugging Face download and in-app update on device | **Not executed** |
| TPU failure/no-fallback and telemetry on device | **Not executed** |

No inference result or metric in these docs comes from a device. The steps to collect them are in
[Pixel 10 install](PIXEL10_INSTALL.md).

---

## Previous: v0.5.4 (2026-11-29)

446 unit tests passing; `EdgeDeck-v0.5.4.apk`, 136,083,437 bytes, SHA-256 `e6d7cccdca456164e593dec8b172e8ba6fb10f31452e6d1b789424cb7f0015ee`.

---

## Previous: v0.5.3 (2026-11-29)

444 unit tests passing; `EdgeDeck-v0.5.3.apk`, 136,081,237 bytes, SHA-256 `17b45687967021675eb4babefdc15ab32418a3fb334a1178add856084d53ab07`.

---

## Previous: v0.5.2 (2026-11-29)

444 unit tests passing; `EdgeDeck-v0.5.2.apk`, 136,081,325 bytes, SHA-256 `11c9722a109e0ac151233e1737f79214d9cbf32a95c09cfc32e23700fd088b0e`.

---

## Previous: v0.5.1 (2026-11-29)

441 unit tests passing; `EdgeDeck-v0.5.1.apk`, 136,079,001 bytes, SHA-256 `1cbc6ecff75adc3267a69f0d05e3bfc241e681a1b069fa8cbe76a499734d2854`.

---

## Previous: v0.5.0 (2026-11-28)

438 unit tests passing; `EdgeDeck-v0.5.0.apk`, 136,076,397 bytes, SHA-256 `c177b1b1e45440fab67950266c37cffd2fe9aebfa8edd7a30378347b509e3a24`.

---

## Previous: v0.4.4 (2026-11-28)

433 unit tests passing; `EdgeDeck-v0.4.4.apk`, 135,980,761 bytes, SHA-256 `8f97f5c322b704a279ca809ad36ffabe9783bba1ba87b22a33e843b41b0e1d9b`.

---

## Previous: v0.4.3 (2026-11-28)

428 unit tests passing; `EdgeDeck-v0.4.3.apk`, 135,944,041 bytes, SHA-256 `54e84adf97a9dd9505771c0c7d768ee236fdfb65055fb9e542bf946eeba106ae`.

---

## Previous: v0.4.2 (2026-11-28)

425 unit tests passing; `EdgeDeck-v0.4.2.apk`, 135,924,889 bytes, SHA-256 `fee6f48fb249a4992a0fb130c27a8d8d382b7c6e84cd3a5791579ca170a25ac2`.

---

## Previous: v0.4.1 (2026-11-28)

420 unit tests passing; `EdgeDeck-v0.4.1.apk`, 135,915,761 bytes, SHA-256 `81a60d26f5acf4b1300c8164b1333c50498f2da72a0a5dc371c96afeff7127cd`.

---

## Previous: v0.4.0 (2026-11-28)

408 unit tests passing; `EdgeDeck-v0.4.0.apk`, 135,893,725 bytes, SHA-256 `42c2c0ea09bb39799ae4343e34fae9220fad357c66918ae5617d461880586d57`.

---

## Previous: v0.3.1 (2026-11-28)

304 unit tests passing; `EdgeDeck-v0.3.1.apk`, 130,458,101 bytes, SHA-256 `9f73c542d0c1e3bea4a8289bf349ee0ca654b6af9b51c8c786462bf8b43bba3d`.

---

## Previous: v0.3.0 (2026-11-28)

304 unit tests passing; `EdgeDeck-v0.3.0.apk`, 130,456,001 bytes, SHA-256 `67888942db72ead45b61572df0dcc3bf26379e3d10d6b41a2693bb7847c31d7c`.

---

## Previous: v0.2.1 (2026-11-28)

265 unit tests passing; `EdgeDeck-v0.2.1.apk`, 69,158,515 bytes, SHA-256 `00a6764995947df05a5156dac24ed39dbfb5f00ac8ff19df2c3cc99704be70c2`.

---

## Previous: v0.2.0 (2026-11-28)

278 unit tests passing; `EdgeDeck-v0.2.0.apk`, 69,233,835 bytes, SHA-256 `97f8ac34ea0afc42e0e8c6cd2037bb0167efd1ab7b190c73b02b9dc43be3ba52`.

---

## Previous: v0.1.0 (2026-11-27)

| Item | Result |
| :--- | :--- |
| Command | `./gradlew assembleDebug :domain:test testDebugUnitTest --continue` |
| Result | **BUILD SUCCESSFUL** — 150 unit tests, 0 failures, 0 errors, 0 skipped |
| APK | `EdgeDeck-debug.apk`, `com.edgedeck.app.debug` 0.1.0 (1), 90,247,813 bytes, debug key (v2), no `INTERNET` permission |
| SHA-256 | `7834e45169b38f46f4e119747312b4020838ada03640e3c6700ed8cf8c16b38d` |
| Earlier runs | domain/data/inference also passed against LiteRT-LM 0.18.1 before the 0.20.0 upgrade |

[← Back to README](../README.md)
