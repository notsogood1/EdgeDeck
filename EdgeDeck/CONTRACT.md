# EdgeDeck implementation contract (for all contributors)

Read this and `domain/src/main/kotlin/com/edgedeck/domain/*.kt` before writing code.
The domain interfaces are the contract; do not change them without the integrator's OK
(if you truly need a change, keep it additive and say so in your report).

## Hard rules (from the product brief)
- Kotlin, Jetpack Compose, Material 3, Coroutines/Flow, DataStore (no Room). Koin for DI.
- Inference only via Google AI Edge LiteRT-LM `com.google.ai.edge.litertlm:litertlm-android:0.20.0` (+ `com.google.ai.edge.litert:litert`/`litert-gpu` 2.4.0)
  (+ `com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.0` for the Tensor NPU dispatch lib).
  No llama.cpp, GGUF, ONNX, Ollama, cloud APIs, network calls, analytics or telemetry. Local-first.
- Never fake: no placeholder responses, no demo/sample numbers, no bundled or fabricated model files.
  Unmeasurable values are `Metric.Unavailable(reason)` and render as "Unavailable", never 0.
- Backend honesty: available vs supported vs initialized vs telemetry-confirmed (see `BackendStatus`).
  Never silently fall back from NPU (or GPU) to another backend. A failed init surfaces as
  `EngineState.Failed`; the user chooses another backend explicitly.
- Design: monochrome matte carbon fiber. Only black, charcoal, grays, white. No accent colors,
  no glow, no gradients-as-glow, no colored status chips (use text/weight/outline/icons instead).
- Settings expose only options that map to a real LiteRT-LM 0.20.0 runtime option.
- minSdk 31, target/compile 37, arm64-v8a only. Target device Pixel 10 (Tensor G5).

## Modules & packages
- `:domain` (pure Kotlin/JVM) `com.edgedeck.domain` — models, interfaces, pure logic
  (`CompatibilityChecker` impl lives here as `com.edgedeck.domain.DefaultCompatibilityChecker`).
- `:data` (Android lib) `com.edgedeck.data` — DataStore persistence, SAF import.
  Exposes Koin module `com.edgedeck.data.di.dataModule` binding (single):
  `ModelLibraryRepository`, `ConversationRepository`, `SettingsRepository`,
  `SessionStateRepository`, `PerformanceLogRepository`. It may `get<ModelInspector>()`.
- `:inference` (Android lib) `com.edgedeck.inference` — LiteRT-LM wrapper.
  Exposes Koin module `com.edgedeck.inference.di.inferenceModule` binding (single):
  `InferenceEngine`, `ModelInspector`, `DeviceProbe`, `CompatibilityChecker`.
  `:inference` must not depend on `:data`.
- `:app` `com.edgedeck.app` — UI only (screens, ViewModels, theme, navigation, Koin start).

## App-layer shared API (owned by UI agent "shell")
- `com.edgedeck.app.EdgeDeckApp` (Application; startKoin with dataModule, inferenceModule,
  `appModule`, `libraryChatModule`), `com.edgedeck.app.MainActivity`.
- `com.edgedeck.app.session.SessionController` (Koin single):
  ```kotlin
  class SessionController(engine: InferenceEngine, library: ModelLibraryRepository,
      settings: SettingsRepository, session: SessionStateRepository,
      perfLog: PerformanceLogRepository) {
      val engineState: StateFlow<EngineState>          // = engine.state
      val backendStatus: StateFlow<List<BackendStatus>> // = engine.backendStatus
      val activeModel: Flow<ModelEntry?>
      /** backend null => settings.preferredBackend. Records LOAD / LOAD_FAILED in perfLog. Never retries another backend. */
      suspend fun loadModel(modelId: String, backend: BackendKind? = null): EngineState
      suspend fun unload()
  }
  ```
- Theme: `com.edgedeck.app.ui.theme.EdgeDeckTheme { }`, palette object `com.edgedeck.app.ui.theme.Carbon`
  (Black, Charcoal, Graphite, Gray, LightGray, White...), `Modifier.carbonFiber()` matte weave background.
- Shared components `com.edgedeck.app.ui.components`:
  - `@Composable fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`
  - `@Composable fun MetricRow(label: String, metric: Metric<*>, format: (Any) -> String = { it.toString() }, modifier: Modifier = Modifier)`
    renders value + source tag (RUNTIME / WALL CLOCK / ANDROID API) or "Unavailable" + reason.
  - `@Composable fun EvidenceRow(label: String, evidence: Evidence, modifier: Modifier = Modifier)`
  - `@Composable fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null)`
  - `@Composable fun EdgeDeckTopBar(title: String, actions: @Composable RowScope.() -> Unit = {}, navigationIcon: @Composable () -> Unit = {})`
- Navigation (owned by shell): bottom bar Home / Library / Chat / Performance / Settings.
  Routes: `home`, `library`, `chat` (latest/new), `chat/{conversationId}`, `performance`, `settings`.
- UI agent "library-chat" provides, in `com.edgedeck.app.feature.library` / `.feature.chat`:
  - `@Composable fun LibraryScreen(onOpenChat: (conversationId: String) -> Unit)`
  - `@Composable fun ChatScreen(conversationId: String?, onConversationChange: (String) -> Unit)`
  - Koin module `com.edgedeck.app.feature.LibraryChatModule.kt` -> `val libraryChatModule`
    (its ViewModels via `viewModelOf`). ChatViewModel records GENERATION records in perfLog.
- Shell provides Home, Performance, Settings in `com.edgedeck.app.feature.{home,performance,settings}`
  and `val appModule` in `com.edgedeck.app.di.AppModule.kt`.

## Build/verification
- DO NOT run Gradle (4 GB Raspberry Pi; the integrator builds centrally). Write code carefully;
  verify LiteRT-LM API usage against the real jar (javap) rather than memory.
- LiteRT-LM 0.20.0 classes are unpacked at
  toolchain/ref/litertlm20/cls (unpacked classes.jar of litertlm-android, not committed)
  (`javap -cp <that dir> com.google.ai.edge.litertlm.Engine` etc.).
- Unit tests: JUnit4 + kotlinx-coroutines-test, under each module's `src/test/kotlin`. Test pure
  logic and repository behavior with fakes; no Robolectric.
- Versions are pinned in `gradle/libs.versions.toml`; add libraries only if essential and report them.
