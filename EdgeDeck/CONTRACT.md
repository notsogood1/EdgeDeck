# EdgeDeck implementation contract

Read this and `domain/src/main/kotlin/com/edgedeck/domain/*.kt` before changing code. Domain interfaces are the
cross-module API; do not change them without the integrator's approval. If a change is necessary, keep it additive
where possible and call it out in the review summary.

## Product and runtime rules

- Kotlin, Jetpack Compose, Material 3, Coroutines/Flow, DataStore (no Room), and Koin.
- **Inference is on-device through LiteRT-LM 0.20.0 only.** The current source pins LiteRT, `litert-gpu`, and the
  Google Tensor dispatch runtime to 2.4.1; the only bundled NPU target is Pixel 10 / Google Tensor G5. Qualcomm/S26
  NPU support was removed from current source. LiteRT-LM's POM declares LiteRT 2.4.0; the app's direct 2.4.1
  dependency is intentional. See `docs/VERSIONS.md` and `docs/INFERENCE.md` for the ABI rationale. No llama.cpp,
  GGUF, ONNX, Ollama, cloud inference, placeholder responses, demo metrics, or bundled/fabricated model files.
- **Network:** Hugging Face is used for browsing and user-started model downloads; GitHub Releases is used for
  update checks (on request, or at launch only if the user opted in). An experimental OpenAI-compatible API server
  can be manually started; it uses bearer auth over plain HTTP on all IPv4 interfaces. LAN/VPN reachability is
  unverified; Tailscale Funnel is not integrated, and the API must not be exposed to the Internet. A started download may continue in the background
  through the foreground service. There is no telemetry, analytics, or automatic crash-report upload. Crash
  reports stay in app-private storage unless the user copies them out.
- Never invent measurements. Unavailable values are `Metric.Unavailable(reason)`, never zero.
- **Backend honesty:** the requested main backend is never silently changed to another backend. On NPU engine-init
  failure, diagnostics may retry encoder configurations or text-only while keeping the main decoder on NPU; any
  changes are reported to the user. See `inference/src/main/kotlin/com/edgedeck/inference/NpuDiagnostics.kt` and `docs/INFERENCE.md`.
- Keep the UI monochrome (black, charcoal, grays and white): no accent colors, glow or colored status chips.
- Settings should map to a real LiteRT-LM 0.20.0 option or a clearly described EdgeDeck behavior.
- `minSdk` 31, `targetSdk` 37, compile SDK 37.2, `arm64-v8a` only. The bundled NPU runtime targets Pixel 10 / Tensor G5; other devices are not NPU-supported by this source.

## Module boundaries

| Module | Responsibility and boundary |
| :--- | :--- |
| `:domain` (`com.edgedeck.domain`) | Pure Kotlin models, interfaces and rules; no Android dependency. Keep shared contracts here. |
| `:data` (`com.edgedeck.data`) | JSON DataStores, model import/recovery, Hugging Face transfers, update metadata, model settings and attachment storage. Depends on `:domain`; receives `ModelInspector` through Koin. |
| `:inference` (`com.edgedeck.inference`) | LiteRT-LM wrapper, model inspection and Android device probes. Depends on `:domain`, never on `:data`. |
| `:app` (`com.edgedeck.app`) | Compose UI, ViewModels, session/work lifecycle, foreground services (work and optional API), local crash log and Koin composition. |

## App startup and Koin modules

`EdgeDeckApp.kt` loads these modules. Keep this list in sync when adding or removing a binding.

| Module | File | Main bindings |
| :--- | :--- | :--- |
| `dataModule` | `data/.../di/DataModule.kt` | DataStores and settings/session/conversation/performance/model-library repositories |
| `attachmentModule` | `data/.../attachments/AttachmentModule.kt` | `AttachmentStore` |
| `modelSettingsModule` | `data/.../modelsettings/ModelSettingsModule.kt` | Persistent `ModelSettingsRepository` |
| `huggingFaceModule` | `data/.../hf/HuggingFaceModule.kt` | Catalog, HTTP transport, download records/downloader/manager |
| `updateModule` | `data/.../update/UpdateModule.kt` | Update preferences and GitHub release checker |
| `inferenceModule` | `inference/.../di/InferenceModule.kt` | `InferenceEngine`, `ModelInspector`, `DeviceProbe`, `CompatibilityChecker` |
| `appModule` | `app/.../di/AppModule.kt` | `SessionController` and Home/Performance/Settings ViewModels |
| `libraryChatModule` | `app/.../feature/LibraryChatModule.kt` | Library and Chat ViewModels |
| `huggingFaceUiModule` | `app/.../feature/library/hf/HfUiModule.kt` | Hugging Face browser ViewModel |
| `updateUiModule` | `app/.../feature/update/UpdateUiModule.kt` | `UpdateConfig` and update ViewModel |
| `liveModule` | `app/.../feature/live/LiveModule.kt` | Live mode ViewModel |
| `apiServerModule` | `app/.../server/ApiServerModule.kt` | API token store and OpenAI-compatible API controller |
| `workModule` | `app/.../work/WorkModule.kt` | App-lifetime import/generation scope, work registry, idle unloader and crash log |

`SessionController` is the app-wide owner of load/unload and records load results. If a caller does not provide a
backend, the model's remembered backend is used before the global preference. It does not retry another main
backend. `GenerationHost`, `ImportManager` and `HfDownloadManager` keep their work alive when a screen is left;
`WorkService` provides the user-visible foreground notification while applicable.

## Persistence and privacy

- App data and model files are kept in app-private storage; `android:allowBackup` is false.
- Chat attachments and crash reports are local. Do not add automatic uploads or external crash reporting.
- Network access must stay within the Hugging Face/GitHub flows and the explicitly enabled local API listener
  described above. Never expose the listener to the Internet without resolving the Android/Funnel feasibility and
  transport security first. Bound network response reads and untrusted model-file reads; preserve checks for storage
  limits, checksums and path safety.

## Build and verification

- Versions are pinned in `gradle/libs.versions.toml`; update `RuntimeInfo`, UI labels and current-version docs when
  changing runtime artifacts. Keep historical release notes tied to the versions that shipped in those releases.
- Use the Gradle wrapper, JDK 21 and Android SDK 37.2 on a capable host. The repository's GitHub Actions workflow
  runs JVM tests and debug/release assembly; if local Java/Android tooling is unavailable, say so rather than
  implying tests passed.
- Unit tests use JUnit4 and `kotlinx-coroutines-test`; keep pure logic and repository behavior covered with fakes.
  No Robolectric is currently used. Run this when the environment supports it:
  ```bash
  ./gradlew assembleRelease assembleDebug :domain:test testDebugUnitTest --continue
  ```
- Verify LiteRT-LM API usage against the pinned AAR when available, rather than relying on memory. No NDK is
  required: native libraries come from prebuilt AARs.
