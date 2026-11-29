# Versions

[← Back to README](../README.md)

Exact versions of EdgeDeck v0.5.4, its toolchain and its libraries. "Latest" claims were checked against Maven
metadata on 2026-11-27 (stable releases only). Library versions are pinned in `EdgeDeck/gradle/libs.versions.toml`.

---

## App

| Property | Value |
| :--- | :--- |
| Version | **0.5.4** (versionCode 15) |
| License | Mozilla Public License 2.0 (third-party: [notices](../THIRD_PARTY_NOTICES.md)) |
| Package (release) | `com.edgedeck.app`, release-signed (APK Signature Scheme v2 + v3) |
| Package (debug) | `com.edgedeck.app.debug`, debug-signed |
| compileSdk / targetSdk / minSdk | 37.2 (`release(37){minorApiLevel=2}`) / 37 / 31 |
| ABI | `arm64-v8a` only |
| Minification | Off (LiteRT and LiteRT-LM use JNI and reflection) |

---

## Build toolchain

| Component | Version | Notes |
| :--- | :--- | :--- |
| Android Gradle Plugin | **9.5.3** | Latest stable (9.6.0 is alpha) |
| Kotlin (Compose + serialization plugins) | **2.4.21** | Latest stable; AGP 9 built-in Kotlin |
| Gradle | **9.9.3** | Wrapper, sha256 `4f2135b7…2b1e4b` verified |
| JDK used by Gradle | OpenJDK 21.0.13 (arm64) | JDK 25 on the build host is JRE-only |
| JVM bytecode target | 17 | |
| aapt2 | 2.20, built from AOSP `android-17.0.0_r1` | ARM64 build host only; see [aapt2 on ARM64](AAPT2_ARM64.md) |
| CMake (aapt2 build) | 4.5.1 (Kitware, aarch64) | |
| Android NDK | none | Not needed: all native code comes as prebuilt AARs |

Compose 1.13 requires compileSdk ≥ 37.1; the LiteRT NPU path requires API 31+.

---

## Inference runtime

| Library | Version |
| :--- | :--- |
| `com.google.ai.edge.litertlm:litertlm-android` | **0.20.0** (tag v0.20.0, `95df4c2a932b4917ace66fcfef6c154e8d2a6699`) |
| `com.google.ai.edge.litert:litert` / `litert-gpu` | **2.4.1** (litertlm 0.20.0's POM declares 2.4.0; 2.4.1 exports all 50 LiteRt symbols its JNI imports, none removed; LiteRT tag v2.4.0 `14b37ee5489894161548390f448c4a68c94f4ce5`) |
| `com.google.ai.edge.litert:litert-npu-runtime-google-tensor` | **2.4.1** (`libLiteRtDispatch_GoogleTensor.so`, exports `LiteRtDispatchQueryInterface`; byte-identical to 2.4.0. LiteRT 2.4.0 and 2.4.1 also export an identical `kLiteRtRuntimeBuiltin` table, 183 entries) |
| `com.google.ai.edge.litert:litert-npu-runtime-qualcomm` | **2.4.1** (`libLiteRtDispatch_Qualcomm.so`, exports `LiteRtDispatchQueryInterface`; Apache-2.0) |
| `com.qualcomm.qti:qnn-runtime` | **2.52.0** = QAIRT 2.52.0.261104, the version LiteRT v2.4.0 pins; still the latest on Maven Central (`third_party/qairt/workspace.bzl`); HTP backend + Hexagon V73/V75/V79/V81 Stub/Skel bundled; Qualcomm AI Hub Model License (redistributed only as part of the app; opt out with `-Pedgedeck.bundleQnn=false`) |
| Google Tensor SDK (compatibility reference) | v2.2 (Nov 24, 2026): Tensor G5 stable LiteRT 2.3.0, nightly 2.4.0.dev20261112 |

---

## Android and Kotlin libraries

| Library | Version |
| :--- | :--- |
| Compose BOM | 2026.11.01 (Compose UI/foundation/animation 1.13.0; Material 3 as pinned by the BOM) |
| material-icons-extended | 1.7.8 |
| activity-compose | 1.13.0 |
| lifecycle (runtime-compose, viewmodel-compose, process) | 2.11.1 |
| navigation-compose | 2.10.2 |
| core-ktx | 1.19.1 |
| DataStore | 1.3.0 |
| documentfile | 1.1.0 |
| kotlinx-coroutines | 1.11.0 |
| kotlinx-serialization-json | 1.13.0 |
| Koin (android, androidx-compose) | 4.2.2 |
| CameraX (core, camera2, lifecycle, view) | 1.7.0 (Live mode) |
| JUnit | 4.13.2 |

**Added in v0.2.0:** no new libraries — the Hugging Face browser and the update checker use the platform `HttpURLConnection`. Test-only: none (fixtures generated with `litert-lm-builder==0.20.0`, see `EdgeDeck/tools/make_stamp_fixture.py`).


---

## History

| Item | Notes |
| :--- | :--- |
| Brief targets | AGP 9.5 / Kotlin 2.4.21: matched |
| LiteRT-LM 0.18.1 → 0.20.0 | Moved after compatibility verification: the official Tensor_G5 Gemma 4 bundle carries `llm_npu_executor_metadata`, handled from 0.20.0, and `libLiteRt` 2.4.0 needs the 2.4.x dispatch ABI. See [Inference](INFERENCE.md#why-litert-240-with-dispatch-240-and-the-earlier-232-pin) |

---

## Model (not bundled)

| Property | Value |
| :--- | :--- |
| File | `gemma-4-E2B-it_Google_Tensor_G5.litertlm` |
| Repository | `litert-community/gemma-4-E2B-it-litert-lm` |
| Size | 3,206,299,658 bytes |
| SHA-256 | `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191` |

[← Back to README](../README.md)
