package com.edgedeck.app.feature.live

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.components.Notice
import com.edgedeck.app.ui.components.NoticeKind
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.EngineState
import org.koin.compose.viewmodel.koinViewModel

/**
 * Full-screen Live mode for [conversationId] ([NEW_LIVE_CONVERSATION] creates one).
 * [onEnd] gets the conversation the turns went to (null if none was opened/created).
 */
@Composable
fun LiveScreen(conversationId: String, onEnd: (conversationId: String?) -> Unit) {
    val vm: LiveViewModel = koinViewModel()
    LaunchedEffect(conversationId) { vm.bind(conversationId) }

    val setup by vm.setup.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val tts by vm.ttsInfo.collectAsStateWithLifecycle()
    val echo by vm.echoCancel.collectAsStateWithLifecycle()
    val bargeIn by vm.bargeIn.collectAsStateWithLifecycle()
    val micOn by vm.micOn.collectAsStateWithLifecycle()
    val cameraOn by vm.cameraOn.collectAsStateWithLifecycle()
    val front by vm.frontCamera.collectAsStateWithLifecycle()
    val bindError by vm.bindError.collectAsStateWithLifecycle()
    val currentId by vm.currentConversationId.collectAsStateWithLifecycle()
    var cameraError by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    // After the first answer, grants are re-read on every start (e.g. changed in Android settings).
    fun refreshGrants() {
        if (vm.permissions.value.asked) {
            vm.onPermissionsResult(granted(Manifest.permission.RECORD_AUDIO), granted(Manifest.permission.CAMERA))
        }
    }

    // Mic/TTS follow the screen lifecycle: nothing records while the app is in the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    refreshGrants()
                    vm.onForeground()
                }
                Lifecycle.Event.ON_STOP -> vm.onBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) vm.onForeground()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.onBackground()
        }
    }

    // Runtime permissions: ask for what the loaded model can use, once, on entry.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        vm.onPermissionsResult(mic = granted(Manifest.permission.RECORD_AUDIO), camera = granted(Manifest.permission.CAMERA))
    }
    val caps = setup?.caps
    val engineReady = setup?.engine is EngineState.Ready
    var requested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(engineReady, caps) {
        if (!engineReady || caps == null || requested) return@LaunchedEffect
        val wanted = buildList {
            if (caps.audio && !granted(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (caps.vision && !granted(Manifest.permission.CAMERA)) add(Manifest.permission.CAMERA)
        }
        requested = true
        if (wanted.isEmpty()) {
            vm.onPermissionsResult(granted(Manifest.permission.RECORD_AUDIO), granted(Manifest.permission.CAMERA))
        } else {
            launcher.launch(wanted.toTypedArray())
        }
    }
    // Recreated (rotation / process restore) after asking: re-read the grants instead of asking again.
    LaunchedEffect(Unit) { if (requested && !permissions.asked) vm.onPermissionsResult(granted(Manifest.permission.RECORD_AUDIO), granted(Manifest.permission.CAMERA)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Carbon.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        LiveHeader(
            modelName = setup?.model?.displayName,
            engine = setup?.engine,
            onEnd = { onEnd(currentId) },
        )
        val s = setup
        val block = s?.block
        when {
            bindError != null -> EmptyState("Live mode could not start", bindError!!) { BackButton { onEnd(currentId) } }
            s == null -> EmptyState("Starting Live mode", "Reading the conversation and the loaded model…")
            block is LiveBlock.PermissionsDenied && !permissions.asked ->
                EmptyState("Permissions needed", rationale(s.caps)) { BackButton { onEnd(currentId) } }
            block != null -> EmptyState("Live mode is not available", blockText(block)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (block is LiveBlock.PermissionsDenied) {
                        OutlinedButton(
                            onClick = {
                                val wanted = buildList {
                                    if (block.caps.audio) add(Manifest.permission.RECORD_AUDIO)
                                    if (block.caps.vision) add(Manifest.permission.CAMERA)
                                }
                                launcher.launch(wanted.toTypedArray())
                            },
                            border = BorderStroke(1.dp, Carbon.LightGray),
                        ) { Text("Ask for permissions again", color = Carbon.White) }
                    }
                    BackButton { onEnd(currentId) }
                }
            }
            else -> LiveBody(
                setup = s,
                state = state,
                micOn = micOn,
                cameraOn = cameraOn,
                front = front,
                bargeIn = bargeIn,
                tts = tts,
                echo = echo,
                cameraError = cameraError,
                vm = vm,
                onCameraError = { cameraError = it },
            )
        }
    }
}

@Composable
private fun LiveHeader(modelName: String?, engine: EngineState?, onEnd: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Live", style = MaterialTheme.typography.titleLarge, color = Carbon.White)
            val backend = (engine as? EngineState.Ready)?.backend?.name
            Text(
                text = listOfNotNull(modelName ?: "No model loaded", backend?.let { "on-device · $it" }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Carbon.LightGray,
                maxLines = 1,
            )
        }
        Button(
            onClick = onEnd,
            colors = ButtonDefaults.buttonColors(containerColor = Carbon.White, contentColor = Carbon.Black),
        ) { Text("End", fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, border = BorderStroke(1.dp, Carbon.LightGray)) {
        Text("Back to chat", color = Carbon.White)
    }
}

@Composable
private fun LiveBody(
    setup: LiveSetup,
    state: LiveState,
    micOn: Boolean,
    cameraOn: Boolean,
    front: Boolean,
    bargeIn: Boolean,
    tts: TtsInfo,
    echo: EchoCancelStatus,
    cameraError: String?,
    vm: LiveViewModel,
    onCameraError: (String?) -> Unit,
) {
    val mode = setup.mode
    val hasCamera = mode == LiveMode.VOICE_CAMERA || mode == LiveMode.CAMERA_TEXT
    val hasVoice = mode == LiveMode.VOICE_CAMERA || mode == LiveMode.VOICE
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (hasCamera) {
            CameraPanel(cameraOn, front, cameraError, vm, onCameraError)
        }
        if (hasVoice) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                MicIndicator(state = state, micOn = micOn, large = !hasCamera, onToggle = vm::toggleMic)
            }
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Captions(state)
            setup.notes.forEach { Notice(it, NoticeKind.INFO) }
            state.notice?.let { Notice(it, NoticeKind.WARNING) }
            LiveFacts(hasVoice = hasVoice, bargeIn = bargeIn, tts = tts, echo = echo)
        }
        if (state.phase == LivePhase.RESPONDING || state.phase == LivePhase.THINKING) {
            OutlinedButton(
                onClick = vm::interrupt,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, Carbon.LightGray),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, tint = Carbon.White)
                Spacer(Modifier.size(8.dp))
                Text("Stop reply", color = Carbon.White)
            }
        }
        if (mode == LiveMode.CAMERA_TEXT) {
            AskBox(enabled = cameraOn, onAsk = vm::askAboutCamera)
        }
        if (hasVoice) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Barge-in", style = MaterialTheme.typography.bodyMedium, color = Carbon.White)
                    Text(
                        "Talk over the reply to interrupt it. Echo risk: the phone speaker can trigger it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Carbon.LightGray,
                    )
                }
                Switch(
                    checked = bargeIn,
                    onCheckedChange = vm::setBargeIn,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Carbon.Black,
                        checkedTrackColor = Carbon.White,
                        uncheckedThumbColor = Carbon.LightGray,
                        uncheckedTrackColor = Carbon.Graphite,
                        uncheckedBorderColor = Carbon.Gray,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.CameraPanel(
    cameraOn: Boolean,
    front: Boolean,
    cameraError: String?,
    vm: LiveViewModel,
    onCameraError: (String?) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, Carbon.Slate, RoundedCornerShape(16.dp))
            .background(Carbon.Charcoal),
    ) {
        if (cameraOn) {
            LiveCameraPreview(
                frontCamera = front,
                analyzer = vm.frameGrabber,
                onError = onCameraError,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                "Camera off · no frames are sent",
                modifier = Modifier.align(Alignment.Center),
                color = Carbon.LightGray,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        cameraError?.let {
            Text(
                it,
                modifier = Modifier.align(Alignment.Center).background(Carbon.Black).padding(8.dp),
                color = Carbon.White,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (cameraOn) {
                RoundIcon(onClick = vm::flipCamera) {
                    Icon(Icons.Filled.Cameraswitch, contentDescription = if (front) "Use back camera" else "Use front camera", tint = Carbon.White)
                }
            }
            RoundIcon(onClick = { vm.setCameraOn(!cameraOn) }) {
                Icon(
                    if (cameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    contentDescription = if (cameraOn) "Turn camera off" else "Turn camera on",
                    tint = Carbon.White,
                )
            }
        }
    }
}

@Composable
private fun RoundIcon(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).background(Carbon.Black).border(1.dp, Carbon.Gray, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick) { content() }
    }
}

@Composable
private fun MicIndicator(state: LiveState, micOn: Boolean, large: Boolean, onToggle: () -> Unit) {
    val size = if (large) 160.dp else 96.dp
    val pulse by animateFloatAsState(targetValue = 1f + state.level * 0.25f, label = "mic-level")
    val hearing = state.phase == LivePhase.HEARING
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(if (micOn && state.listening) pulse else 1f)
                .clip(CircleShape)
                .background(if (hearing) Carbon.White else Carbon.Graphite)
                .border(if (hearing) 4.dp else 2.dp, if (micOn) Carbon.White else Carbon.Gray, CircleShape)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (micOn) Icons.Filled.Mic else Icons.Filled.MicOff,
                contentDescription = if (micOn) "Mute microphone" else "Unmute microphone",
                tint = if (hearing) Carbon.Black else Carbon.White,
                modifier = Modifier.size(size / 3),
            )
        }
        Text(
            text = phaseLabel(state, micOn),
            style = MaterialTheme.typography.titleMedium,
            color = Carbon.White,
        )
    }
}

