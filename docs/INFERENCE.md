# Inference

[← Back to README](../README.md)

How the `:inference` module runs LLM chat on the device with Google AI Edge LiteRT-LM: engine use, the
no-fallback rule, the backend ladder, Tensor TPU telemetry hooks and metric sources.

| Component | Artifact | Version |
| :--- | :--- | :--- |
| LiteRT-LM | `com.google.ai.edge.litertlm:litertlm-android` | **0.20.0** |
| LiteRT | `com.google.ai.edge.litert:litert`, `litert-gpu` | **2.4.0** |
| Google Tensor dispatch | `com.google.ai.edge.litert:litert-npu-runtime-google-tensor` | **2.4.0** |
| Google Tensor SDK (NPU path reference) | — | v2.2 |

There is no other inference path: no cloud, no fallback engine, no sample output. (v0.2.0's network use is limited
to user-initiated Hugging Face and GitHub actions and never touches inference.)

> [!IMPORTANT]
> **App telemetry: unverified until the Pixel 10 test.** None of the telemetry described here
> (BenchmarkInfo, mark durations, TPU hook dumps) has been observed on a device yet.

Every LiteRT-LM call below was checked with `javap` (signatures, Kotlin metadata and bytecode) against the classes
in the 0.20.0 AAR. The 0.18.1 → 0.20.0 change is backward compatible for every call EdgeDeck makes. Nothing was run
on a device.

---

## Components

| Interface (`:domain`) | Implementation | Notes |
| :--- | :--- | :--- |
| `InferenceEngine` | `com.edgedeck.inference.LiteRtInferenceEngine` | One `Engine` at a time and one native `Conversation` per chat. |
| `ModelInspector` | `com.edgedeck.inference.LiteRtModelInspector` | Uses `ModelInfo.from(path)` (closed with `use`) on `Dispatchers.IO`. Does not load an engine. |
| `DeviceProbe` | `com.edgedeck.inference.AndroidDeviceProbe` | Reads Android `Build`, `ActivityManager`, `Debug`, `PowerManager` and the battery broadcast. |
| `CompatibilityChecker` | `com.edgedeck.domain.DefaultCompatibilityChecker` | Pure rules, unit-tested. |

Koin: `com.edgedeck.inference.di.inferenceModule` binds all four as `single`. It needs `androidContext()`.

Pure logic that is unit-tested without the native library:
- `:domain`: `BackendStatusRules`, `DefaultCompatibilityChecker`, `VersionCompare`, `SocNames`
- `:inference`: `GenerationLogic.kt`, which holds `ChatHistoryMapper`, `ConversationPlanner`, `ChunkAccumulator`, `StatsMapper` and `LogSeverityNames`

---

## Engine use

### Threading
- All native objects are created, used and closed on one dedicated thread (`edgedeck-litertlm`, a
  single-thread executor) while a `Mutex` is held. This covers `Engine(...)`, `initialize()`,
  `createConversation`, `sendMessageAsync`, `getBenchmarkInfo` and `close`.
- `Conversation.cancelProcess()` is the only call made from other threads. It is the runtime's own
  entry point for cancelling from another thread.

### `load(model, backend, settings)`
1. Stop any running generation, then close the previous `Conversation` and `Engine`.
2. Apply the process-wide settings:
   - `Engine.setNativeMinLogSeverity(LogSeverity.X)` from `AppSettings.nativeLogSeverity`. An unknown
     name leaves the runtime default unchanged and is logged.
   - `ExperimentalFlags.enableBenchmark = settings.runtimeBenchmarkEnabled`. The bytecode shows that
     `Engine.initialize()` reads this flag, so it has to be set before `initialize()`.
