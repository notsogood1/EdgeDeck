@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.edgedeck.app.feature.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.feature.library.formatEpoch
import com.edgedeck.app.ui.components.BackendStatusPanel
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.backendDisplayName
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.AppSettings
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.effectiveBackend
import com.edgedeck.domain.effectiveParams
import com.edgedeck.domain.effectiveSystemPrompt
import java.util.Locale
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ChatScreen(
    conversationId: String?,
    onConversationChange: (String) -> Unit,
    onOpenLive: (conversationId: String?) -> Unit = {},
) {
    val vm: ChatViewModel = koinViewModel()
    LaunchedEffect(conversationId) { vm.bind(conversationId) }

    val current by vm.current.collectAsStateWithLifecycle()
    val selectedId by vm.selectedConversationId.collectAsStateWithLifecycle()
    val conversationList by vm.conversationList.collectAsStateWithLifecycle()
    val engineState by vm.engineState.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val generating by vm.generating.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val resolved by vm.resolved.collectAsStateWithLifecycle()
    val loadInFlight by vm.loadInFlight.collectAsStateWithLifecycle()
    val backendStatus by vm.backendStatus.collectAsStateWithLifecycle()
    val switcherRows by vm.switcherRows.collectAsStateWithLifecycle()
    val switchUi by vm.switchUi.collectAsStateWithLifecycle()
    val modelSettings by vm.modelSettings.collectAsStateWithLifecycle()
    val attachmentSupport by vm.attachmentSupport.collectAsStateWithLifecycle()
    val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val playback = rememberAudioPlayback()
    var viewerPath by rememberSaveable { mutableStateOf<String?>(null) }
    val hasCamera = rememberHasCamera()

    val snackbar = remember { SnackbarHostState() }
    val onChange by rememberUpdatedState(onConversationChange)
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is ChatEvent.OpenConversation -> onChange(event.id)
                is ChatEvent.Message -> launch { snackbar.showSnackbar(event.text) }
            }
        }
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var showParams by rememberSaveable { mutableStateOf(false) }
    var showSwitcher by rememberSaveable { mutableStateOf(false) }

    val modelName: (String?) -> String? = { id -> id?.let { mid -> models?.firstOrNull { it.id == mid }?.displayName ?: mid } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ConversationDrawer(
                conversations = conversationList,
                selectedId = selectedId,
                onNew = {
                    vm.newChat()
                    scope.launch { drawerState.close() }
                },
                onSelect = { id ->
                    vm.select(id)
                    scope.launch { drawerState.close() }
                },
                onRename = { renameId = it },
                onDelete = { deleteId = it },
            )
        },
    ) {
        Scaffold(
            topBar = {
                EdgeDeckTopBar(
                    title = current?.title?.ifBlank { "Untitled chat" } ?: "Chat",
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Conversations")
                        }
                    },
                    actions = {
                        ModelChipButton(
                            chip = modelChip(engineState, backendStatus) { modelName(it) ?: it },
                            onClick = {
                                vm.clearSwitchResult()
                                showSwitcher = true
                            },
                        )
                        val liveCapable = attachmentSupport?.let { it.vision.supported || it.audio.supported } == true
                        IconButton(
                            onClick = { onOpenLive(current?.id) },
                            enabled = engineState is EngineState.Ready && !generating && liveCapable,
                        ) {
                            Icon(Icons.Filled.GraphicEq, contentDescription = "Live mode (camera and voice)")
                        }
                        IconButton(onClick = { showParams = true }, enabled = current != null && !generating) {
                            Icon(Icons.Filled.Tune, contentDescription = "Generation parameters")
                        }
                        IconButton(onClick = vm::newChat) {
                            Icon(Icons.Filled.Add, contentDescription = "New chat")
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                val conversation = current
                val banner = chatBanner(conversation, engineState, models)
                EngineBanner(
                    banner = banner,
                    engineState = engineState,
                    engineBackendStatus = engineState.backendOrNull()?.let { b -> backendStatus.firstOrNull { it.kind == b } },
                    modelName = { modelName(it) ?: it },
                    loadBackend = { id -> settings?.let { effectiveBackend(it, modelSettings[id]) } },
                    loadInFlight = loadInFlight,
                    generating = generating,
                    onLoad = vm::loadConversationModel,
                    onUseLoaded = vm::useLoadedModel,
                )
                if (conversation == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (!resolved) {
                            CircularProgressIndicator()
                        } else {
                            EmptyState(
                                title = if (selectedId == null) "New chat" else "Conversation not found",
                                body = if (selectedId == null) {
                                    "Start a conversation with the model that is loaded. EdgeDeck only shows text " +
                                        "produced by the on-device model; nothing is generated without one."
                                } else {
                                    "This conversation no longer exists. Pick another one or start a new chat."
                                },
                                action = { Button(onClick = vm::newChat) { Text("New chat") } },
                            )
                        }
                    }
                } else {
                    MessageList(
                        conversation = conversation,
                        streaming = streaming?.takeIf { it.conversationId == conversation.id },
                        playback = playback,
                        onOpenImage = { viewerPath = it },
                        modifier = Modifier.weight(1f),
                    )
                }
                val maxImages = (settings?.maxNumImages ?: AppSettings().maxNumImages).coerceIn(MaxImagesRange)
                InputBar(
                    conversation = conversation,
                    engineState = engineState,
                    generating = generating,
                    pending = pendingAttachments,
                    importing = importing,
                    recording = recording,
                    buttons = attachmentButtons(attachmentSupport, hasCamera),
                    unsupportedPending = unsupportedKinds(pendingAttachments, attachmentSupport),
                    maxImages = maxImages,
                    playback = playback,
                    onOpenImage = { viewerPath = it },
                    onRemovePending = vm::removePending,
                    onImagesPicked = vm::addImages,
                    onCameraCaptured = vm::addCameraCapture,
                    onStartRecording = vm::startRecording,
                    onStopRecording = vm::stopRecording,
                    onCancelRecording = vm::cancelRecording,
                    onMessage = vm::notify,
                    onSend = vm::send,
                    onStop = vm::stop,
                )
            }
        }
    }

    viewerPath?.let { path -> ImageViewerDialog(path, onDismiss = { viewerPath = null }) }
    LaunchedEffect(playback.error) { playback.error?.let { snackbar.showSnackbar(it) } }

    val renameTarget = renameId?.let { id -> conversationList.firstOrNull { it.id == id } }
    if (renameTarget != null) {
        RenameConversationDialog(
            initial = renameTarget.title,
            onDismiss = { renameId = null },
            onConfirm = { title ->
                renameId = null
                vm.rename(renameTarget.id, title)
            },
        )
    }
    val deleteTarget = deleteId?.let { id -> conversationList.firstOrNull { it.id == id } }
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
            title = { Text("Delete conversation?") },
            text = {
                Text(
                    "\"${deleteTarget.title.ifBlank { "Untitled chat" }}\" and its ${deleteTarget.messageCount} " +
                        "messages will be removed from this device. The model is not affected.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteId = null
                    vm.delete(deleteTarget.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Cancel") } },
        )
    }
    val paramsTarget = current
    if (showParams && paramsTarget != null) {
        val chatModelId = paramsTarget.modelId
        val inspection = chatModelId?.let { id -> models?.firstOrNull { it.id == id }?.inspection }
        val global = settings
        val perModel = chatModelId?.let { modelSettings[it] }
        val canEditModelDefaults = chatModelId != null && global != null
        ParamsSheet(
            conversation = paramsTarget,
            modelName = chatModelId?.let { modelName(it) },
            modelFileDefaults = inspection?.let { i ->
                listOfNotNull(
                    i.defaultTemperature?.let { "temperature %.2f".format(Locale.ROOT, it) },
                    i.defaultTopK?.let { "top-K $it" },
                    i.defaultTopP?.let { "top-P %.2f".format(Locale.ROOT, it) },
                ).joinToString(", ").ifEmpty { null }
            },
            modelDefaultParams = global?.let { effectiveParams(it, perModel) } ?: paramsTarget.params,
            modelDefaultPrompt = global?.let { effectiveSystemPrompt(it, perModel) } ?: paramsTarget.systemPrompt,
            modelDefaultsSource = modelDefaultsSource(perModel),
            onDismiss = { showParams = false },
            onSaveChat = { params, system ->
                vm.saveParams(params, system)
                showParams = false
            },
            onSaveModelDefaults = if (canEditModelDefaults) {
                { params, system -> vm.saveModelDefaults(chatModelId!!, params, system) }
            } else {
                null
            },
            onResetModelDefaults = if (canEditModelDefaults) {
                { vm.resetModelDefaults(chatModelId!!) }
            } else {
                null
            },
        )
    }
    LaunchedEffect(switchUi) {
        val done = switchUi as? SwitchUi.Succeeded ?: return@LaunchedEffect
        showSwitcher = false
        vm.clearSwitchResult()
        scope.launch {
            snackbar.showSnackbar("Now using ${modelName(done.modelId) ?: done.modelId} on ${backendDisplayName(done.backend)}.")
        }
    }
    if (showSwitcher) {
        ModelSwitcherSheet(
            rows = switcherRows,
            engineState = engineState,
            switchUi = switchUi,
            hasConversation = current != null,
            generating = generating,
            loadInFlight = loadInFlight,
            modelName = { modelName(it) ?: it },
            onSwitch = vm::switchModel,
            onDismiss = {
                showSwitcher = false
                vm.clearSwitchResult()
            },
        )
    }
}