private fun phaseLabel(state: LiveState, micOn: Boolean): String = when {
    !micOn -> "Microphone off · tap to unmute"
    state.phase == LivePhase.HEARING -> "Hearing you"
    state.phase == LivePhase.THINKING -> "Thinking on-device"
    state.phase == LivePhase.RESPONDING -> "Replying"
    state.phase == LivePhase.LISTENING -> "Listening"
    else -> "Microphone idle"
}

@Composable
private fun Captions(state: LiveState) {
    val user = state.user
    if (user == null && state.reply.isEmpty()) {
        Text(
            "Speak and pause; your turn is sent when you stop talking.",
            style = MaterialTheme.typography.bodyMedium,
            color = Carbon.Gray,
        )
        return
    }
    user?.let {
        Column {
            Text("You", style = MaterialTheme.typography.labelMedium, color = Carbon.Gray)
            Text(it.describe(), style = MaterialTheme.typography.bodyMedium, color = Carbon.LightGray)
        }
    }
    Column {
        Text("Model", style = MaterialTheme.typography.labelMedium, color = Carbon.Gray)
        Text(
            text = state.reply.ifEmpty { if (state.phase == LivePhase.THINKING) "…" else "" },
            style = MaterialTheme.typography.bodyLarge,
            color = Carbon.White,
        )
        if (state.replyStopped) Text("Stopped", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray, fontWeight = FontWeight.SemiBold)
        state.replyError?.let { Notice("Generation error: $it", NoticeKind.ERROR) }
        state.replyStats?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Carbon.Gray) }
    }
}