3. Build the config:
   `EngineConfig(modelPath, backend, visionBackend, audioBackend, maxNumTokens, maxNumImages, cacheDir = <cacheDir>/litertlm when useRuntimeCacheDir, activationDataType)`.
   On **NPU**, `maxNumTokens` and `activationDataType` are left null so the bundle's compiled context sizes and precision are used; on CPU/GPU they come from Settings (context clamped per model, see `ContextLimits`). An NPU vision/audio encoder is requested only when that encoder's section in the model file contains `DISPATCH_OP`; otherwise LiteRT-LM's default encoder backend (vision GPU, audio CPU) is used and reported (`EncoderPlanner`).
   The 0.20.0 `SpeculativeDecodingConfig` stays at its default.
   - The 0.20.0 NPU flags stay **null**: `ExperimentalFlags.enableNeonForNpuGreedySampling`,
     `useHwMaskingForNpu`, `useHwCacheUpdateForNpu` and `useHwPleForNpu`.
   - With those flags null, the runtime uses the bundle's own `llm_npu_executor_metadata`. The
     official `gemma-4-E2B-it_Google_Tensor_G5.litertlm` sets all four to true there and must be used
     as-is.
   - CPU: `Backend.CPU(threadCount = settings.cpuThreads)`. In 0.18.1 and 0.20.0, `numOfThreads` is deprecated in favour of `threadCount`.
   - GPU: `Backend.GPU()`. This uses OpenCL; the app manifest declares `uses-native-library libOpenCL.so` with `required=false`.
   - NPU: `Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)`. This needs `useLegacyPackaging = true` so that the `.so` files are extracted.
4. Call `Engine(config).initialize()` and time it with `SystemClock.elapsedRealtimeNanos()`. The result
   is `EngineState.Ready(loadWallMs = …)`.
5. `Ready.runtimeInitSec` starts as `Metric.Unavailable`, because LiteRT-LM only exposes
   `initTimeInSecond` through `Conversation.getBenchmarkInfo()`. After the first completed generation,
   if the runtime reports a positive value, the state is updated to
   `Metric.Measured(…, RUNTIME)`.
6. Any exception produces `EngineState.Failed(modelId, backend, "<ExceptionClass>: <message> (cause: …)")`.

### Backend selection and the no-fallback rule
The engine is initialized with **exactly** the backend the caller asks for. When that fails, the
result is `EngineState.Failed`. **No other backend is ever tried automatically**: not NPU→GPU, not
GPU→CPU. To switch, the user has to pick another backend explicitly. In v0.2.0 the backend remembered for a model (used by the Chat quick model switcher) is still an explicit choice: it is the only backend tried for that load. Status reporting follows the
same rule, so a backend is never shown as "initialized" unless `initialize()` returned for it.

### `generate(conversation)`
- `ChatHistoryMapper` splits the conversation into two parts:
  - The **new prompt**: the last message, which must be a non-blank USER message.
  - The **history** (`HistoryTurn`s): prior USER/MODEL messages. SYSTEM messages are excluded,
    because the system prompt is passed as `ConversationConfig.systemInstruction`. Messages with an
    `error` and blank messages are also excluded. Stopped partial replies are kept, because they are
    real output.
- The native `Conversation` is reused only when the `ConversationKey` is unchanged **and** the
  history it is known to hold matches the app's history (`ConversationPlanner`).
  - `ConversationKey` is the chat id, the validated `GenerationParams`, the system prompt and the
    engine epoch.
  - Anything else recreates it with
    `ConversationConfig(systemInstruction, initialMessages = history → Message.user/Message.model, samplerConfig = SamplerConfig(topK, topP, temperature, seed), maxOutputToken)`.
  - After a stop or an error the native history is treated as unknown, so the next turn rebuilds it.
- The engine uses the callback overload `sendMessageAsync(text, MessageCallback)` with its own
  unlimited channel, not the library's `Flow` overload. The bytecode shows why:
  - The library's `callbackFlow` uses `trySend` into the default buffer.
  - Its `awaitClose {}` is empty, so cancelling the collector would neither call `cancelProcess()`
    nor wait for the native side to finish.
- **Chunks are deltas.** `Conversation$JniMessageCallbackImpl.onMessage` parses each native JSON into
  one `Message` and forwards it without accumulating. `ChunkAccumulator(DELTA)` appends each chunk and
  emits it as `GenerationEvent.Token`. Text is the concatenation of the `Content.Text` parts of
  `Message.contents`. A `CUMULATIVE` mode exists and is tested, but it is not used.
