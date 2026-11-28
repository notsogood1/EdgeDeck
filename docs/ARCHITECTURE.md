# Architecture

[← Back to README](../README.md)

How EdgeDeck is put together: modules, dependency injection, data flows, the backend ladder,
persistence and network use. Paths are relative to `EdgeDeck/`; Kotlin sources live under
`<module>/src/main/kotlin/com/edgedeck/<module>/`.

> [!IMPORTANT]
> Nothing here has been tested on a Pixel 10 (Tensor G5). Statements about NPU behaviour describe
> what the code does, not observed results.

---

## Modules

| Module | Kind | Contents |
| :--- | :--- | :--- |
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

---

## Koin modules

Started in `app/.../EdgeDeckApp.kt`. The v0.1.0 modules are listed below; v0.2.0 adds bindings for the
Hugging Face browser, the update checker and per-model settings.

| Module | File | Binds |
| :--- | :--- | :--- |
| `dataModule` | `data/.../di/DataModule.kt` | `EdgeDeckDataStores` (single), `SettingsRepository`, `SessionStateRepository`, `ConversationRepository`, `PerformanceLogRepository`, `ModelLibraryRepository` (with `ModelImporter`) |
| `inferenceModule` | `inference/.../di/InferenceModule.kt` | `DeviceProbe`, `ModelInspector`, `CompatibilityChecker` (`DefaultCompatibilityChecker`), `InferenceEngine` (`LiteRtInferenceEngine`) |
| `appModule` | `app/.../di/AppModule.kt` | `SessionController` (single), `HomeViewModel`, `PerformanceViewModel`, `SettingsViewModel` |
| `libraryChatModule` | `app/.../feature/LibraryChatModule.kt` | `LibraryViewModel`, `ChatViewModel` |

---

## Key classes

| Module | Class / file | Role |
| :--- | :--- | :--- |
| `:domain` | `Models.kt` | `ModelEntry`, `ModelInspection`, `DeviceProfile`, `Verdict`, `CompatibilityReport`, `ImportState` |
| `:domain` | `Inference.kt` | `InferenceEngine`, `EngineState`, `GenerationEvent`, `ModelInspector`, `DeviceProbe`, `TpuTelemetry` |
| `:domain` | `Repositories.kt` | Repository interfaces, `PerformanceRecord` (kinds `LOAD`, `GENERATION`, `LOAD_FAILED`) |
| `:domain` | `Chat.kt` | `Conversation`, `ChatMessage`, `GenerationParams`, `GenerationStats` |
| `:domain` | `Backend.kt`, `BackendStatusRules.kt` | Backend ladder and its evidence rules |
| `:domain` | `Metric.kt`, `Compatibility.kt`, `DefaultCompatibilityChecker.kt`, `Versions.kt`, `Settings.kt` | Metrics, compatibility rules, versions, settings |
| `:data` | `store/EdgeDeckDataStores.kt`, `store/JsonStoreSerializer.kt`, `store/StoreModels.kt` | JSON DataStores |
| `:data` | `library/ModelImporter.kt`, `library/DataStoreModelLibraryRepository.kt`, `library/ModelFileStore.kt` | Import pipeline, library, startup recovery |
| `:data` | `library/AndroidModelStorage.kt`, `library/ContentResolverDocumentSource.kt` | Storage and SAF access |
| `:data` | `repository/DataStore{Conversation,PerformanceLog,SessionState,Settings}Repository.kt` | Repositories |
| `:inference` | `LiteRtInferenceEngine.kt` | One `Engine` at a time; all native calls on one dedicated thread under a mutex |
| `:inference` | `LiteRtModelInspector.kt` | `ModelInfo.from(path)` without loading an engine; target SoC fallbacks |
| `:inference` | `AndroidDeviceProbe.kt` | `Build`, `ActivityManager`, `Debug`, `PowerManager`, battery broadcast, library probes |
| `:inference` | `GenerationLogic.kt` | Pure helpers: history mapping, conversation reuse, chunk accumulation, stats, TPU hook parsing |
| `:app` | `session/SessionController.kt` | App-wide owner of load/unload |
| `:app` | `feature/{home,library,chat,performance,settings}/` | Screens and ViewModels |
| `:app` | `ui/components/BackendStatusPanel.kt`, `ui/format/Metrics.kt` | Backend panel, metric formatting |

