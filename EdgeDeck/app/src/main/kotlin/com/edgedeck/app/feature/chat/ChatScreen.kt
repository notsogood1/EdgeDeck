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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edgedeck.app.feature.library.formatEpoch
import com.edgedeck.app.ui.components.BackendStatusPanel
import com.edgedeck.app.ui.components.EdgeDeckTopBar
import com.edgedeck.app.ui.components.backendDisplayName
import com.edgedeck.app.ui.components.EmptyState
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.BackendStatus
import com.edgedeck.domain.ChatMessage
import com.edgedeck.domain.ChatRole
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationParams
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ChatScreen(conversationId: String?, onConversationChange: (String) -> Unit) {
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
                    preferredBackend = settings?.preferredBackend,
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
                        modifier = Modifier.weight(1f),
                    )
                }
                InputBar(
                    conversation = conversation,
                    engineState = engineState,
                    generating = generating,
                    onSend = vm::send,
                    onStop = vm::stop,
                )
            }
        }
    }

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
        val inspection = paramsTarget.modelId?.let { id -> models?.firstOrNull { it.id == id }?.inspection }
        ParamsSheet(
            conversation = paramsTarget,
            modelDefaults = inspection?.let { i ->
                listOfNotNull(
                    i.defaultTemperature?.let { "temperature %.2f".format(Locale.ROOT, it) },
                    i.defaultTopK?.let { "top-K $it" },
                    i.defaultTopP?.let { "top-P %.2f".format(Locale.ROOT, it) },
                ).joinToString(", ").ifEmpty { null }
            },
            onDismiss = { showParams = false },
            onSave = { params, system ->
                vm.saveParams(params, system)
                showParams = false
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
    preferredBackend: BackendKind?,
    loadInFlight: Boolean,
    generating: Boolean,
    onLoad: () -> Unit,
    onUseLoaded: () -> Unit,
) {
    if (banner == ChatBanner.None) {
        val ready = engineState as? EngineState.Ready ?: return
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(
                "Ready · ${modelName(ready.modelId)} on ${backendDisplayName(ready.backend)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            engineBackendStatus?.let { BackendStatusPanel(it, collapsible = true) }
        }
        return
    }
    val backendLabel = preferredBackend?.name ?: "preferred backend"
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
                    if (loadingAny) emptyList() else listOf("Load ${modelName(banner.modelId)} on $backendLabel" to onLoad)
                is ChatBanner.Mismatch -> buildList {
                    if (!loadingAny) add("Load ${modelName(banner.modelId)} on $backendLabel" to onLoad)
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

private fun describeEngine(state: EngineState, modelName: (String) -> String): String = when (state) {
    EngineState.Idle -> "No model is loaded."
    is EngineState.Loading -> "Loading ${modelName(state.modelId)} on ${backendDisplayName(state.backend)}…"
    is EngineState.Ready -> "Ready: ${modelName(state.modelId)} on ${backendDisplayName(state.backend)}."
    is EngineState.Failed -> "Loading ${modelName(state.modelId)} on ${backendDisplayName(state.backend)} failed: ${state.message}. " +
        "No other backend was tried."
}

private fun bannerText(banner: ChatBanner, state: EngineState, modelName: (String) -> String): String = when (banner) {
    ChatBanner.None -> ""
    ChatBanner.NoModel -> "${describeEngine(state, modelName)} Load a model in Library; a new chat uses the loaded model."
    is ChatBanner.WillUseLoaded -> "This chat has no model yet. It will use ${modelName(banner.loadedModelId)} " +
        "(loaded) when you send."
    is ChatBanner.ModelMissing -> "This chat's model (${banner.modelId}) is no longer in the library."
    is ChatBanner.NotReady -> "${describeEngine(state, modelName)} This chat uses ${modelName(banner.modelId)}."
    is ChatBanner.Mismatch -> "Loaded: ${modelName(banner.loaded.modelId)} on ${backendDisplayName(banner.loaded.backend)}. " +
        "This chat uses ${modelName(banner.modelId)}."
}

// ---- Messages -------------------------------------------------------------------------------

@Composable
private fun MessageList(conversation: Conversation, streaming: StreamingMessage?, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val messages = conversation.messages
    val total = messages.size + if (streaming != null) 1 else 0
    LaunchedEffect(conversation.id, total, streaming?.text?.length) {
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
        items(messages, key = { it.id }) { message -> MessageItem(message) }
        if (streaming != null) {
            item(key = streaming.messageId) { StreamingItem(streaming) }
        }
    }
}

@Composable
private fun MessageItem(message: ChatMessage) {
    when (message.role) {
        ChatRole.USER -> UserBubble(message.text)
        ChatRole.MODEL -> ModelBubble(message)
        ChatRole.SYSTEM -> Text(
            "System: ${message.text}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = Carbon.Graphite,
            contentColor = Carbon.White,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Carbon.White, modifier = Modifier.padding(12.dp))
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
    onSend: (String) -> Boolean,
    onStop: () -> Unit,
) {
    var input by rememberSaveable(conversation?.id) { mutableStateOf("") }
    val block = sendBlock(conversation, engineState, generating, input)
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
                        else -> "Message"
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

@Composable
private fun ParamsSheet(
    conversation: Conversation,
    modelDefaults: String?,
    onDismiss: () -> Unit,
    onSave: (GenerationParams, String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val p = conversation.params
    var temperature by rememberSaveable(conversation.id) { mutableFloatStateOf(p.temperature.toFloat()) }
    var topP by rememberSaveable(conversation.id) { mutableFloatStateOf(p.topP.toFloat()) }
    var topKText by rememberSaveable(conversation.id) { mutableStateOf(p.topK.toString()) }
    var seedText by rememberSaveable(conversation.id) { mutableStateOf(p.seed.toString()) }
    var maxTokensText by rememberSaveable(conversation.id) { mutableStateOf(p.maxOutputTokens?.toString() ?: "") }
    var systemPrompt by rememberSaveable(conversation.id) { mutableStateOf(conversation.systemPrompt) }

    val topK = parseTopK(topKText)
    val seed = seedText.trim().toIntOrNull()
    val maxTokens = parseMaxOutputTokens(maxTokensText)
    val valid = topK != null && seed != null && maxTokens != null

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text("Generation parameters", style = MaterialTheme.typography.titleMedium)
            Text(
                "Saved on this conversation. Changing them makes the engine rebuild the native conversation " +
                    "from this chat's history on the next message.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            modelDefaults?.let {
                Spacer(Modifier.size(4.dp))
                Text(
                    "Model file defaults: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(12.dp))

            Text("Temperature  %.2f".format(Locale.ROOT, temperature), style = MaterialTheme.typography.labelLarge)
            Slider(
                value = temperature,
                onValueChange = { temperature = (it * 20f).roundToInt() / 20f },
                valueRange = 0f..2f,
                steps = 39,
            )
            Text("Top-P  %.2f".format(Locale.ROOT, topP), style = MaterialTheme.typography.labelLarge)
            Slider(
                value = topP,
                onValueChange = { topP = (it * 20f).roundToInt() / 20f },
                valueRange = 0f..1f,
                steps = 19,
            )
            OutlinedTextField(
                value = topKText,
                onValueChange = { topKText = it },
                label = { Text("Top-K (1–1000)") },
                isError = topK == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = seedText,
                onValueChange = { seedText = it },
                label = { Text("Seed") },
                isError = seed == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = maxTokensText,
                onValueChange = { maxTokensText = it },
                label = { Text("Max output tokens") },
                supportingText = { Text("Blank = runtime default (1–32768)") },
                isError = maxTokens == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = systemPrompt,
                onValueChange = { systemPrompt = it },
                label = { Text("System prompt") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    enabled = valid,
                    onClick = {
                        val params = GenerationParams(
                            temperature = (temperature * 100f).roundToInt() / 100.0,
                            topK = topK!!,
                            topP = (topP * 100f).roundToInt() / 100.0,
                            seed = seed!!,
                            maxOutputTokens = maxTokens!!.value,
                        ).validated()
                        onSave(params, systemPrompt)
                    },
                ) { Text("Save") }
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}