// ---- Drawer ---------------------------------------------------------------------------------

@Composable
private fun ConversationDrawer(
    conversations: List<ConversationSummary>,
    selectedId: String?,
    onNew: () -> Unit,
    onSelect: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    ModalDrawerSheet {
        Text(
            "Conversations",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        )
        NavigationDrawerItem(
            label = { Text("New chat") },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            selected = false,
            onClick = onNew,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (conversations.isEmpty()) {
            Text(
                "No conversations yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            items(conversations, key = { it.id }) { c ->
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(c.title.ifBlank { "Untitled chat" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val model = when {
                                c.modelMissing -> "Model removed"
                                c.modelName != null -> c.modelName
                                else -> "No model"
                            }
                            Text(
                                "$model · ${formatEpoch(c.updatedAtEpochMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    selected = c.id == selectedId,
                    onClick = { onSelect(c.id) },
                    badge = {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Conversation actions")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                    onClick = { menu = false; onRename(c.id) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete") },
                                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                    onClick = { menu = false; onDelete(c.id) },
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

// ---- Engine banner --------------------------------------------------------------------------

@Composable
private fun EngineBanner(
    banner: ChatBanner,
    engineState: EngineState,
    engineBackendStatus: BackendStatus?,
    modelName: (String) -> String,
    loadBackend: (String) -> BackendKind?,
    loadInFlight: Boolean,
    generating: Boolean,
    onLoad: () -> Unit,
    onUseLoaded: () -> Unit,
) {
    if (banner == ChatBanner.None) {
        val ready = engineState as? EngineState.Ready ?: return
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(
                "Ready · ${modelName(ready.modelId)} on ${backendDisplayName(ready.backend)}" +
                    (ready.encoderFallback?.let { " · ${it.summary}" } ?: ""),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ready.encoderFallback?.let { com.edgedeck.app.ui.components.EncoderFallbackNotice(it, compact = true) }
            engineBackendStatus?.let { BackendStatusPanel(it.copy(encoderFallback = null), collapsible = true) }
        }
        return
    }
    val backendLabel: (String) -> String = { id -> loadBackend(id)?.let(::shortBackendName) ?: "the preferred backend" }
    val loadingAny = engineState is EngineState.Loading
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(12.dp)) {
            val icon = if (engineState is EngineState.Failed) Icons.Outlined.ErrorOutline else Icons.Outlined.Info
            Row(verticalAlignment = Alignment.Top) {
                if (loadingAny) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(bannerText(banner, engineState, modelName), style = MaterialTheme.typography.bodyMedium)
            }
            engineBackendStatus?.let {
                Spacer(Modifier.size(8.dp))
                BackendStatusPanel(it, collapsible = true)
            }
            val actions: List<Pair<String, () -> Unit>> = when (banner) {
                is ChatBanner.NotReady ->
                    if (loadingAny) emptyList() else listOf("Load ${modelName(banner.modelId)} on ${backendLabel(banner.modelId)}" to onLoad)
                is ChatBanner.Mismatch -> buildList {
                    if (!loadingAny) add("Load ${modelName(banner.modelId)} on ${backendLabel(banner.modelId)}" to onLoad)
                    if (!generating) add("Use ${modelName(banner.loaded.modelId)} for this chat" to onUseLoaded)
                }
                is ChatBanner.ModelMissing ->
                    if (banner.loadedModelId != null && !generating) {
                        listOf("Use ${modelName(banner.loadedModelId)} for this chat" to onUseLoaded)
                    } else {
                        emptyList()
                    }
                else -> emptyList()
            }
            if (actions.isNotEmpty()) {
                Spacer(Modifier.size(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEachIndexed { index, (label, action) ->
                        if (index == 0) {
                            Button(onClick = action, enabled = !loadInFlight) { Text(label) }
                        } else {
                            OutlinedButton(onClick = action, enabled = !loadInFlight) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}

private fun bannerText(banner: ChatBanner, state: EngineState, modelName: (String) -> String): String = when (banner) {
    ChatBanner.None -> ""
    ChatBanner.NoModel -> "${engineStateText(state, modelName)} Load a model in Library; a new chat uses the loaded model."
    is ChatBanner.WillUseLoaded -> "This chat has no model yet. It will use ${modelName(banner.loadedModelId)} " +
        "(loaded) when you send."
    is ChatBanner.ModelMissing -> "This chat's model (${banner.modelId}) is no longer in the library."
    is ChatBanner.NotReady -> "${engineStateText(state, modelName)} This chat uses ${modelName(banner.modelId)}."
    is ChatBanner.Mismatch -> "Loaded: ${modelName(banner.loaded.modelId)} on ${backendDisplayName(banner.loaded.backend)}. " +
        "This chat uses ${modelName(banner.modelId)}."
}

// ---- Messages -------------------------------------------------------------------------------

@Composable
private fun MessageList(
    conversation: Conversation,
    streaming: StreamingMessage?,
    playback: AudioPlayback,
    onOpenImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    // Unique keys only: when a reply finishes, the saved message and the streaming placeholder share an id for a
    // moment (issue #12); the saved message wins.
    val rows = remember(conversation.messages, streaming) { chatRows(conversation.messages, streaming) }
    val messages = rows.messages
    val shownStreaming = rows.streaming
    val total = messages.size + if (shownStreaming != null) 1 else 0
    LaunchedEffect(conversation.id, total, shownStreaming?.text?.length) {
        if (total > 0) listState.scrollToItem(total - 1, scrollOffset = 100_000)
    }
    if (total == 0) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                "Send a message to start.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(messages, key = { it.id }) { message -> MessageItem(message, playback, onOpenImage) }
        if (shownStreaming != null) {
            item(key = shownStreaming.messageId) { StreamingItem(shownStreaming) }
        }
    }
}

@Composable
private fun MessageItem(message: ChatMessage, playback: AudioPlayback, onOpenImage: (String) -> Unit) {
    when (message.role) {
        ChatRole.USER -> UserBubble(message, playback, onOpenImage)
        ChatRole.MODEL -> ModelBubble(message)
        ChatRole.TOOL -> Text(
            "Tool result (${message.toolResult?.name ?: "tool"}): ${message.text}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
        ChatRole.SYSTEM -> Text(
            "System: ${message.text}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun UserBubble(message: ChatMessage, playback: AudioPlayback, onOpenImage: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = Carbon.Graphite,
            contentColor = Carbon.White,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MessageAttachments(message.attachments, playback, onOpenImage)
                if (message.text.isNotEmpty()) {
                    Text(message.text, style = MaterialTheme.typography.bodyMedium, color = Carbon.White)
                }
            }
        }
    }
}

@Composable
private fun ModelSurface(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(
            color = Carbon.Charcoal,
            contentColor = Carbon.LightGray,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp),
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun ModelBubble(message: ChatMessage) {
    ModelSurface {
        Column(Modifier.padding(12.dp)) {
            if (message.text.isNotEmpty()) {
                Text(message.text, style = MaterialTheme.typography.bodyMedium, color = Carbon.LightGray)
            } else if (message.error == null) {
                Text(
                    if (message.stopped) "No output before stop." else "No output.",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = Carbon.Gray,
                )
            }
            message.error?.let { error ->
                if (message.text.isNotEmpty()) Spacer(Modifier.size(6.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(16.dp), tint = Carbon.White)
                    Spacer(Modifier.width(6.dp))
                    Text("Error: $error", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = Carbon.White)
                }
            }
            Spacer(Modifier.size(6.dp))
            val meta = buildList {
                if (message.stopped) add("Stopped")
                add(message.stats?.let(::statsLine) ?: "Stats unavailable (not reported)")
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
        }
    }
}

@Composable
private fun StreamingItem(streaming: StreamingMessage) {
    ModelSurface {
        Column(Modifier.padding(12.dp)) {
            if (streaming.text.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Carbon.LightGray)
                    Spacer(Modifier.width(8.dp))
                    Text("Waiting for the first token…", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
                }
            } else {
                Text(streaming.text, style = MaterialTheme.typography.bodyMedium, color = Carbon.LightGray)
                Spacer(Modifier.size(6.dp))
                Text("Generating…", style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
            }
        }
    }
}

// ---- Input ----------------------------------------------------------------------------------

@Composable
private fun InputBar(
    conversation: Conversation?,
    engineState: EngineState,
    generating: Boolean,
    pending: List<Attachment>,
    importing: Boolean,
    recording: RecordingUi,
    buttons: AttachmentButtons,
    unsupportedPending: Set<AttachmentKind>,
    maxImages: Int,
    playback: AudioPlayback,
    onOpenImage: (String) -> Unit,
    onRemovePending: (Attachment) -> Unit,
    onImagesPicked: (List<String>) -> Unit,
    onCameraCaptured: (java.io.File) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    onMessage: (String) -> Unit,
    onSend: (String) -> Boolean,
    onStop: () -> Unit,
) {
    var input by rememberSaveable(conversation?.id) { mutableStateOf("") }
    val block = sendBlock(
        conversation, engineState, generating, input,
        hasAttachments = pending.isNotEmpty(),
        attachmentsBusy = importing || recording != RecordingUi.Idle,
        unsupportedAttachments = unsupportedPending.isNotEmpty(),
    )
    ModalityNotes(buttons.notes)
    if (unsupportedPending.isNotEmpty()) {
        val what = unsupportedPending.joinToString(" and ") { if (it == AttachmentKind.IMAGE) "images" else "audio" }
        ModalityNotes(listOf("The loaded model cannot take $what. Remove them to send."))
    }
    PendingAttachmentsRow(pending, importing, playback, onRemovePending, onOpenImage)
    if (recording != RecordingUi.Idle) {
        RecordingPanel(recording, onStop = onStopRecording, onCancel = onCancelRecording)
        return
    }
    if (buttons.any && conversation != null) {
        Box(Modifier.padding(horizontal = 4.dp)) {
            AttachmentButtonsRow(
                buttons = buttons,
                enabled = !generating,
                remainingImageSlots = remainingImageSlots(pending, maxImages),
                maxImages = maxImages,
                onImagesPicked = onImagesPicked,
                onCameraCaptured = onCameraCaptured,
                onStartRecording = onStartRecording,
                onMessage = onMessage,
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    when (block) {
                        SendBlock.NoConversation -> "Start a new chat first"
                        SendBlock.EngineNotReady -> "Load the chat's model to send"
                        SendBlock.ModelMismatch -> "Another model is loaded"
                        else -> if (pending.isNotEmpty()) "Message (optional)" else "Message"
                    },
                )
            },
            enabled = conversation != null,
            minLines = 1,
            maxLines = 6,
        )
        Spacer(Modifier.width(8.dp))
        if (generating) {
            FilledIconButton(onClick = onStop) { Icon(Icons.Filled.Stop, contentDescription = "Stop generating") }
        } else {
            FilledIconButton(onClick = { if (onSend(input)) input = "" }, enabled = block == null) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

// ---- Dialogs / sheets -----------------------------------------------------------------------

@Composable
private fun RenameConversationDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename conversation") },
        text = { OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true, label = { Text("Title") }) },
        confirmButton = { TextButton(onClick = { onConfirm(title) }, enabled = title.isNotBlank()) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
