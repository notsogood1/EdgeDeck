# EdgeDeck architecture

EdgeDeck is a local-first Android app for chatting with LiteRT-LM (`.litertlm`) models on the device.
Paths below are relative to `EdgeDeck/`; Kotlin sources live under `<module>/src/main/kotlin/com/edgedeck/<module>/`.

> **Status:** no part of this has been tested on a Pixel 10 (Tensor G5). Statements about NPU
> behaviour describe what the code does, not observed results.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `:domain` | Pure Kotlin (coroutines, kotlinx.serialization only) | Models, interfaces, pure rules (compatibility, backend ladder, versions, SoC names) |
| `:data` | Android library | Typed JSON DataStores, SAF import (`ContentResolver`), app-private model files |
| `:inference` | Android library | LiteRT-LM 0.20.0, LiteRT 2.4.0 (+ `litert-gpu`), Google Tensor dispatch runtime 2.4.0 (`litert-npu-runtime-google-tensor`) |
| `:app` | Android application | Jetpack Compose UI, ViewModels, `SessionController`, Koin startup |

Versions are pinned in `gradle/libs.versions.toml` and mirrored in `inference/.../RuntimeInfo.kt`.

```
            :app  (Compose UI, ViewModels, SessionController)
           /   |   \
          v    |    v
      :data    |   :inference      (both: api(project(":domain")))
          \    v    /
           :domain   (pure Kotlin, no Android)
```

Dependencies point only toward `:domain`. `:data` and `:inference` do not know about each other;
`:data` gets a `ModelInspector` from Koin at runtime.

## Koin modules

Started in `app/.../EdgeDeckApp.kt`: `modules(dataModule, inferenceModule, appModule, libraryChatModule)`.

| Module | File | Binds |
|---|---|---|
| `dataModule` | `data/.../di/DataModule.kt` | `EdgeDeckDataStores` (single), `SettingsRepository`, `SessionStateRepository`, `ConversationRepository`, `PerformanceLogRepository`, `ModelLibraryRepository` (with `ModelImporter`) |
| `inferenceModule` | `inference/.../di/InferenceModule.kt` | `DeviceProbe`, `ModelInspector`, `CompatibilityChecker` (`DefaultCompatibilityChecker`), `InferenceEngine` (`LiteRtInferenceEngine`) |
| `appModule` | `app/.../di/AppModule.kt` | `SessionController` (single), `HomeViewModel`, `PerformanceViewModel`, `SettingsViewModel` |
| `libraryChatModule` | `app/.../feature/LibraryChatModule.kt` | `LibraryViewModel`, `ChatViewModel` |

## Key classes

**:domain** (`domain/src/main/kotlin/com/edgedeck/domain/`)
- `Models.kt`: `ModelEntry`, `ModelInspection`, `DeviceProfile`, `Verdict`, `CompatibilityReport`, `ImportState`
- `Inference.kt`: `InferenceEngine`, `EngineState`, `GenerationEvent`, `ModelInspector`, `DeviceProbe`, `TpuTelemetry`
- `Repositories.kt`: repository interfaces, `PerformanceRecord` (kinds `LOAD`, `GENERATION`, `LOAD_FAILED`)
- `Chat.kt`: `Conversation`, `ChatMessage`, `GenerationParams`, `GenerationStats`
- `Backend.kt`, `BackendStatusRules.kt`, `Metric.kt`, `Compatibility.kt`, `DefaultCompatibilityChecker.kt`, `Versions.kt`, `Settings.kt`

**:data** (`data/src/main/kotlin/com/edgedeck/data/`)
- `store/EdgeDeckDataStores.kt`, `store/JsonStoreSerializer.kt`, `store/StoreModels.kt`
- `library/ModelImporter.kt`, `library/DataStoreModelLibraryRepository.kt`, `library/ModelFileStore.kt`,
  `library/AndroidModelStorage.kt`, `library/ContentResolverDocumentSource.kt`
- `repository/DataStore{Conversation,PerformanceLog,SessionState,Settings}Repository.kt`

**:inference** (`inference/src/main/kotlin/com/edgedeck/inference/`)
- `LiteRtInferenceEngine.kt`: one `Engine` at a time; all native calls on one dedicated thread under a mutex
- `LiteRtModelInspector.kt`: `ModelInfo.from(path)` without loading an engine
- `AndroidDeviceProbe.kt`: `Build`, `ActivityManager`, `Debug`, `PowerManager`, battery broadcast, library probes
- `GenerationLogic.kt`: pure helpers (history mapping, conversation reuse, chunk accumulation, stats, TPU hook parsing)

**:app** (`app/src/main/kotlin/com/edgedeck/app/`)
- `session/SessionController.kt`: app-wide owner of load/unload
- `feature/{home,library,chat,performance,settings}/`: screens + ViewModels; `ui/components/BackendStatusPanel.kt`; `ui/format/Metrics.kt`

## Data flows