@Composable
private fun LiveFacts(hasVoice: Boolean, bargeIn: Boolean, tts: TtsInfo, echo: EchoCancelStatus) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Carbon.Steel, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("What runs where", style = MaterialTheme.typography.labelMedium, color = Carbon.Gray)
        Fact("Model: LiteRT-LM on this phone. Voice goes to the model as audio (WAV); no speech-to-text step.")
        Fact(ttsText(tts))
        if (hasVoice) {
            Fact(
                when (echo) {
                    EchoCancelStatus.NotStarted -> "Echo cancellation: not started yet"
                    EchoCancelStatus.Enabled -> "Echo cancellation: Android AcousticEchoCanceler enabled"
                    is EchoCancelStatus.Unavailable -> "Echo cancellation: ${echo.reason}"
                },
            )
            if (!bargeIn) Fact("Barge-in off: microphone audio is dropped while a reply is generated or spoken.")
        }
        Fact("Live mode is new and not yet verified on a Pixel 10; audio/vision quality depends on the model.")
    }
}

@Composable
private fun Fact(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
}

private fun ttsText(tts: TtsInfo): String = when (tts) {
    TtsInfo.Initializing -> "Speech: Android text-to-speech is starting…"
    is TtsInfo.Unavailable -> "Speech: ${tts.reason}"
    is TtsInfo.Ready -> buildString {
        append("Speech: ${tts.engineLabel} (${tts.enginePackage.ifEmpty { "unknown package" }})")
        append(" · voice ${tts.voiceName ?: "engine default"}")
        tts.voiceLocale?.let { append(" ($it)") }
        append(
            when {
                tts.networkRequired == false -> " · offline voice"
                tts.networkRequired == true -> " · this voice may use the network (decided by the TTS app; EdgeDeck sends nothing)"
                else -> " · the engine did not say whether the voice is offline"
            },
        )
    }
}

