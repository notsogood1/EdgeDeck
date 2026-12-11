# How EdgeDeck works

[← Back to README](../README.md)

A plain-language tour of the current source after the v0.5.5 release. The current working-tree changes (including the local API draft and removal of the old Qualcomm/S26 runtime) have not been compiled or device-tested. File paths are relative to `EdgeDeck/` (the Gradle project). Lines marked **⚠ Not sure** are things reasoned from source or documentation but not confirmed on a phone.

Contents:
1. [The big picture](#1-the-big-picture)
2. [Modules and files](#2-modules-and-files)
3. [Getting a model: download, verify, store, inspect](#3-getting-a-model-download-verify-store-inspect)
4. [Loading a model: choosing CPU, GPU or NPU](#4-loading-a-model-choosing-cpu-gpu-or-npu)
5. [The NPU: Pixel 10 / Google Tensor G5 dispatch](#5-the-npu-pixel-10--google-tensor-g5-dispatch)
6. [A chat turn, from tap to text](#6-a-chat-turn-from-tap-to-text)
7. [Context window and KV cache](#7-context-window-and-kv-cache)
8. [Images, audio and Live mode](#8-images-audio-and-live-mode)
9. [Background work, idle unload and the crash log](#9-background-work-idle-unload-and-the-crash-log)
10. [Settings and where data lives](#10-settings-and-where-data-lives)
11. [Honest reporting: the backend ladder and metrics](#11-honest-reporting-the-backend-ladder-and-metrics)
12. [Build, test and release](#12-build-test-and-release)
13. [Open questions](#13-open-questions)

---

## 1. The big picture

EdgeDeck is an Android chat app that runs language models **on the phone**, using Google's **LiteRT-LM** runtime (version 0.20.0), which sits on **LiteRT** (2.4.1, the successor of TensorFlow Lite). EdgeDeck itself never does the maths of a model: it gets the model file onto the phone, tells LiteRT-LM how to run it (which processor, how much context), feeds it messages, and shows what comes back.

```
 You tap Send
    │
 Compose UI (app)  ──►  ViewModel (app)  ──►  InferenceEngine (inference)  ──►  LiteRT-LM (native .so)
    ▲                                                                              │
    └────────────── streamed text tokens, then stats ◄─────────────────────────────┘
```

A model is one `.litertlm` file: a container holding one or more TFLite models (the text decoder, maybe a vision encoder, audio encoder, embedders), the tokenizer and metadata. The runtime can run it on:

| Backend | What runs the model |
| :--- | :--- |
| **CPU** | the phone's ARM cores (always works, slowest) |
| **GPU** | the phone's GPU through OpenCL when the runtime and vendor library are available |
| **NPU** | Google's Tensor TPU on the Pixel 10 (Tensor G5) only; the model must be compiled *ahead of time* for that exact chip |

Three rules shape almost every design choice:

1. **Report only what was observed.** A number the app can't measure is shown as *Unavailable*, never as 0, and a backend is only called "initialized" when the runtime said so (see [section 11](#11-honest-reporting-the-backend-ladder-and-metrics)).
2. **No silent fallback.** If NPU fails, the app doesn't quietly switch to CPU. The one exception (encoders on NPU, [section 5](#5-the-npu-pixel-10--google-tensor-g5-dispatch)) keeps the main backend and is always shown.
3. **Local first.** No accounts, telemetry or analytics. Network use includes Hugging Face browsing/downloads and GitHub release checks (on request or at launch if you opted in). An experimental OpenAI-compatible API server accepts prompts only while you manually start it; it uses local plain HTTP and is not integrated with Tailscale Funnel. A download you start can continue in the background.

---

## 2. Modules and files

The Gradle project has four modules. Dependencies point one way: `app → inference, data → domain`. **domain** knows nothing about Android or LiteRT, so most rules can be unit-tested on the build machine.

### `domain/` — plain Kotlin rules and data types (no Android)

| File | What it holds |
| :--- | :--- |
| `Models.kt` | `ModelEntry` (a model in your library) and `ModelInspection` (what was read from the file: backends, NPU target SoC, modalities, KV-cache type/lengths, NPU-compiled sections, web-build flag). Also `WebBuild` facts |
| `Chat.kt` | `Conversation`, `ChatMessage`, `GenerationParams` (temperature 0.8, top-K 40, top-P 0.95 by default), `GenerationStats` |
| `Inference.kt` | `InferenceEngine` interface and `EngineState` (Idle / Loading / Ready / Failed), `GenerationEvent` (Token / Completed / Stopped / Error), `EncoderFallback` |
| `Settings.kt`, `ModelSettings.kt` | App settings and per-model overrides, plus the rule that merges them |
| `Backend.kt`, `BackendStatusRules.kt` | The evidence ladder (Available → Supported → Initialized → Inference active → Telemetry confirmed) |
| `DefaultCompatibilityChecker.kt`, `Compatibility.kt` | "Will this model work on this phone, per backend?", with reasons |
| `ContextLimits.kt` | What context window to request per model and backend |
| `SocCatalog.kt` | Identifying the supported Pixel 10 / Tensor G5 NPU target; other SoC names stay raw metadata |
| `HuggingFace.kt` | Hugging Face data types, download progress states, file-name hints |
| `Repositories.kt` | Interfaces for storage (library, conversations, settings, perf log) |
| `AttachmentRules.kt`, `Attachments.kt`, `WavFormat.kt` | What a message may carry (JPEG/PNG/WebP images, WAV audio) |
| `Updates.kt`, `Versions.kt`, `Metric.kt` | Update-check rules, version comparison, "measured vs unavailable" numbers |

### `data/` — storage and network (Android, no LiteRT)

| Folder | What it does |
| :--- | :--- |
| `store/` | One JSON file per DataStore in `filesDir/datastore/` (`library.json`, `conversations.json`, `settings.json`, `session.json`, `performance_log.json`) |
| `library/` | `ModelImporter` (copy + hash + inspect), `ModelFileStore` (`filesDir/models/<id>.litertlm`), `DataStoreModelLibraryRepository` (library metadata, recovery after a crash) |
| `hf/` | Hugging Face API client, `HfFileDownloader` (resumable, verified download), `HfDownloadManager` (one download at a time, auto-retry) |
| `attachments/` | Saves chat images (re-encoded JPEG) and audio (WAV) to `filesDir/attachments/`, cleans up unused ones |
| `update/` | GitHub Releases check (check only; it never installs anything) |
| `repository/`, `modelsettings/` | DataStore-backed repositories |

### `inference/` — everything that touches LiteRT-LM

| File | What it does |
| :--- | :--- |
| `LiteRtInferenceEngine.kt` | The only class that calls LiteRT-LM: creates the `Engine`, creates/reuses `Conversation`s, streams tokens, stops, unloads, computes backend status |
| `GenerationLogic.kt` | Pure helpers the engine uses (testable without the native library): turning chat history into runtime messages, deciding whether a native conversation can be reused, encoder planning, token accumulation, stats mapping, Tensor telemetry hooks |
| `LiteRtModelInspector.kt` | Reads a model with LiteRT-LM `ModelInfo` plus EdgeDeck's own file reader |
| `LiteRtLmBundleReader.kt` | A small hand-written reader for the `.litertlm` container and its TFLite flatbuffers: section list, `LiteRtStamp` (target SoC), KV-cache tensor types and lengths, which sections contain `DISPATCH_OP` (NPU-compiled) |
| `DispatchLibraryDir.kt` | Exposes the bundled Google Tensor NPU dispatch to LiteRT on its supported target ([section 5](#5-the-npu-pixel-10--google-tensor-g5-dispatch)) |
| `NpuDiagnostics.kt` | NPU retry order and the copyable diagnostics report |
| `AndroidDeviceProbe.kt` | Reads device facts: SoC, RAM, ABIs, which vendor libraries exist |
| `RuntimeInfo.kt` | Version numbers and library names in one place |

### `app/` — the Android app (UI, ViewModels, services)

| Folder | What it does |
| :--- | :--- |
| `EdgeDeckApp.kt`, `MainActivity.kt` | App start: crash handler, Koin dependency injection, library recovery, background-work wiring, app-wide dialogs |
| `ui/` | Navigation (`EdgeDeckNavHost.kt`: Home, Library, Chat, Performance, Settings tabs, plus full-screen Live), theme ("carbon" monochrome), shared components (backend ladder, notices, diagnostics block) |
| `feature/home` | Load/unload, compatibility, engine status |
| `feature/library` (+ `hf/`) | Your models, file import, the Hugging Face browser |
| `feature/chat` | Chat screen, `ChatViewModel` (sending, stopping, attachments, model switcher) |
| `feature/live` | Live mode: mic, voice detection, camera frames, spoken replies |
| `feature/performance`, `settings`, `update`, `intro` | The other screens |
| `server/` | Experimental OpenAI-compatible API controller, hashed bearer-key verifier and manually started foreground service |
| `session/SessionController.kt` | App-wide owner of "which model is loaded on which backend" |
| `work/` | Background work: `ImportManager`, `GenerationHost`, `BackgroundWork`, `WorkService` (foreground service), `IdleUnloader` |
| `crash/` | `CrashLog` and its dialog |

**Dependency injection:** objects are wired with **Koin** modules (`dataModule`, `inferenceModule`, `appModule`, `workModule`, …) listed in `EdgeDeckApp.kt`. *Why:* it keeps classes constructor-injected so tests can pass fakes, without the code generation of Dagger/Hilt.

---

## 3. Getting a model: download, verify, store, inspect

There are two ways in, and both end in the same import pipeline.

**A. Import a file you already have** (Library → Import file):
1. Android's file picker returns a `content://` URI. `ImportManager` (app scope, so it survives leaving the screen) calls `ModelImporter.import(uri)`.
2. `ModelImporter` checks the name ends in `.litertlm` and that there's room (file size plus 64 MiB headroom).
3. It **stream-copies** to `filesDir/models/<id>.litertlm.part` while computing **SHA-256**, reporting progress.
4. It renames the file to `<id>.litertlm`, checks the size, and **rejects duplicates** by hash.
5. It **inspects** the file (below). An inspection failure is recorded on the entry rather than blocking the import.
6. It saves the metadata in `library.json`. If anything fails or is cancelled, partial files are deleted.

**B. Download from Hugging Face** (Library → Hugging Face tab):
1. `HuggingFaceClient` searches and lists repository files, including each file's **SHA-256 and size from the LFS pointer**. A file with no published hash is refused, because it couldn't be verified.
2. `HfFileDownloader` writes to a `.part` file and keeps a record (`HfDownloadRecords`) so it can **resume**. On resume it re-hashes the bytes already on disk and sends `Range: bytes=N-`. A `206` response appends; a `200` means the server ignored the range, so it restarts from zero.
3. After the last byte it compares the SHA-256 with Hugging Face's. A mismatch deletes the file, because those bytes can never verify.
4. The verified file is handed to the same import pipeline (`importDownloaded`): moved into place, re-hashed, inspected, saved.
5. `HfDownloadManager` runs one download at a time in an app-wide scope. A dropped connection resumes by itself after 5, 15, 30, 60 and 120 s, then gives up with the partial file kept.

**Why hash everything:** the app promises it never pretends a model is something it isn't. Hashing proves the file on the phone is byte-for-byte the published one.

**Inspection** (`LiteRtModelInspector` + `LiteRtLmBundleReader`):
* **LiteRT-LM `ModelInfo`** gives the model type, supported backends, maximum context, whether the context is dynamic, input modalities and default sampling values.
* **EdgeDeck's own reader** fills in what `ModelInfo` doesn't say:
    * **Target NPU SoC.** Resolved in order: `ModelInfo` → the `LiteRtStamp` build stamp inside the file → an explicit Google Tensor file-name hint (marked as a guess).
    * **Section types**, as evidence for vision/audio support.
    * **KV-cache element type and lengths**, from the `kv_cache_k_*` / `kv_cache_v_*` inputs of the decoder's signatures.
    * **Which sections are NPU-compiled**, i.e. contain the `DISPATCH_OP` custom op.
    * **Whether it's a web (GPU Artisan) build.**
* Models imported by older versions are re-inspected once at app start when a newer field is missing (`EdgeDeckApp.kt`).

---

## 4. Loading a model: choosing CPU, GPU or NPU

1. You pick a backend (Home, Library or the chat model switcher). `SessionController.loadModel(modelId, backend)` runs on an app-wide scope behind a mutex, so leaving the screen can't cancel a half-finished native init, and two loads can't overlap.
2. **Which backend:** an explicit choice wins, then the backend remembered for that model (saved only after a successful load), then *Settings → Preferred backend*.
3. **Settings used:** global settings with per-model overrides on top (`effectiveSettings` in `ModelSettings.kt`).
4. `LiteRtInferenceEngine.load()` closes any previous engine, plans the encoders (`EncoderPlanner`) and builds an `EngineConfig`:
    * `backend`: `Backend.CPU(threads)`, `Backend.GPU()` or (on the supported Pixel 10 target) `Backend.NPU(nativeLibraryDir = <Tensor dispatch folder>)`.
    * `visionBackend` / `audioBackend`: only if the model has those encoders. The defaults are vision GPU and audio CPU, as in the LiteRT-LM docs. The audio encoder is never put on the GPU (v0.5.4, #14: LiteRT-LM failed to build it there when a conversation started).
    * `maxNumTokens` and `activationDataType`: **CPU/GPU only.** On NPU both are left unset so the compiled model's own values are used.
    * `cacheDir`: lets LiteRT cache compiled GPU programs between loads.
5. `Engine(config).initialize()` is the moment of truth. Success → `EngineState.Ready`; an exception → `EngineState.Failed` with the runtime's message. **The engine never switches the main backend.**
6. Before anything else, a **compatibility check** (`DefaultCompatibilityChecker`) warns or blocks per backend. Examples: the model file is over 90% of RAM; it needs a newer runtime; it's an NPU model for a different chip; it's a web build.

**Why no automatic fallback:** if NPU failed and the app quietly used CPU, you'd think you were testing the NPU when you weren't. The app is a test bench as much as a chat app.

---

## 5. The NPU: Pixel 10 / Google Tensor G5 dispatch

An NPU cannot run a normal model file. The model must be compiled ahead of time (AOT) for the exact target. Inside
the file, the compiled parts appear as `DISPATCH_OP` operations that call a vendor dispatch library:

```text
LiteRT-LM ─► libLiteRt.so ─► libLiteRtDispatch_GoogleTensor.so ─► Pixel vendor TPU libraries ─► Tensor G5 TPU
```

The current source bundles only `litert-npu-runtime-google-tensor` 2.4.1. Its Pixel vendor libraries are optional
native libraries declared in the manifest; they are supplied by the phone's system image. The current supported NPU
target is Pixel 10 / Google Tensor G5. Other devices and non-G5 NPU model targets are reported incompatible; CPU or
GPU availability is evaluated separately.

**Why the dispatch directory exists:** older releases bundled multiple NPU dispatch libraries in one APK, and the
Pixel 10 NPU load failure (#1) showed the wrong library could be selected. Current source creates
`filesDir/litert_dispatch/google_tensor/` with symlinks to only the Google Tensor dispatch and compiler plugin before
an NPU load. Native libraries are extracted with `useLegacyPackaging = true`, so those symlink targets remain in the
app's native-library directory. LiteRT keeps the first dispatch library it loads for the process lifetime.

⚠ **Not verified:** the current source edits have not been built, and Tensor NPU execution is still not confirmed on a
physical Pixel 10. The symlink scan follows LiteRT's documented implementation reasoning, but must be checked on-device.

**If an NPU load fails**, the engine retries with the text decoder still on the NPU: vision GPU + audio CPU, then text
only (`NpuLoadLadder`). A successful retry carries an `EncoderFallback`, shown as a dialog after the load, on Home,
in Backend status and in the chat. The image and mic buttons are disabled if it fell back to text only. If everything
fails, the error offers **Copy NPU diagnostics**: Tensor vendor libraries found or loadable, the dispatch folder, the
library LiteRT actually loaded, and the app's native log for the load.

**Which NPU models exist:** only AOT files compiled for Google Tensor G5 are supported. A file compiled for another
chip cannot run on this NPU. The imported model metadata and target SoC are inspected; a filename hint is not treated
as proof.

---

## 6. A chat turn, from tap to text

1. **UI:** `ChatScreen` → `ChatViewModel.send(text)`. It checks the turn is allowed (`sendBlock` in `ChatLogic.kt`: a model is Ready, nothing is generating, attachments are supported).
2. **Persist the question:** a USER message (with attachments) is saved to `conversations.json` first, so it isn't lost if the app dies.
3. **Run in the app scope:** the generation runs in `GenerationHost`'s application-wide scope (not the screen's), so it finishes even if you leave the chat or the app ([section 9](#9-background-work-idle-unload-and-the-crash-log)).
4. **Engine:** `LiteRtInferenceEngine.generate(conversation)`:
    * `ChatHistoryMapper` splits the stored conversation into **prior turns** and the **new user turn**, and refuses attachments the loaded engine has no encoder for (rather than dropping them).
    * **Reuse or rebuild the native conversation** (`ConversationPlanner.canReuse`). The runtime's `Conversation` keeps the KV cache of everything said so far. It's reused only if the chat, sampling settings, system prompt and engine are the same **and** the history it holds equals what the app wants. Otherwise it's closed and a new one is created with `initialMessages = prior turns`, which makes the runtime **re-read (prefill)** the whole history. Switching chats or models costs exactly that.
    * `SamplerConfig` (top-K, top-P, temperature, seed) and `maxOutputToken` come from the conversation's parameters.
    * `conversation.sendMessageAsync(...)` starts generation. The runtime calls back `onMessage` per step, then `onDone` or `onError`. Callbacks are pushed into a channel and turned into `GenerationEvent.Token(delta)` for the UI. `ChunkAccumulator` assumes each callback carries only new text.
5. **Streaming to the screen:** `ChatViewModel` appends deltas to a live "streaming" bubble. When done, it saves the MODEL message with stats and a performance record.
6. **Stop:** `engine.stop()` asks the runtime to cancel (`cancelProcess`). If no Stopped/Done arrives within 5 s, the coroutine is cancelled and the native conversation discarded, because its state is then unknown.
7. **Stats:** time to first token is measured by the app (wall clock). Prefill/decode speeds come from LiteRT-LM's `BenchmarkInfo`, only when *Runtime benchmark telemetry* is on. Anything missing is *Unavailable*.

⚠ **Not sure:**
* **Sampler on NPU:** EdgeDeck always passes a `SamplerConfig`, NPU included. Google's Gallery app passes none on NPU, letting the model's built-in sampler decide. Whether that matters for NPU output is unverified.
* **Chunk format:** the "delta" assumption comes from reading LiteRT-LM 0.20.0's bytecode.

---

## 7. Context window and KV cache

* **Context window** = how many tokens (prompt + all previous turns + the reply) the engine can hold. It's `EngineConfig.maxNumTokens`.
* **KV cache** = the runtime's memory of everything processed so far, so it doesn't re-read the whole chat for every new token. It's sized by the context window. Its number type (e.g. INT8) is **fixed when the model is converted**; LiteRT-LM 0.20.0 has no setting to change it (issue #2). The Library shows it per model.
* **Who decides the size** (`ContextLimits.kt`):
    * **NPU:** nothing is passed. NPU files are compiled for fixed sizes (the official Gemma 4 E2B Tensor file has 640/1024/1536/4096), and the runtime picks among them.
    * **CPU/GPU, fixed-KV file:** your setting is clamped to the largest KV length in the file.
    * **CPU/GPU, dynamic-context file:** up to the model's trained context, with a RAM warning above 32K.
    * Settings offers up to 128K and hides the option while the preferred backend is NPU.
* **When a chat outgrows the window:** EdgeDeck doesn't trim old messages. It sends the full history. ⚠ **Not sure** what LiteRT-LM 0.20.0 does then (most likely an error from the runtime, shown in the chat); not tested.

---

## 8. Images, audio and Live mode

**Attachments in chat:**
* **Getting media in:** images come from the photo picker or camera. `AndroidAttachmentStore` decodes them (applying EXIF rotation), downscales and re-encodes them as JPEG. Audio comes from the mic: `PcmRecorder` records 16 kHz mono PCM, saved as WAV. Files live in `filesDir/attachments/` and are deleted when no conversation refers to them.
* **What gets enabled:** the vision encoder is only enabled at load if the model has one (`EncoderPlanner`), and the same for audio. `maxNumImages` (Settings, 1–8) limits images per turn.
* **How media reaches the model:** a user turn is sent as `Contents` with the text part first, then images, then audio (`UserContentPlan`). LiteRT-LM runs the encoders and feeds the results to the decoder.
* **When buttons appear:** the photo, camera and mic buttons show only if the loaded model accepts that input. They're disabled after an NPU text-only fallback.

**Live mode** (`feature/live/`, full screen from a chat):
1. **Listening:** the mic streams 16 kHz PCM into `EnergyVad`, a deliberately simple voice detector. It measures loudness per 20 ms frame against an adaptive noise floor: 150 ms of sound starts an utterance, 800 ms of quiet ends it, with a 15 s cap. *Why simple:* it's predictable and fully unit-tested. It isn't a speech classifier, so loud noise also counts.
2. **Sending:** at the end of an utterance, `LiveController` saves the audio as WAV and, if the camera is on and the model has vision, the newest camera frame as JPEG. It stores a USER message (empty text plus those attachments) and calls the same `engine.generate` as chat.
3. **Speaking:** reply tokens go through `SentenceSplitter` into Android **TextToSpeech** sentence by sentence, so it starts speaking before the reply is finished. Only a voice that reports it works offline is used (v0.5.5); without one, replies are text only, so reply text never goes to an online TTS service.
4. **Barge-in:** speaking while it answers stops the speech and the generation, and your speech becomes the next turn. While it talks, the detector's threshold is raised to resist speaker echo.
5. **Without audio support:** a model with vision but no audio uses a camera + typed question mode.
6. **Leaving:** leaving the screen or going to the background stops the mic, speech and generation.

⚠ **Not sure:** Live mode and media inputs haven't been tested on a phone. EdgeDeck relies on the TTS engine's own `isNetworkConnectionRequired` report for each voice.

---

## 9. Background work, idle unload and the crash log

**Keeping work alive** (v0.5.0, `app/work/`):
* **Work that must survive leaving the app:** HF downloads, file imports (`ImportManager`) and a chat reply (`GenerationHost`) all run in application-wide coroutine scopes, so closing a screen doesn't cancel them.
* **`BackgroundWork`** merges them into one list of active items.
* **`WorkService`:** when the list becomes non-empty (while the app is visible), `EdgeDeckApp` starts this **foreground service**. It shows a progress notification with **Cancel** (downloads keep their partial file) and holds a partial wake lock (screen off), plus a Wi-Fi lock while downloading. It stops itself as soon as nothing is active. Service types: `dataSync` for downloads/imports, `specialUse` ("on-device LLM inference") for a reply.
* **Why a foreground service:** Android freezes or kills background apps. A visible notification is the sanctioned way to keep working. WorkManager was avoided because v0.2.1 removed its components while slimming the manifest after a Play Protect warning.
* **Limits:** Android 15+ caps `dataSync` at about 6 h a day (`onTimeout` pauses the download). If Android kills the app anyway, a download can be resumed; an import or reply must be restarted.

**Idle unload** (issue #4): leaving the app **never** unloads the model by default. `IdleUnloader` only acts if you choose a time under *Settings → Unload model in the background*, and only counts down once no work is running and the API server is not starting or serving.

**Crash log** (`app/crash/CrashLog.kt`):
* **Java/Kotlin crashes:** a default uncaught-exception handler writes the stack trace to `filesDir/crash_reports/` before the process dies.
* **Native crashes, ANRs and in-use kills:** on the next start, Android's `ApplicationExitInfo` records are read. Native crashes include the readable strings of the tombstone. ANRs include the trace. Low-memory and signal kills are only reported if EdgeDeck was in use, because Android routinely kills idle background apps.
* **Showing them:** unseen reports appear in a dialog with **Copy** on the next start, and in *Settings → About → Crash log*. They never leave the phone unless you copy them.
* This log found the v0.5.0 chat crash (#12): the saved reply and its live placeholder briefly shared a list key.

---

## 10. Settings and where data lives

**Settings** (`domain/Settings.kt`, screen `feature/settings/SettingsScreen.kt`). Each maps to a real runtime option or app behaviour:

| Setting | Effect |
| :--- | :--- |
| Preferred backend | Used when a load doesn't name one |
| CPU threads | `Backend.CPU(threads)` |
| Context window | `maxNumTokens`, CPU/GPU only ([section 7](#7-context-window-and-kv-cache)) |
| Activation precision | `activationDataType`, CPU/GPU only (not KV quantization) |
| Unload model in the background | Opt-in idle unload (default Never) |
| Runtime cache directory | `EngineConfig.cacheDir` |
| Runtime benchmark telemetry | `ExperimentalFlags.enableBenchmark`, needed for runtime speed numbers |
| Native log severity | `Engine.setNativeMinLogSeverity` |
| Tensor TPU telemetry hooks | Sets `LITERT_VENDOR_HOOK_ARGS` before NPU loads so the Tensor dispatch dumps TPU time/energy. ⚠ Documented by Google for command-line tools; unverified in-app |
| OpenAI-compatible API server | Generates a bearer key and manually starts/stops a foreground service; local plain HTTP on port 8765, no Funnel integration |
| Vision / audio backend, max images | Encoder settings for multimodal models |
| Default generation params and system prompt | New chats (per-model overrides possible) |

Most engine settings apply at the **next load** (the screen says so).

The optional API server exposes `/v1/models` and `/v1/chat/completions` for the currently loaded model. It accepts text-only chat messages, supports SSE streaming, and requires `Authorization: Bearer <key>`. It binds to `0.0.0.0:8765` over plain HTTP, so the key and prompts are not encrypted on any reachable network. LAN/VPN reachability is unverified. Tailscale Funnel is not integrated; Android/Funnel feasibility remains unresolved. API calls are not stored as app chats or performance-history records. The feature is an uncompiled, untested source draft; see [API server](API_SERVER.md).

**Where things live** (all app-private, deleted on uninstall):

| Data | Location |
| :--- | :--- |
| Models | `filesDir/models/<id>.litertlm` |
| Metadata, chats, settings, perf log | `filesDir/datastore/*.json` (DataStore with kotlinx.serialization; a corrupt file is replaced with defaults) |
| Attachments | `filesDir/attachments/` |
| Crash reports | `filesDir/crash_reports/` |
| API key verifier | Private app preferences (`openai_api_auth`); only a SHA-256 verifier is stored |
| NPU dispatch symlinks | `filesDir/litert_dispatch/google_tensor/` |

---

## 11. Honest reporting: the backend ladder and metrics

Each backend gets a five-step ladder (`BackendStatusRules.kt`). A step is only *Yes* with concrete evidence:

1. **Available** — CPU: an arm64 phone. GPU: `libOpenCL.so` found. NPU: the right SoC, the dispatch library in the APK and the vendor driver present (each missing piece named).
2. **Supported** — `ModelInfo` lists the backend; for NPU the model's target SoC matches this phone.
3. **Initialized** — `Engine.initialize()` returned with this backend.
4. **Inference active** — a generation on it streamed at least one token.
5. **Telemetry confirmed** — the runtime returned benchmark numbers for a completed generation on it. For NPU this still isn't proof that every operation ran on the TPU: LiteRT-LM doesn't report per-operation placement, and the app says so.

Numbers are a `Metric`: either **Measured** (with its source: wall clock or runtime) or **Unavailable** (with the reason). Zero is never used as a stand-in.

---

## 12. Build, test and release

**Toolchain** (exact versions in [Versions](VERSIONS.md)): Gradle 9.9.3, Android Gradle Plugin 9.5.3, Kotlin 2.4.21, JDK 21, compileSdk 37.2, targetSdk 37, minSdk 31 (LiteRT's NPU path needs API 31+), arm64-v8a only.

**Building on the Raspberry Pi** (an ARM64 Linux machine):
* **aapt2:** Google doesn't publish aapt2 (the Android resource compiler) for ARM64 Linux, so it was built from AOSP source and plugged in with `android.aapt2FromMavenOverride` ([aapt2 on ARM64](AAPT2_ARM64.md)).
* **Gradle memory:** limited to one worker and 1.28 GB heap (`gradle.properties`), because the Pi rebooted under load (it's overclocked).
* **How builds are run:** detached in a `tmux` session with `nice -n 10 taskset -c 0,1`, so a dropped terminal doesn't kill them:
  ```
  ./gradlew assembleRelease :domain:test testDebugUnitTest --continue --no-parallel
  ```
  A clean build takes about 8–15 minutes.

**Key build settings** (`app/build.gradle.kts`):
* **No minification:** LiteRT/LiteRT-LM use JNI and reflection, so classes must stay intact.
* **`useLegacyPackaging = true`:** native libraries are extracted to disk (needed for the dispatch folder scan).
* **LiteRT version:** LiteRT is pinned at 2.4.1, although LiteRT-LM 0.20.0 declares 2.4.0. This was checked: the 183-entry runtime function table LiteRT-LM calls is identical in both, and the Tensor dispatch AAR is byte-identical.

**Versioning:**
* `versionName` is `MAJOR.MINOR.PATCH` and `versionCode` goes up by one each release, both in `app/build.gradle.kts`.
* Keaton asked for **small patch releases** (v0.5.1, v0.5.2, …), one fix or feature each.
* Git tags are `vX.Y.Z`.

**Signing:**
* Releases are signed with one release key kept **outside git** (`~/.edgedeck-signing/`). Gradle reads its path from `edgedeck.signing.properties` in `~/.gradle/gradle.properties`.
* Certificate SHA-256: `ec36495d…7d483`.
* *Why one key forever:* Android only installs an update over an existing app if it's signed with the same key. Losing it would force an uninstall, losing data.
* Debug builds use `com.edgedeck.app.debug` and the debug key.

**Tests:**
* JVM unit tests cover domain rules, the bundle reader (with small fixture files built by `tools/make_*_fixture.py`), ViewModels with fakes, and pure engine logic. The v0.5.5 test report is historical; current API-server and Tensor-only changes have not been compiled or tested.
* Some tests read the real 3.2 GB official model if it's on the build machine, and skip otherwise.
* LiteRT-LM classes are Java 25 bytecode and won't load on the JDK 21 test JVM, so logic that would touch them is kept in pure functions.
* There are **no on-device (instrumented) tests**: everything about real phones is in [Known limitations](KNOWN_LIMITATIONS.md) and issue #9.

**Release checklist** (what each release so far did):
1. Bump `versionCode`/`versionName`.
2. Build and run the tests in tmux.
3. Check the APK: `aapt2 dump badging` (package, version) and `apksigner verify --print-certs` (same certificate).
4. Write `docs/RELEASE_NOTES_vX.Y.Z.md` (LiteRT-LM-style layout with emoji headings and an assets table with SHA-256), and update the README "What's new", `VERSIONS.md`, `KNOWN_LIMITATIONS.md` and `TEST_RESULTS.md`.
5. Scan the staged files for secrets and personal paths, then commit as **Keaton, with no AI co-author lines**.
6. Push `main`, create an annotated tag and push it.
7. `gh release create vX.Y.Z EdgeDeck-vX.Y.Z.apk LICENSE THIRD_PARTY_NOTICES.md --latest`.
8. Download the APK back from GitHub and compare its SHA-256.
9. Update the related GitHub issues.

**In-app updates are check-only:** v0.2.0's self-installer was flagged by Play Protect, so since v0.2.1 the app only checks GitHub Releases and opens the release page.

**Licence:** EdgeDeck's code is MPL-2.0. Bundled libraries keep their own licences ([third-party notices](../THIRD_PARTY_NOTICES.md)).

---

## 13. Open questions

Things this guide can't state as fact yet:

| Topic | Status |
| :--- | :--- |
| Tensor G5 NPU with the official Gemma 4 E2B file | Root cause of the earlier failure found and fixed in v0.4.4; success **not confirmed on a phone** (#1) |
| OpenAI-compatible API server | Draft in current source, not compiled or device-tested; only local plain HTTP is implemented |
| Android Tailscale Funnel | No verified direct Android Funnel path; API integration is not implemented. Research notes are in [API server](API_SERVER.md) |
| Sampler config on NPU | EdgeDeck passes one; Google's Gallery passes none. Effect unknown |
| Chat longer than the context window | No trimming in EdgeDeck; runtime behaviour untested |
| Tensor telemetry hooks in an app | Unverified (documented by Google for command-line use) |
| Web GPU Artisan builds (e.g. `gemma-4-E4B-it-gpu`) | Gave garbled output on a Pixel 10; *why* LiteRT-LM's GPU_ARTISAN path fails there is not visible from outside (#13) |
| Background service on Android 17, Play Protect reaction to the new permissions | Untested |
| Live mode, image/audio input | Not tested on a phone |
| Converting non-Google models | Vision (LFM2-VL) is possible with the notebook in `tools/notebooks`; vision + audio isn't with today's tools ([Converting your own model](CUSTOM_MODELS.md)) |

[← Back to README](../README.md)