- Timing:
  - Wall TTFT runs from just before `sendMessageAsync` to the first non-empty chunk.
  - Wall total runs until `onDone` or `onError`.
- Outcomes:
  - **Completed.** If benchmark is enabled, `getBenchmarkInfo()` is read, with failures caught. Its
    values go into `GenerationStats` through `StatsMapper`.
  - **Stopped.** This happens on `stop()`, or when the runtime reports status code 1 (CANCELLED), which
    the library delivers as a `CancellationException`. Runtime fields are **not** read after a
    cancel, because they could describe the previous turn.
    - If the runtime does not acknowledge the cancel within 3 s, the generation still ends as Stopped
      and the conversation is discarded.
  - **Error.** The real exception message is surfaced.
  - **Collector cancelled.** `cancelProcess()` is called, then the engine waits up to 3 s for native
    acknowledgement before the conversation is closed.

---

## Backend status ladder (`BackendStatusRules`)

`BackendStatus.state` reports the highest level reached. v0.2.0 removes the former *Physically verified* level:

**UNAVAILABLE → AVAILABLE → SUPPORTED → INITIALIZED → INFERENCE_ACTIVE → TELEMETRY_CONFIRMED**

**ERROR** overrides all of them whenever `error != null`.

| Level | Yes | No | Unknown |
| :--- | :--- | :--- | :--- |
| **available** | **CPU:** the device lists `arm64-v8a`.<br>**GPU:** `libOpenCL.so` exists at `/vendor/lib64/` or `/system/vendor/lib64/`.<br>**NPU:** all three hold: (1) `Build.SOC_MANUFACTURER` is "Google" or `SOC_MODEL` starts with "Tensor" (normalized), (2) `libLiteRtDispatch_GoogleTensor.so` is in `nativeLibraryDir`, (3) the vendor `libedgetpu_litert.so` exists. | Any of those facts is false. Detail shows raw `SOC_*` values. | A file check was denied, or device facts have not been read yet. |
| **supported** | `ModelInfo.supportedBackends(TEXT)` lists the backend. For NPU, the model's target SoC must also equal `Build.SOC_MODEL` after normalization (`Tensor_G5` = `Tensor G5`). | Not listed, or the SoC names differ. Both raw names are shown. | No model, not inspected, or NPU listed without a target SoC from any source. |
| **initialized** | `EngineState.Ready` with exactly this backend: `Engine.initialize()` returned. | `Failed` with this backend, idle, or loaded with another backend. | `Loading` with this backend. |
| **inferenceActive** | A generation on an engine initialized with this backend, for this model, streamed at least one token this session. | Otherwise. | n/a |
| **telemetryConfirmed** | A completed generation on this backend and model returned `BenchmarkInfo` with `lastDecodeTokenCount > 0`. For NPU, the latest Tensor TPU hook metrics (tile time or energy) for this model are quoted in the evidence text when observed; they are supporting detail, not a separate level. | No such generation. | Runtime benchmark disabled. |
| **error** | Shows `Failed` init for this backend, or the last generation error on this backend. Cleared by a successful init or generation on it. | | |

### Target SoC sources (v0.2.0)

The NPU *supported* check uses the first available source, and the UI names it:

| Order | Source | Example |
| :---: | :--- | :--- |
| 1 | `ModelInfo.socName(TEXT)` | `Tensor_G5` |
| 2 | Bundle's LiteRT build stamp: TFLite metadata entry `LiteRtStamp` (SoC manufacturer + model) | `Google` / `Tensor_G5` |
| 3 | Filename suffix (clearly marked fallback) | `_Google_Tensor_G5` |

### Wording of the evidence text

- Telemetry text always says *LiteRT-LM does not expose per-op delegate placement*. A confirmation shows that the
  runtime completed a generation on the engine created for that backend, not which ops ran where.
- For NPU, the telemetry text also says that BenchmarkInfo on its own is **not** proof that the TPU executed the
  model. TPU hook metrics, when present, are the closest evidence EdgeDeck can show.

---

## Tensor TPU telemetry hooks (Tensor SDK v2.2 "telemetry hooks")

