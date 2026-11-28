# EdgeDeck — exact versions

All "latest" claims were checked against Maven metadata on 2026-11-27 (stable releases only).

## Build
| Component | Version | Notes |
|---|---|---|
| Android Gradle Plugin | 9.5.3 | latest stable (9.6.0 is alpha) |
| Kotlin (Compose + serialization plugins) | 2.4.21 | latest stable; AGP 9 built-in Kotlin |
| Gradle | 9.9.3 | wrapper, sha256 `4f2135b7…2b1e4b` verified |
| JDK used by Gradle | OpenJDK 21.0.13 (arm64) | JDK 25 on this host is JRE-only |
| JVM bytecode target | 17 | |
| compileSdk / targetSdk / minSdk | 37.2 (`release(37){minorApiLevel=2}`) / 37 / 31 | Compose 1.13 requires compileSdk ≥ 37.1; NPU requires API 31+ |
| ABI | arm64-v8a only | |
| aapt2 | 2.20, built from AOSP android-17.0.0_r1 | see AAPT2_ARM64.md |
| CMake (aapt2 build) | 4.5.1 (Kitware, aarch64) | |
| Android NDK | none | not needed: all native code comes as prebuilt AARs |

## Libraries
| Library | Version |
|---|---|
| com.google.ai.edge.litertlm:litertlm-android | **0.20.0** (tag v0.20.0, `95df4c2a932b4917ace66fcfef6c154e8d2a6699`) |
| com.google.ai.edge.litert:litert / litert-gpu | **2.4.0** (declared by litertlm 0.20.0's POM; LiteRT tag v2.4.0 `14b37ee5489894161548390f448c4a68c94f4ce5`) |
| com.google.ai.edge.litert:litert-npu-runtime-google-tensor | **2.4.0** (libLiteRtDispatch_GoogleTensor.so, exports `LiteRtDispatchQueryInterface`) |
| Google Tensor SDK (compatibility reference) | v2.2 (Nov 24, 2026): Tensor G5 stable LiteRT 2.3.0, nightly 2.4.0.dev20261112 |
| Compose BOM | 2026.11.01 (Compose UI/foundation/animation 1.13.0; Material 3 version as pinned by the BOM) |
| material-icons-extended | 1.7.8 |
| activity-compose | 1.13.0 |
| lifecycle (runtime-compose, viewmodel-compose) | 2.11.1 |
| navigation-compose | 2.10.2 |
| core-ktx | 1.19.1 |
| DataStore | 1.3.0 |
| kotlinx-coroutines | 1.11.0 |
| kotlinx-serialization-json | 1.13.0 |
| Koin (android, androidx-compose) | 4.2.2 |
| JUnit | 4.13.2 |

Planned in the brief: AGP 9.5 / Kotlin 2.4.21 — matched. LiteRT-LM target moved from 0.18.1 to 0.20.0
after the compatibility verification (the official Tensor_G5 Gemma 4 bundle carries
`llm_npu_executor_metadata`, handled from 0.20.0; libLiteRt 2.4.0 needs the 2.4.x dispatch ABI).

## Model (not bundled)
`gemma-4-E2B-it_Google_Tensor_G5.litertlm`, litert-community/gemma-4-E2B-it-litert-lm,
3,206,299,658 bytes, sha256 `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191`.
