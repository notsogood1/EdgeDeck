package com.edgedeck.app.feature.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.widget.Toast
import com.edgedeck.domain.usesTunableContextAndPrecision
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.feature.update.UpdatesSection
import com.edgedeck.app.server.ApiServerState
import com.edgedeck.app.server.OpenAiApiController
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.InfoRow
import com.edgedeck.app.ui.components.MonoSegmentedControl
import com.edgedeck.app.ui.components.OptionDropdown
import com.edgedeck.app.ui.components.SectionCard
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.GenerationParams
import java.util.Locale
import org.koin.compose.viewmodel.koinViewModel

private const val NEXT_LOAD = "Applies on next model load."
private const val NEW_CHATS = "Applies to new conversations."

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = koinViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        EdgeDeckTopBar(title = "Settings")
        val current = settings
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Carbon.LightGray)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EngineSection(current, viewModel::update)
                GenerationSection(current.defaultParams) { transform ->
                    viewModel.update { it.copy(defaultParams = transform(it.defaultParams)) }
                }
                SystemPromptSection(current.defaultSystemPrompt) { prompt ->
                    viewModel.update { it.copy(defaultSystemPrompt = prompt) }
                }
                ApiServerSection()
                UpdatesSection()
                AboutSection()
            }
        }
    }
}

@Composable
private fun Setting(
    title: String,
    explanation: String,
    note: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Carbon.White)
                Text(explanation, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
                }
            }
            trailing?.invoke()
        }
        content?.invoke(this)
    }
}