**When the hooks are armed.** They are used when `AppSettings.tensorTelemetryHooks` is on (the
default) and the backend is NPU. Before `Engine(...)` is created, the engine does the following:
1. Creates `filesDir/tensor_hooks/` and deletes old `power.txt` and `tile_time.txt` dumps.
2. Writes `hook_args.textproto`:
   ```
   dump_power_metrics: true
   power_dump_path: "<abs>/power.txt"
   dump_tpu_tile_time_metrics: true
   tpu_tile_time_metrics_dump_path: "<abs>/tile_time.txt"
   ```
3. Calls `Os.setenv("LITERT_VENDOR_HOOK_ARGS", <textproto path>, true)`.

**Where the keys come from.** The keys are confirmed as strings inside
`libLiteRtDispatch_GoogleTensor.so`: `dump_power_metrics:true`, `dump_tpu_tile_time_metrics:true`,
`power_dump_path:"` and `LITERT_VENDOR_HOOK_ARGS`.

**Non-NPU loads.** Every non-NPU load calls `Os.unsetenv`. If the hooks cannot be armed, that only
disables them (and is logged). It never changes the backend.

**Reading the dumps:**
- When: after each completed NPU generation, before a new load, and after unload. Unload is included
  because a dump may only be flushed at teardown.
- What: the latest value in the documented sample formats, matched with a tolerant, case-insensitive
  regex (`TpuHooks` in `GenerationLogic.kt`):
  - `Average TPU tile time (us): 105` fills `GenerationStats.tpuTileTimeUs`.
  - `Average TPU Energy consumed per inference(uJ): 20.681` fills `GenerationStats.tpuEnergyUj`.
- Missing, unparseable or ≤ 0 values become null, which the UI shows as Unavailable.
- The latest observation is published as `InferenceEngine.tpuTelemetry: StateFlow<TpuTelemetry?>`.

**Caveat.** The dispatch library may read the environment variable only once per process, when it is
first loaded. A fresh process start may therefore be needed after the setting is toggled.

---

## Metric sources

| Value | Source | Unavailable when |
| :--- | :--- | :--- |
| `loadWallMs`, `wallTtftMs`, `wallTotalMs` | `WALL_CLOCK` (`SystemClock.elapsedRealtimeNanos`) | No token arrived, so TTFT is null. |
| `runtimeMarkDurationsSec` | `RUNTIME`: `BenchmarkInfo.markDurationsInSecond` (0.20.0) | Map is empty, or no BenchmarkInfo. Non-finite entries are dropped. |
| `tpuTileTimeUs`, `tpuEnergyUj` | Tensor dispatch telemetry-hook dumps (NPU only) | Hooks off, non-NPU, dump missing or unparseable. |
| `runtimeInitSec`, `runtimeTtftSec`, prefill/decode tokens and tok/s | `RUNTIME` (`Conversation.getBenchmarkInfo()`, requires `ExperimentalFlags.enableBenchmark` before init) | Benchmark disabled, the call threw, the turn was stopped, or the value is ≤ 0 or non-finite. Such values are stored as null, never as 0. |
| PSS | `ANDROID_API`: `Debug.getPss()` | Call throws. |
| Native heap | `ANDROID_API`: `Debug.getNativeHeapAllocatedSize()` | Call throws. |
| Available RAM, `lowMemory` | `ANDROID_API`: `ActivityManager.MemoryInfo` | No `ActivityManager`. |
| Thermal status | `ANDROID_API`: `PowerManager.currentThermalStatus`, mapped to NONE…SHUTDOWN | Call fails. |
| Thermal headroom | `ANDROID_API`: `PowerManager.getThermalHeadroom(10)` | Returns NaN (unsupported, or polled faster than about once per second). |
| Battery temperature | `ANDROID_API`: sticky `ACTION_BATTERY_CHANGED` `EXTRA_TEMPERATURE`/10 | Extra missing. |

---

## Compatibility rules (`DefaultCompatibilityChecker`)