@Composable
private fun AskBox(enabled: Boolean, onAsk: (String) -> Boolean) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Ask about what the camera sees", color = Carbon.Gray) },
            maxLines = 3,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Carbon.White,
                unfocusedTextColor = Carbon.White,
                focusedBorderColor = Carbon.White,
                unfocusedBorderColor = Carbon.Slate,
                cursorColor = Carbon.White,
            ),
        )
        Button(
            onClick = { if (onAsk(text)) text = "" },
            enabled = enabled && text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Carbon.White,
                contentColor = Carbon.Black,
                disabledContainerColor = Carbon.Graphite,
                disabledContentColor = Carbon.Gray,
            ),
        ) { Text("Ask about what the camera sees") }
        if (!enabled) Text("Turn the camera on to ask about it.", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
    }
}

private fun rationale(caps: LiveCapabilities): String = buildString {
    append("Live mode streams to the model on this phone. ")
    if (caps.audio) append("The microphone records your voice only while Live is open and sends it to the model as audio. ")
    if (caps.vision) append("The camera shows a preview and sends one frame with each turn. ")
    append("Nothing leaves the device. Answer the permission prompt to continue.")
}

private fun blockText(block: LiveBlock): String = when (block) {
    LiveBlock.NoConversation -> "No conversation is open."
    is LiveBlock.EngineNotReady -> when (val e = block.state) {
        EngineState.Idle -> "No model is loaded. Load a model in Chat, then start Live again."
        is EngineState.Loading -> "The model is still loading on ${e.backend.name}."
        is EngineState.Failed -> "The model failed to load on ${e.backend.name}: ${e.message}"
        is EngineState.Ready -> "The model is ready."
    }
    is LiveBlock.ModelMismatch ->
        "This conversation belongs to another model than the one loaded. Switch models in Chat, or start Live from a new chat."
    is LiveBlock.Unsupported ->
        "The loaded model accepts neither images nor audio, so there is nothing to stream.\n" +
            "Vision: ${block.caps.visionEvidence}\nAudio: ${block.caps.audioEvidence}"
    is LiveBlock.PermissionsDenied -> buildString {
        append("The permissions this model needs were not granted")
        val needs = listOfNotNull("microphone".takeIf { block.caps.audio }, "camera".takeIf { block.caps.vision })
        append(" (${needs.joinToString(" or ")}). ")
        append("You can allow them here or in Android settings.")
    }
}