---

## Data flows

### Import → inspect → compatibility

`LibraryScreen` (SAF `OpenDocument`) → `LibraryViewModel.startImport(uri)` → `ModelLibraryRepository.import`
→ `ModelImporter` (copy, hash, verify, dedupe) → `LiteRtModelInspector.inspect` → `ModelEntry` saved to
`library.json`. `LibraryViewModel.evaluate` runs `CompatibilityChecker.evaluate(entry, DeviceProbe.profile())`
for each entry on display; the report is not persisted.

**New in v0.2.0:** a Hugging Face download is a second source for the same pipeline. The file is downloaded
(resumable), its SHA-256 is checked against the value Hugging Face publishes, and it is then imported exactly
like a picked file. Details: [Model import](MODEL_IMPORT.md).

### Load

UI → `SessionController.loadModel(modelId, backend?)`. In v0.2.0 the backend comes from the model's
remembered settings when the caller passes none. It runs on an application scope behind a mutex, so leaving a
screen does not cancel a native init. `LiteRtInferenceEngine.load` initializes with exactly that backend
(`Backend.CPU(threadCount)`, `Backend.GPU()` or `Backend.NPU(nativeLibraryDir)`). A failure becomes
`EngineState.Failed`; **no other backend is tried**, by the engine or the controller. The controller logs
`LOAD` (with `loadWallMs` and runtime init seconds) or `LOAD_FAILED` to the performance log and, on success,
persists the active model id.

### Quick model switch (v0.2.0)

Picking another model in Chat unloads the current engine and loads the chosen model with **its own** remembered
backend, generation parameters and system prompt. The switch is explicit: if that backend fails, the result is
*Error*, as for any load.

### Chat streaming

`ChatViewModel.send` persists the USER message, then `InferenceEngine.generate(conversation)` emits `Token`
events followed by one of `Completed`, `Stopped` or `Error`. Tokens update an in-memory `StreamingMessage` only.
On completion, stop, error or cancellation, `finish()` re-reads the conversation and appends the MODEL message
(with `GenerationStats`) once; a conversation deleted meanwhile is not recreated. `stop()` calls
`InferenceEngine.stop()` and cancels the job if no terminal event arrives within 5 s.

### Performance records

`SessionController` writes load records; `ChatViewModel.finish` writes a `GENERATION` record via
`generationRecord()` (`feature/chat/ChatLogic.kt`) when stats or an error exist.
`DataStorePerformanceLogRepository` keeps the newest 500. `PerformanceViewModel` builds the screen from the log
and polls `DeviceProbe.snapshot()` once per second only while the screen is visible.

### Update check (v0.2.1)

Runs only when the user asks, or on app start if the user opted in. EdgeDeck queries the latest GitHub Release
of `notsogood1/EdgeDeck` and, if it is newer than the running version (from `BuildConfig`), shows the version,
notes, APK file name and published SHA-256 (GitHub asset digest, or the `SHA-256:` line in the notes) and an
**Open release page** button. EdgeDeck never downloads or installs APKs itself (in-app installation from v0.2.0
was removed in v0.2.1); the user downloads the APK in the browser and installs it with Android's installer.

---

## Backend ladder

`BackendStatus.state` (`domain/Backend.kt`) reports the highest level with `Evidence.Yes`; `ERROR` overrides
all. v0.2.0 removes the former *Physically verified* level.

**Unavailable → Available → Supported → Initialized → Inference active → Telemetry confirmed**, plus **Error**