**Blockers.** Any of these makes every backend INCOMPATIBLE:
- The device lacks `arm64-v8a`.
- `ModelInfo` model type is not `LLM`.
- The model has no text input modality.
- `minRuntimeVersion` is newer than the bundled `0.20.0`. The comparison is numeric and semantic,
  missing components count as 0, and pre-release suffixes are ignored.
- The model file is larger than 90% of total RAM.

**Warnings.** Each turns COMPATIBLE into COMPATIBLE_WITH_WARNINGS:
- The model file is larger than 60% of total RAM.
- `minRuntimeVersion` cannot be parsed.
- GPU: `libOpenCL.so` was not found.
- NPU: vendor `libedgetpu_litert.so` was not found.

**Per-backend rules:**
- A backend that is not listed is INCOMPATIBLE.
- NPU:
  - NPU brand is set and is not `GOOGLE_TENSOR`: INCOMPATIBLE.
  - No SoC name: UNKNOWN.
  - SoC name mismatch: INCOMPATIBLE, with both raw names.
  - Dispatch library missing from the APK: INCOMPATIBLE.

**Missing inspection.** The result is UNKNOWN, with the inspection error.

**Overall verdict.** The best per-backend verdict, in the order COMPATIBLE > WITH_WARNINGS > UNKNOWN > INCOMPATIBLE.

---

## NPU requirements (Google Tensor)
- **Device and build:**
  - minSdk 31 and `arm64-v8a` only. Native libraries must be extracted (`useLegacyPackaging = true`).
  - The manifest of `litert-npu-runtime-google-tensor` declares `uses-native-library` for
    `libedgetpu_util.so` and `libedgetpu_litert.so` with `required=false`. Those vendor libraries come
    from the Pixel system image.
- **AOT only:**
  - The Tensor NPU path needs a `.litertlm` that was compiled ahead of time for the specific SoC.
    `ModelInfo.socName(TEXT)` reports it, for example `Tensor_G5`.
  - Google's LiteRT-LM NPU page points to per-SoC builds from litert-community on Hugging Face (for
    example Gemma3-1B and Gemma-4-E2B for `Tensor_G5`).
  - The Tensor SDK lists `Tensor_G5` and `Tensor_G6` as targets.
  - A CPU/GPU model cannot run on the NPU, and an NPU model built for another SoC is reported as not
    supported.
- **SoC naming:**
  - On a Pixel 10, `Build.SOC_MODEL` is expected to identify Tensor G5, but the exact string has not
    been confirmed on a device.
  - EdgeDeck never hardcodes it. It compares normalized names and always shows the raw values.
  - The model side comes from `ModelInfo`, then the `LiteRtStamp` build stamp, then the filename (v0.2.0).
- **Backend:** `Backend.NPU(nativeLibraryDir = applicationInfo.nativeLibraryDir)`. LiteRT loads
  `libLiteRtDispatch_GoogleTensor.so` from there.

### Why LiteRT 2.4.0 with dispatch 2.4.0 (and the earlier 2.3.2 pin)
- **The ABI change.** LiteRT commit `f59b79337`, "Migrate the LiteRT Dispatch C ABI to versioned
  interface tables", first ships in LiteRT **v2.4.0**.
- **Binary evidence:**
  - `libLiteRt.so` 2.4.0 requires the dispatch library to export `LiteRtDispatchQueryInterface`, and
    rejects legacy dispatch libraries.
  - Dispatch 2.3.x exports only `LiteRtDispatchGetApi`.
  - Dispatch 2.4.0 exports `LiteRtDispatchQueryInterface`.
- **History.** litertlm 0.18.1 pinned LiteRT `ca21dc99`, which uses the 2.3.x dispatch headers. So an
  earlier build paired 0.18.1 with dispatch 2.3.2.
- **Current pairing.** With litertlm 0.20.0, LiteRT, litert-gpu and the Tensor dispatch are all on
  2.4.0, so runtime and dispatch speak the same versioned ABI.

### Official Tensor G5 bundle (header peek, no device)

`gemma-4-E2B-it_Google_Tensor_G5.litertlm`:

