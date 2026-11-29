# Third-party notices

EdgeDeck's own source code is licensed under the [Mozilla Public License 2.0](LICENSE). The release APK also
contains third-party software, which keeps its own license. This file lists the libraries in the release build's
runtime classpath (`:app:releaseRuntimeClasspath`, 230 artifacts in v0.4.4), with the license declared in each
artifact's Maven POM. Test-only libraries (JUnit) are not shipped and are not listed.

## How MPL-2.0 fits with these licenses

MPL-2.0 is a file-level copyleft: it covers EdgeDeck's own source files, and §3.3 lets them be combined into a
"Larger Work" with code under other licenses. Each component keeps its own license.
- **Apache-2.0** components (most entries below) are compatible with MPL-2.0 in such a combination. Their license
  and notice terms are met by this file and the license texts linked here.
- **Proprietary SDK components** (Qualcomm QNN runtime, Google Play Core, Google Play services) aren't covered by
  MPL-2.0 or relicensed by it. They're redistributed only as unmodified binaries inside the APK, under their own
  terms. Anyone who redistributes the APK must follow those terms too.
- **No model is bundled.** Model files a user imports keep their own licenses. The official Gemma 4 E2B bundle is
  Apache-2.0 according to its model card.

## Inference runtime (native code)

| Component | Version | License | Source |
| :--- | :--- | :--- | :--- |
| LiteRT-LM Android (`com.google.ai.edge.litertlm:litertlm-android`) | 0.20.0 | Apache-2.0 | https://github.com/google-ai-edge/LiteRT-LM |
| LiteRT (`com.google.ai.edge.litert:litert`, `litert-api`, `litert-gpu`) | 2.4.1 | Apache-2.0 | https://github.com/google-ai-edge/LiteRT |
| LiteRT NPU runtime for Google Tensor (`litert-npu-runtime-google-tensor`: `libLiteRtDispatch_GoogleTensor.so`, `libLiteRtCompilerPlugin_google_tensor.so`) | 2.4.1 | Apache-2.0 | https://github.com/google-ai-edge/LiteRT |
| LiteRT NPU runtime for Qualcomm (`litert-npu-runtime-qualcomm`: `libLiteRtDispatch_Qualcomm.so`, `libLiteRtCompilerPlugin_Qualcomm.so`) | 2.4.1 | Apache-2.0 | https://github.com/google-ai-edge/LiteRT |
| Qualcomm QNN runtime (`com.qualcomm.qti:qnn-runtime`: `libQnnHtp*.so`, `libQnnSystem.so`, Hexagon V73–V81 Stub/Skel) | 2.52.0 (QAIRT 2.52.0.261104) | **Qualcomm AI Hub Model License** (proprietary; redistributed unmodified as part of the app) | https://softwarecenter.qualcomm.com/api/download/software/licenses/ai_model_hub/v1/LICENSE.pdf |

Build without QNN: `-Pedgedeck.bundleQnn=false`. The Snapdragon NPU path then needs the QNN libraries from another source.

## Proprietary Google SDK components (pulled in transitively by `litert-api`)

| Component | License |
| :--- | :--- |
| `com.google.android.play:ai-delivery`, `asset-delivery`, `core-common` | Play Core Software Development Kit Terms of Service (https://developer.android.com/guide/playcore#license) |
| `com.google.android.gms:play-services-basement`, `play-services-tasks` | Android Software Development Kit License (https://developer.android.com/studio/terms) |

EdgeDeck doesn't use these. Their manifest components and permissions are removed from the APK (see [Known limitations](docs/KNOWN_LIMITATIONS.md)).

## Apache-2.0 libraries

All of the following are licensed under the Apache License, Version 2.0 (https://www.apache.org/licenses/LICENSE-2.0):

| Group | Artifacts / purpose |
| :--- | :--- |
| `androidx.*` (Jetpack) | activity, annotation, appcompat, arch.core, autofill, camera (CameraX core, camera2, lifecycle, view, viewfinder, feature-combination-query), collection, compose (runtime, ui, foundation, animation, material, material3, material-icons-extended), concurrent, core, cursoradapter, customview, datastore, drawerlayout, emoji2, exifinterface, fragment, graphics, interpolator, lifecycle, loader, media3, navigation, navigationevent, profileinstaller, resourceinspection, room, savedstate, sqlite, startup, tracing, vectordrawable, versionedparcelable, viewpager, window, work |
| `org.jetbrains.kotlin`, `org.jetbrains.kotlinx` | Kotlin standard library, kotlinx-coroutines, kotlinx-serialization |
| `org.jetbrains.compose.*`, `org.jetbrains.androidx.*`, `org.jetbrains:annotations` | Compose Multiplatform runtime pieces used by Koin; JetBrains annotations |
| `io.insert-koin` | Koin (core, android, compose, viewmodel) |
| `co.touchlab` | Stately (concurrency, collections, strict) |
| `com.squareup.okio` | Okio |
| `com.google.guava` | Guava, failureaccess, listenablefuture |
| `com.google.code.gson` | Gson |
| `com.google.dagger` | Dagger |
| `com.google.auto.value` | AutoValue annotations |
| `com.google.errorprone`, `com.google.j2objc`, `org.jspecify`, `javax.inject`, `jakarta.inject` | Annotations |

## Build tools (not shipped)

aapt2 built from AOSP `android-17.0.0_r1` (Apache-2.0) is used only on the ARM64 build host.

## License texts

- Mozilla Public License 2.0: [LICENSE](LICENSE)
- Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0.txt
- Qualcomm AI Hub Model License: link above