| State | Evidence rule (`BackendStatusRules.kt`) |
| :--- | :--- |
| Unavailable | None of the below |
| Available | CPU: `arm64-v8a`. GPU: `libOpenCL.so` found. NPU: SoC reported as Google Tensor, `libLiteRtDispatch_GoogleTensor.so` in the APK native dir, and vendor `libedgetpu_litert.so` present (Unknown if not checkable) |
| Supported | `ModelInfo.supportedBackends(TEXT)` lists it; NPU also needs the model's target SoC to match `Build.SOC_MODEL` (normalized) |
| Initialized | `EngineState.Ready` with exactly this backend |
| Inference active | A generation on this backend streamed at least one token this session |
| Telemetry confirmed | Runtime `BenchmarkInfo` with decode tokens > 0 for this model and backend. For NPU, Tensor TPU hook metrics are quoted when observed, as supporting detail |
| Error | Init failed for this backend, or the last generation on it failed |

LiteRT-LM does not expose per-op delegate placement; the UI says so (`NO_PLACEMENT_NOTE`) and states that
`BenchmarkInfo` alone is not proof that the TPU ran the model (`NPU_BENCHMARK_NOT_TPU_PROOF`).

### Target SoC source (v0.2.0)

The NPU *Supported* check needs the model's target SoC. EdgeDeck takes it from the first source that has one,
and shows which source was used:

| Order | Source | Example |
| :---: | :--- | :--- |
| 1 | LiteRT-LM `ModelInfo.socName(TEXT)` | `Tensor_G5` |
| 2 | LiteRT build stamp in the bundle: TFLite metadata entry `LiteRtStamp` (SoC manufacturer + model) | `Google` / `Tensor_G5` |
| 3 | Filename suffix, marked as a fallback in the UI | `_Google_Tensor_G5` |

---

## Metric honesty

`Metric<T>` (`domain/Metric.kt`) is `Measured(value, source)` or `Unavailable(reason)`. Unmeasured values are
never shown as 0.

| Source | Meaning |
| :--- | :--- |
| `RUNTIME` | LiteRT-LM `BenchmarkInfo`: TTFT, prefill/decode tokens and rates, init time, phase marks |
| `WALL_CLOCK` | EdgeDeck's monotonic clock around runtime calls: load wall time, wall TTFT, total |
| `ANDROID_API` | `ActivityManager`, `Debug`, `PowerManager`, battery: memory, thermal, battery temperature |
| `TENSOR_HOOK` | Google Tensor dispatch telemetry-hook dumps (`LITERT_VENDOR_HOOK_ARGS`), armed only for NPU loads with the setting on. **Unverified**: never observed on a device |

---

## Persistence

| What | Where |
| :--- | :--- |
| Metadata | `filesDir/datastore/`: `library.json`, `conversations.json`, `settings.json`, `session.json`, `performance_log.json`. One JSON DataStore per file; unreadable files are replaced with the default value |
| Per-model settings (v0.2.0) | Stored with EdgeDeck's settings in `filesDir/datastore/` |
| Model bytes | `filesDir/models/<id>.litertlm` (temporary `<id>.litertlm.part` during import) |
| Runtime cache (optional) | `cacheDir/litertlm` when `useRuntimeCacheDir` is enabled |
| Backup | `android:allowBackup="false"` |

---

## Network and permissions

Inference is fully on-device. From v0.2.1 the manifest declares:

| Permission | Used for |
| :--- | :--- |
| `android.permission.INTERNET` | Only user-initiated actions: Hugging Face browse/download and the GitHub Releases update check |
| `android.permission.CAMERA` (v0.4.0) | Photos for vision models and Live mode; requested at runtime when used |
| `android.permission.RECORD_AUDIO` (v0.4.0) | Voice for audio models and Live mode; requested at runtime when used |

v0.2.0 also declared `REQUEST_INSTALL_PACKAGES` and an update `FileProvider`; both were removed in v0.2.1.
Unused components merged from LiteRT's transitive dependencies (Google Play Core asset delivery, WorkManager,
Room) are stripped with `tools:node="remove"`.

There is no telemetry, analytics or background network traffic. `ACCESS_NETWORK_STATE` and the other
`androidx.work` permissions merged in by `litert-api` are removed (`tools:node="remove"`). Models picked from
storage go through SAF, which needs no storage permission. The manifest declares `libOpenCL.so` as an optional
native library for the GPU backend.

[← Back to README](../README.md)