| Property | Value |
| :--- | :--- |
| Size | 3,206,299,658 bytes |
| sha256 | `72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191` |
| Container version | 1.8.0 |
| Model | gemma4-e2b |
| Sections | 15 |
| `llm_npu_executor_metadata` | Sets all four NPU flags to true |
| `prefill_decode` | Contains `DISPATCH_OP` and `Tensor_G5` |

EdgeDeck uses the bundle as-is and leaves the ExperimentalFlags NPU overrides null.

---

## Not verified
- **No on-device testing was done.** None of these has been run on a Pixel 10 (or any device): NPU,
  GPU or CPU initialization, the actual `Build.SOC_MODEL` string, whether the vendor libraries can be
  seen from the app process, or the `BenchmarkInfo` values.
- The 0.20.0 + LiteRT 2.4.0 + dispatch 2.4.0 pairing is supported by symbol and header evidence. It has
  not been proven at runtime.
- The TPU telemetry hooks are untested:
  - Whether the dispatch library honours `LITERT_VENDOR_HOOK_ARGS` set from inside the app process.
  - When the dumps are written.
  - The exact dump format. EdgeDeck parses the documented sample lines.
- **App telemetry: unverified until the Pixel 10 test.**
- Delta-chunk semantics come from the Kotlin layer, which passes each native message through without
  accumulating, together with upstream behaviour. The native side was not traced on a device.
- Whether `getBenchmarkInfo().initTimeInSecond` is populated on a conversation is unknown. EdgeDeck only
  shows it when it is positive.
- The vendor library and OpenCL checks are `File.exists()` on fixed paths. A device may keep them
  somewhere else, or SELinux may hide them. A "not found" result produces a warning, not a hard block,
  and the user can still try to initialize.

## Qualcomm Snapdragon NPU (v0.3.0)

One APK carries both NPU paths; the backend is still `Backend.NPU(nativeLibraryDir = applicationInfo.nativeLibraryDir)`
and LiteRT picks the dispatch library that matches the bundle.

| Piece | Version | Notes |
| :--- | :--- | :--- |
| `litert-npu-runtime-qualcomm` | 2.4.0 | `libLiteRtDispatch_Qualcomm.so` exports `LiteRtDispatchQueryInterface` (the versioned ABI `libLiteRt` 2.4.0 requires) and dlopens `libQnnHtp.so` / `libQnnSystem.so`; reads `ADSP_LIBRARY_PATH` |
| `com.qualcomm.qti:qnn-runtime` | 2.52.0 | = QAIRT 2.52.0.261104, the version LiteRT v2.4.0 pins in `third_party/qairt/workspace.bzl`. Bundled: `libQnnHtp.so`, `libQnnSystem.so`, `libQnnHtpPrepare.so`, `libQnnHtpV73/V75/V79/V81Stub.so` + `Skel.so` (DSP/GPU backends and other Hexagon versions excluded) |

* **SoC → Hexagon:** SM8850 (Snapdragon 8 Elite Gen 5, US Galaxy S26) V81 · SM8750 V79 · SM8650 V75 · SM8550 V73.
  "For Galaxy" variant suffixes (`SM8850-AC`) are treated as the base chip.
* **Available** on Snapdragon requires the Qualcomm dispatch, `libQnnHtp.so`, `libQnnSystem.so`, the device's
  Hexagon Stub/Skel in `nativeLibraryDir`, and `/vendor/lib64/libcdsprpc.so`; each missing piece is named.
* Before an NPU load on Snapdragon EdgeDeck sets `ADSP_LIBRARY_PATH="<nativeLibraryDir>;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp"`
  (logged; failure to set it is logged and never changes the backend). Tensor telemetry hooks are only set on Tensor.
* **Models:** LiteRT-LM NPU bundles are AOT-compiled per SoC. For the US S26 the published test model is
  `litert-community/Gemma3-1B-IT` → `Gemma3-1B-IT_q4_ekv1280_sm8850.litertlm`. LiteRT's on-device (JIT) compilation
  for Qualcomm applies to `CompiledModel`, not to LiteRT-LM LLM bundles.
* **Unverified:** everything above on a real S26 (SoC strings, `libcdsprpc` access, QNN loading from the app, NPU
  execution).

---

[← Back to README](../README.md)