**Import -> inspect -> compatibility.** `LibraryScreen` (SAF `OpenDocument`) -> `LibraryViewModel.startImport(uri)`
-> `ModelLibraryRepository.import` -> `ModelImporter` (copy, hash, verify, dedupe) -> `LiteRtModelInspector.inspect`
-> `ModelEntry` saved to `library.json`. `LibraryViewModel.evaluate` runs
`CompatibilityChecker.evaluate(entry, DeviceProbe.profile())` for each entry on display; the report is not persisted.
Details: `MODEL_IMPORT.md`.

**Load.** UI -> `SessionController.loadModel(modelId, backend?)` (backend `null` = `AppSettings.preferredBackend`).
It runs on an application scope behind a mutex, so leaving a screen does not cancel a native init.
`LiteRtInferenceEngine.load` initializes with exactly that backend (`Backend.CPU(threadCount)`, `Backend.GPU()`,
or `Backend.NPU(nativeLibraryDir)`). A failure becomes `EngineState.Failed`; **no other backend is tried**, by the
engine or the controller. The controller logs `LOAD` (with `loadWallMs`, runtime init seconds) or `LOAD_FAILED`
to the performance log and, on success, persists the active model id.

**Chat streaming.** `ChatViewModel.send` -> persists the USER message -> `InferenceEngine.generate(conversation)`
emits `Token` events, then one of `Completed` / `Stopped` / `Error`. Tokens update an in-memory `StreamingMessage`
only. On completion, stop, error or cancellation, `finish()` re-reads the conversation and appends the MODEL
message (with `GenerationStats`) once; a conversation deleted meanwhile is not recreated. `stop()` calls
`InferenceEngine.stop()` and cancels the job if no terminal event arrives within 5 s.

**Performance records.** `SessionController` writes load records; `ChatViewModel.finish` writes a `GENERATION`
record via `generationRecord()` (`feature/chat/ChatLogic.kt`) when stats or an error exist.
`DataStorePerformanceLogRepository` keeps the newest 500. `PerformanceViewModel` builds the screen from the log
and polls `DeviceProbe.snapshot()` once per second only while the screen is visible.

## Backend ladder

`BackendState` (`domain/Backend.kt`) has 8 values. `BackendStatus.state` picks the highest level with
`Evidence.Yes`, with `ERROR` overriding all:

| State | Evidence rule (`BackendStatusRules.kt`) |
|---|---|
| `UNAVAILABLE` | none of the below |
| `AVAILABLE` | CPU: arm64-v8a. GPU: `libOpenCL.so` found. NPU: SoC reported as Google Tensor + `libLiteRtDispatch_GoogleTensor.so` in the APK native dir + vendor `libedgetpu_litert.so` (Unknown if not checkable) |
| `SUPPORTED` | `ModelInfo.supportedBackends(TEXT)` lists it; NPU also needs model SoC == `Build.SOC_MODEL` (normalized) |
| `INITIALIZED` | `EngineState.Ready` with exactly this backend |
| `INFERENCE_ACTIVE` | a generation on this backend streamed at least one token this session |
| `TELEMETRY_CONFIRMED` | runtime `BenchmarkInfo` with decode tokens > 0 for this model and backend |
| `PHYSICALLY_VERIFIED` | device SoC == model's NPU target SoC, telemetry confirmed, and for NPU: Tensor hook metrics (tile time or energy) observed |
| `ERROR` | init failed for this backend, or last generation on it failed |

LiteRT-LM does not expose per-op delegate placement; the UI says so (`NO_PLACEMENT_NOTE`), and states that
`BenchmarkInfo` alone is not proof the TPU ran the model (`NPU_BENCHMARK_NOT_TPU_PROOF`).

## Metric honesty

`Metric<T>` (`domain/Metric.kt`) is `Measured(value, source)` or `Unavailable(reason)`. Unmeasured values are
never shown as 0. Each measured value carries a `MetricSource`:
- `RUNTIME`: LiteRT-LM `BenchmarkInfo` (TTFT, prefill/decode tokens and rates, init time, phase marks)
- `WALL_CLOCK`: EdgeDeck's monotonic clock around runtime calls (load wall time, wall TTFT, total)
- `ANDROID_API`: `ActivityManager`, `Debug`, `PowerManager`, battery (memory, thermal, battery temperature)
- `TENSOR_HOOK`: Google Tensor dispatch telemetry-hook dumps (`LITERT_VENDOR_HOOK_ARGS`); armed only for
  NPU loads with `Settings.tensorTelemetryHooks` on. **Unverified**: never observed on a device.

## Persistence

- Metadata: `filesDir/datastore/` — `library.json`, `conversations.json`, `settings.json`, `session.json`,
  `performance_log.json`. One JSON DataStore per file; unreadable files are replaced with the default value.
- Model bytes: `filesDir/models/<id>.litertlm` (temporary `<id>.litertlm.part` during import).
- Optional runtime cache: `cacheDir/litertlm` when `useRuntimeCacheDir` is enabled.
- `android:allowBackup="false"`.

## Local-first

`app/src/main/AndroidManifest.xml` declares **no** `android.permission.INTERNET` (and no other permission);
a comment states this is intentional. Models are imported through SAF, which needs no storage permission.
The manifest declares `libOpenCL.so` as an optional native library for the GPU backend.