@Composable
private fun EngineSection(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    SectionCard(title = "Engine") {
        Setting(
            title = "Preferred backend",
            explanation = "EngineConfig.backend: Backend.CPU / GPU / NPU (Tensor TPU). Used when a load does not name one. " +
                "The main backend is never switched automatically. On the NPU only, a failed load is retried with the " +
                "image/audio encoders changed (vision GPU + audio CPU, then text only), and the change is always shown.",
            note = NEXT_LOAD,
        ) {
            MonoSegmentedControl(
                options = BackendKind.entries,
                selected = s.preferredBackend,
                onSelect = { b -> update { it.copy(preferredBackend = b) } },
                label = { it.name },
            )
        }
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "CPU threads",
            explanation = "Backend.CPU(numOfThreads). Auto leaves it to the runtime. Only affects the CPU backend.",
            note = NEXT_LOAD,
            trailing = {
                OptionDropdown(
                    options = CpuThreadOptions,
                    selected = s.cpuThreads,
                    onSelect = { v -> update { it.copy(cpuThreads = v) } },
                    label = ::threadsLabel,
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        if (s.preferredBackend.usesTunableContextAndPrecision()) {
            Setting(
                title = "Context window",
                explanation = "EngineConfig.maxNumTokens: total tokens (prompt + output) the engine allocates for, up to 128K. " +
                    "Each model's real maximum is read from its file (its largest KV-cache signature, else ModelInfo) and " +
                    "shown in the Library; a larger value is clamped to it at load time. " +
                    "Large contexts need a lot of RAM — 64K–128K can fail to load or get the app killed on 12 GB phones. " +
                    "CPU and GPU only: on the NPU the model's built-in context sizes are used and nothing is passed.",
                note = NEXT_LOAD,
                trailing = {
                    OptionDropdown(
                        options = MaxNumTokenOptions,
                        selected = s.maxNumTokens,
                        onSelect = { v -> update { it.copy(maxNumTokens = v) } },
                        label = ::maxTokensLabel,
                    )
                },
            )
            HorizontalDivider(color = Carbon.Steel)
        } else {
            Setting(
                title = "Context window and activation precision",
                explanation = "Hidden while the preferred backend is NPU: NPU models are compiled for fixed context " +
                    "sizes and precision, so EdgeDeck passes neither and the model's built-in values are used. " +
                    "Choose CPU or GPU to adjust them.",
            )
            HorizontalDivider(color = Carbon.Steel)
        }
        Setting(
            title = "Unload model in the background",
            explanation = "Off by default: leaving EdgeDeck keeps the model loaded, and a download, import or reply in " +
                "progress keeps going (with a notification) and finishes. If you pick a time, the model's memory is " +
                "freed after that long in the background, counted only once nothing is running.",
            trailing = {
                OptionDropdown(
                    options = BackgroundUnloadOptions,
                    selected = s.backgroundUnloadMinutes,
                    onSelect = { v -> update { it.copy(backgroundUnloadMinutes = v) } },
                    label = ::backgroundUnloadLabel,
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Runtime cache directory",
            explanation = "EngineConfig.cacheDir: lets LiteRT-LM cache compiled artifacts in app storage to speed up reloads.",
            note = NEXT_LOAD,
            trailing = {
                Switch(
                    checked = s.useRuntimeCacheDir,
                    onCheckedChange = { v -> update { it.copy(useRuntimeCacheDir = v) } },
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Runtime benchmark telemetry",
            explanation = "ExperimentalFlags.enableBenchmark. Required for runtime TTFT, token counts and tok/s " +
                "(BenchmarkInfo) and for telemetry-confirmed backend status. Off: those show as Unavailable.",
            note = NEXT_LOAD,
            trailing = {
                Switch(
                    checked = s.runtimeBenchmarkEnabled,
                    onCheckedChange = { v -> update { it.copy(runtimeBenchmarkEnabled = v) } },
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Tensor TPU telemetry hooks",
            explanation = "Sets LITERT_VENDOR_HOOK_ARGS before an NPU engine loads so the Google Tensor dispatch " +
                "library dumps TPU tile execution time and power (Tensor SDK v2.2). Documented by Google for CLI " +
                "tools; unverified in-app until tested on a Pixel 10. Only affects the TPU / NPU backend.",
            note = NEXT_LOAD,
            trailing = {
                Switch(
                    checked = s.tensorTelemetryHooks,
                    onCheckedChange = { v -> update { it.copy(tensorTelemetryHooks = v) } },
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Vision backend",
            explanation = "EngineConfig.visionBackend: where LiteRT-LM runs the vision encoder of models that take " +
                "images (GPU, CPU or NPU). Ignored for text-only models. NPU is used only if the model file's vision encoder " +
                "is compiled for the NPU; otherwise it runs on GPU and the loaded engine says so.",
            note = NEXT_LOAD,
        ) {
            MonoSegmentedControl(
                options = VisionBackendOptions,
                selected = s.visionBackend,
                onSelect = { b -> update { it.copy(visionBackend = b) } },
                label = { it.name },
            )
        }
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Audio backend",
            explanation = "EngineConfig.audioBackend: where LiteRT-LM runs the audio encoder of models that take " +
                "audio (CPU or NPU). Ignored for models without an audio encoder. NPU is used only if the model file's " +
                "audio encoder is compiled for the NPU; otherwise it runs on CPU and the loaded engine says so. " +
                "GPU is not offered: LiteRT-LM's audio encoder on the GPU made every chat fail to start (issue #14).",
            note = NEXT_LOAD,
        ) {
            MonoSegmentedControl(
                options = AudioBackendOptions,
                selected = s.audioBackend.takeIf { it in AudioBackendOptions } ?: BackendKind.CPU,
                onSelect = { b -> update { it.copy(audioBackend = b) } },
                label = { it.name },
            )
        }
        HorizontalDivider(color = Carbon.Steel)
        if (s.preferredBackend.usesTunableContextAndPrecision()) {
            Setting(
                title = "Activation precision",
                explanation = "EngineConfig.activationDataType (\"prefer activation type\"): numeric precision of the " +
                    "model's activations. Runtime default = fp16 text decoder, fp32 vision/audio encoders. " +
                    "KV-cache quantization is not a runtime option in LiteRT-LM 0.20.0: the KV-cache type (e.g. INT8) is " +
                    "fixed when the model is converted and is shown on each model's card in the Library. " +
                    "A precision the model or backend can't use makes the load fail with the runtime's message. " +
                    "CPU and GPU only: on the NPU the model's compiled precision is used and nothing is passed.",
                note = NEXT_LOAD,
                trailing = {
                    OptionDropdown(
                        options = ActivationPrecisionOptions,
                        selected = s.activationPrecision,
                        onSelect = { v -> update { it.copy(activationPrecision = v) } },
                        label = { activationPrecisionLabel(it) },
                    )
                },
            )
            HorizontalDivider(color = Carbon.Steel)
        }
        Setting(
            title = "Max images per turn",
            explanation = "EngineConfig.maxNumImages: how many images the engine accepts in one message (1 to 8). " +
                "The chat's photo picker and camera stop at this limit.",
            note = NEXT_LOAD,
            trailing = {
                OptionDropdown(
                    options = MaxImagesOptions,
                    selected = s.maxNumImages,
                    onSelect = { v -> update { it.copy(maxNumImages = v) } },
                    label = { it.toString() },
                )
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Native log severity",
            explanation = "Engine.setNativeMinLogSeverity(LogSeverity): minimum level the native runtime writes to logcat.",
            note = NEXT_LOAD,
            trailing = {
                OptionDropdown(
                    options = NativeLogSeverities,
                    selected = s.nativeLogSeverity,
                    onSelect = { v -> update { it.copy(nativeLogSeverity = v) } },
                    label = ::severityLabel,
                )
            },
        )
    }
}

@Composable
private fun GenerationSection(p: GenerationParams, update: ((GenerationParams) -> GenerationParams) -> Unit) {
    SectionCard(title = "Default generation") {
        Text(NEW_CHATS, style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
        Setting(
            title = "Temperature  ${fmt(p.temperature)}",
            explanation = "SamplerConfig.temperature (0 to 2). Higher is more random.",
        ) {
            CommitSlider(p.temperature.toFloat(), 0f..2f) { v -> update { it.copy(temperature = round2(v)) } }
        }
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Top-p  ${fmt(p.topP)}",
            explanation = "SamplerConfig.topP (0 to 1). Samples from the smallest token set whose probability reaches p.",
        ) {
            CommitSlider(p.topP.toFloat(), 0f..1f) { v -> update { it.copy(topP = round2(v)) } }
        }
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Top-k",
            explanation = "SamplerConfig.topK (1 to 1000). Samples among the k most likely tokens.",
            trailing = {
                IntField(p.topK) { v -> update { it.copy(topK = v) } }
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Seed",
            explanation = "SamplerConfig.seed. The same seed and inputs reproduce the same sampling.",
            trailing = {
                IntField(p.seed) { v -> update { it.copy(seed = v) } }
            },
        )
        HorizontalDivider(color = Carbon.Steel)
        Setting(
            title = "Max output tokens",
            explanation = "ConversationConfig.maxOutputToken: cap on tokens generated per reply.",
            trailing = {
                OptionDropdown(
                    options = MaxOutputTokenOptions,
                    selected = p.maxOutputTokens,
                    onSelect = { v -> update { it.copy(maxOutputTokens = v) } },
                    label = ::maxOutputLabel,
                )
            },
        )
    }
}

@Composable
private fun SystemPromptSection(saved: String, onSave: (String) -> Unit) {
    SectionCard(title = "Default system prompt") {
        Text(
            "ConversationConfig.systemInstruction for new conversations. Leave empty for none. $NEW_CHATS",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
        var text by remember(saved) { mutableStateOf(saved) }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            placeholder = { Text("No system prompt", color = Carbon.Gray) },
        )
        OutlinedButton(onClick = { onSave(text) }, enabled = text != saved) { Text("Save") }
    }
}

@Composable
private fun ApiServerSection() {
    val context = LocalContext.current
    val api = org.koin.compose.koinInject<OpenAiApiController>()
    val state by api.state.collectAsStateWithLifecycle()
    val hasApiKey by api.hasApiKey.collectAsStateWithLifecycle()
    var oneTimeKey by remember { mutableStateOf<String?>(null) }
    var showRevoke by remember { mutableStateOf(false) }
    var notificationDenied by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationDenied = !granted
        api.requestStart()
    }

    SectionCard(title = "OpenAI-compatible API server") {
        Text(
            "Serve the currently loaded model to OpenAI-compatible clients. Text chat and SSE streaming are supported; " +
                "requests are not added to EdgeDeck chat history or performance history.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
        Text(
            "The listener uses plain HTTP on all IPv4 interfaces at port 8765. Keep it off on untrusted networks. " +
                "Authentication is always required, but the bearer key is not encrypted on the local network. " +
                "Tailscale Funnel is not integrated; Android Funnel/TLS support and direct tailnet reachability are " +
                "unverified. Do not expose this listener to the Internet until a supported secure path is available.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.White,
        )
        Text(
            "Start only when needed. EdgeDeck shows a persistent notification and keeps the phone awake while serving, " +
                "which uses battery. Stop the server when done. Load a model first; EdgeDeck will not load or switch models for API requests.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )

        OutlinedButton(onClick = { oneTimeKey = api.rotateApiKey() }) {
            Text(if (hasApiKey) "Rotate API key" else "Generate API key")
        }
        oneTimeKey?.let { key ->
            Text(
                "Copy this key now. It is shown only once; EdgeDeck stores only a SHA-256 verifier and cannot reveal it again. " +
                    "Rotating the key invalidates the old one immediately.",
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.White,
            )
            OutlinedTextField(value = key, onValueChange = {}, readOnly = true, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("EdgeDeck API key", key))
                Toast.makeText(context, "API key copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy key") }
        }
        if (hasApiKey) {
            OutlinedButton(onClick = { showRevoke = true }) { Text("Revoke API key") }
        }

        OutlinedButton(
            enabled = hasApiKey,
            onClick = {
                if (state is ApiServerState.Running || state is ApiServerState.Starting) {
                    api.requestStop()
                } else if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    api.requestStart()
                }
            },
        ) {
            Text(if (state is ApiServerState.Running || state is ApiServerState.Starting) "Stop server" else "Start server")
        }
        when (val current = state) {
            ApiServerState.Stopped -> Text("Stopped", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
            ApiServerState.Starting -> Text("Starting…", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
            is ApiServerState.Failed -> Text("Server error: ${current.message}", style = MaterialTheme.typography.bodySmall, color = Carbon.White)
            is ApiServerState.Running -> {
                Text("Running on port ${current.port}. Configure your client with one of these base URLs:", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
                if (current.ipv4Addresses.isEmpty()) {
                    Text("http://<phone-ip>:${current.port}/v1", style = MaterialTheme.typography.bodySmall, color = Carbon.White)
                } else {
                    current.ipv4Addresses.forEach { address ->
                        Text("http://$address:${current.port}/v1", style = MaterialTheme.typography.bodySmall, color = Carbon.White)
                    }
                }
                Text("Use Authorization: Bearer <API key>. The API exposes only the loaded model.", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
            }
        }
        if (notificationDenied) {
            Text("Notification permission was denied. Android may hide the foreground-service notification; manage the server here or from Android's active-app controls.", style = MaterialTheme.typography.bodySmall, color = Carbon.White)
        }
        if (showRevoke) {
            AlertDialog(
                onDismissRequest = { showRevoke = false },
                title = { Text("Revoke the API key?") },
                text = { Text("The server will stop and all clients using this key will lose access.") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        api.revokeApiKey()
                        oneTimeKey = null
                        showRevoke = false
                    }) { Text("Revoke") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showRevoke = false }) { Text("Cancel") }
                },
            )
        }
    }
}

@Composable
private fun AboutSection() {
    SectionCard(title = "About") {
        androidx.compose.material3.OutlinedButton(onClick = { com.edgedeck.app.feature.intro.IntroState.visible = true }) {
            Text("How to use EdgeDeck")
        }
        val crashLog = org.koin.compose.koinInject<com.edgedeck.app.crash.CrashLog>()
        var showCrashes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        var reports by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<com.edgedeck.app.crash.CrashLog.Report>()) }
        androidx.compose.material3.OutlinedButton(onClick = { reports = crashLog.all(); showCrashes = true }) {
            Text("Crash log")
        }
        if (showCrashes) {
            com.edgedeck.app.crash.CrashReportsDialog(
                reports = reports,
                title = "Crash log",
                onDismiss = { showCrashes = false },
                onClear = { crashLog.clear(); reports = emptyList() },
            )
        }
        InfoRow("LiteRT-LM", "0.20.0")
        InfoRow("LiteRT", "2.4.1")
        InfoRow("Google Tensor dispatch", "2.4.1")
        InfoRow("Tensor SDK", "v2.2")
        Text(
            "Inference runs on this device; there is no telemetry or analytics. Network use includes Hugging Face browsing/downloads, GitHub release checks (on request or at launch if you opted in), and the optional API server while you start it. API clients send prompts to this phone and receive replies; those API requests are not saved in EdgeDeck chat history. A download you start can continue in the background. Crash reports stay on this device and are never uploaded automatically. App chats, models and measurements stay in local app storage.",
            style = MaterialTheme.typography.bodySmall,
            color = Carbon.LightGray,
        )
    }
}

/** Slider that writes only when the drag ends, so DataStore is not hit on every frame. */
@Composable
private fun CommitSlider(value: Float, range: ClosedFloatingPointRange<Float>, onCommit: (Float) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Slider(
        value = local,
        onValueChange = { local = it },
        onValueChangeFinished = { onCommit(local) },
        valueRange = range,
    )
}

/** Whole-number field; commits only valid input, keeps the previous value otherwise. */
@Composable
private fun IntField(value: Int, onCommit: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { new ->
            text = new
            parseIntField(new)?.let { if (it != value) onCommit(it) }
        },
        singleLine = true,
        isError = parseIntField(text) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(112.dp),
    )
}

private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.2f", v)
private fun round2(v: Float): Double = Math.round(v * 100.0) / 100.0
