@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.edgedeck.app.feature.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edgedeck.app.feature.library.formatBytes
import com.edgedeck.app.feature.library.verdictLabel
import com.edgedeck.app.ui.components.MonoSegmentedControl
import com.edgedeck.app.ui.components.backendDisplayName
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.BackendKind
import com.edgedeck.domain.Conversation
import com.edgedeck.domain.EngineState
import com.edgedeck.domain.GenerationParams
import java.util.Locale
import kotlin.math.roundToInt

// ---- Top-bar model chip -----------------------------------------------------------------------

/** Compact outlined chip: loaded model name over "backend · state". Monochrome; error = bold + icon. */
@Composable
internal fun ModelChipButton(chip: ModelChip, onClick: () -> Unit, enabled: Boolean = true) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = Color.Transparent,
        contentColor = Carbon.White,
        border = BorderStroke(if (chip.error) 2.dp else 1.dp, Carbon.Slate),
        modifier = Modifier
            .widthIn(max = 148.dp)
            .semantics { contentDescription = "Model: ${chip.title}, ${chip.subtitle}. Switch model" },
    ) {
        Row(Modifier.padding(start = 8.dp, end = 2.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                chip.busy -> CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = Carbon.LightGray)
                chip.error -> Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(14.dp))
            }
            if (chip.busy || chip.error) Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    chip.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    chip.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (chip.error) FontWeight.Bold else FontWeight.Normal,
                    color = Carbon.LightGray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

// ---- Model quick switcher ---------------------------------------------------------------------

internal fun engineStateText(state: EngineState, modelName: (String) -> String): String = when (state) {
    EngineState.Idle -> "No model is loaded."
    is EngineState.Loading -> "Loading ${modelName(state.modelId)} on ${backendDisplayName(state.backend)}…"
    is EngineState.Ready -> "Ready: ${modelName(state.modelId)} on ${backendDisplayName(state.backend)}."
    is EngineState.Failed -> "Loading ${modelName(state.modelId)} on ${backendDisplayName(state.backend)} failed: ${state.message}. " +
        "No other backend was tried."
}

@Composable
internal fun ModelSwitcherSheet(
    rows: List<SwitcherRow>,
    engineState: EngineState,
    switchUi: SwitchUi,
    hasConversation: Boolean,
    generating: Boolean,
    loadInFlight: Boolean,
    modelName: (String) -> String,
    onSwitch: (modelId: String, backend: BackendKind?, target: SwitchTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Switch model", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Switching unloads the current model and loads the selected one with exactly the backend " +
                            "you pick. If it fails, the error is shown and no other backend is tried.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Carbon.Gray,
                    )
                    SwitchProgress(switchUi, engineState, modelName)
                }
            }
            if (rows.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "The library is empty. Import a .litertlm model in Library first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Carbon.LightGray,
                    )
                }
            }
            items(rows, key = { it.entry.id }) { row ->
                SwitcherRowCard(
                    row = row,
                    engineState = engineState,
                    hasConversation = hasConversation,
                    generating = generating,
                    loadInFlight = loadInFlight,
                    onSwitch = onSwitch,
                )
            }
        }
    }
}

@Composable
private fun SwitchProgress(switchUi: SwitchUi, engineState: EngineState, modelName: (String) -> String) {
    val busy = switchUi is SwitchUi.Unloading || switchUi is SwitchUi.Loading
    val text = when (switchUi) {
        SwitchUi.Idle -> return
        is SwitchUi.Unloading -> "Unloading the current model before loading ${modelName(switchUi.modelId)}…"
        is SwitchUi.Loading -> engineStateText(engineState, modelName).takeIf { engineState is EngineState.Loading }
            ?: "Loading ${modelName(switchUi.modelId)} on ${backendDisplayName(switchUi.backend)}…"
        is SwitchUi.Succeeded -> "Now using ${modelName(switchUi.modelId)} on ${backendDisplayName(switchUi.backend)}."
        is SwitchUi.Failed -> "Loading ${modelName(switchUi.modelId)} on ${backendDisplayName(switchUi.backend)} failed: " +
            "${switchUi.message}. No other backend was tried; pick a backend and switch again."
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Carbon.Graphite,
        border = BorderStroke(if (switchUi is SwitchUi.Failed) 2.dp else 1.dp, Carbon.Slate),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            when {
                busy -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Carbon.LightGray)
                switchUi is SwitchUi.Failed -> Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(16.dp), tint = Carbon.White)
            }
            if (busy || switchUi is SwitchUi.Failed) Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (switchUi is SwitchUi.Failed) FontWeight.SemiBold else FontWeight.Normal,
                color = Carbon.White,
            )
        }
    }
}

@Composable
private fun SwitcherRowCard(
    row: SwitcherRow,
    engineState: EngineState,
    hasConversation: Boolean,
    generating: Boolean,
    loadInFlight: Boolean,
    onSwitch: (String, BackendKind?, SwitchTarget) -> Unit,
) {
    var selected by rememberSaveable(row.entry.id, row.defaultBackend) {
        mutableStateOf(row.defaultBackend ?: row.rememberedBackend ?: BackendKind.CPU)
    }
    val choice = row.choice(selected)
    val plan = planSwitch(row, selected, engineState, generating, loadInFlight)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Carbon.Charcoal,
        border = BorderStroke(if (row.loaded) 2.dp else 1.dp, if (row.loaded) Carbon.LightGray else Carbon.Steel),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.entry.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = Carbon.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (row.loaded) {
                    Surface(shape = RoundedCornerShape(6.dp), color = Carbon.White, contentColor = Carbon.Black) {
                        Text(
                            "LOADED · ${shortBackendName(row.loadedBackend!!)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            val meta = buildList {
                add(formatBytes(row.entry.sizeBytes))
                if (row.isChatModel) add("This chat's model")
                add(row.rememberedBackend?.let { "Remembered: ${shortBackendName(it)}" } ?: "No remembered backend")
            }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)

            MonoSegmentedControl(
                options = BackendKind.entries.toList(),
                selected = selected,
                onSelect = { selected = it },
                label = ::shortBackendName,
            )
            val verdict = "${shortBackendName(selected)}: ${verdictLabel(choice?.verdict)}"
            Text(
                listOfNotNull(verdict, choice?.note, row.compatibilityError).joinToString(" — "),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (choice?.enabled == false) FontWeight.SemiBold else FontWeight.Normal,
                color = Carbon.LightGray,
            )
            val blocked = plan as? SwitchPlan.Blocked
            if (blocked != null && blocked.reason != choice?.note) {
                Text(blocked.reason, style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val switchLabel = when {
                    plan == SwitchPlan.BindOnly && hasConversation -> "Use for this chat"
                    plan == SwitchPlan.BindOnly -> "Start chat"
                    hasConversation -> "Switch"
                    else -> "Switch and start chat"
                }
                Button(
                    onClick = { onSwitch(row.entry.id, selected, SwitchTarget.THIS_CHAT) },
                    enabled = blocked == null,
                ) { Text(switchLabel) }
                if (hasConversation) {
                    OutlinedButton(
                        onClick = { onSwitch(row.entry.id, selected, SwitchTarget.NEW_CHAT) },
                        enabled = blocked == null,
                    ) { Text("New chat with this model") }
                }
            }
        }
    }
}

// ---- Generation parameters --------------------------------------------------------------------

internal enum class ParamsScope(val label: String) { THIS_CHAT("This chat"), MODEL_DEFAULTS("Model defaults") }

/**
 * Two scopes: "This chat" edits the params saved on the conversation (as before); "Model defaults"
 * edits the model's ModelSettings params / system prompt used for new chats with that model.
 */
@Composable
internal fun ParamsSheet(
    conversation: Conversation,
    modelName: String?,
    modelFileDefaults: String?,
    modelDefaultParams: GenerationParams,
    modelDefaultPrompt: String,
    modelDefaultsSource: ModelDefaultsSource,
    onDismiss: () -> Unit,
    onSaveChat: (GenerationParams, String) -> Unit,
    onSaveModelDefaults: ((GenerationParams, String) -> Unit)?,
    onResetModelDefaults: (() -> Unit)?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var scope by rememberSaveable(conversation.id) { mutableStateOf(ParamsScope.THIS_CHAT) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text("Generation parameters", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(8.dp))
            if (onSaveModelDefaults != null) {
                MonoSegmentedControl(
                    options = ParamsScope.entries.toList(),
                    selected = scope,
                    onSelect = { scope = it },
                    label = { it.label },
                )
                Spacer(Modifier.size(8.dp))
            }
            val effectiveScope = if (onSaveModelDefaults == null) ParamsScope.THIS_CHAT else scope
            when (effectiveScope) {
                ParamsScope.THIS_CHAT -> {
                    Text(
                        "This chat: saved on this conversation only. Changing them makes the engine rebuild the native " +
                            "conversation from this chat's history on the next message." +
                            if (onSaveModelDefaults == null) " This chat has no model yet, so model defaults cannot be edited here." else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = Carbon.Gray,
                    )
                    modelFileDefaults?.let { FileDefaultsLine(it) }
                    ParamsEditor(
                        stateKey = "chat-${conversation.id}",
                        initialParams = conversation.params,
                        initialPrompt = conversation.systemPrompt,
                        saveLabel = "Save for this chat",
                        onCancel = onDismiss,
                        onSave = onSaveChat,
                    )
                }
                ParamsScope.MODEL_DEFAULTS -> {
                    val name = modelName ?: "this model"
                    val reset = onResetModelDefaults
                    val resetAction: (@Composable () -> Unit)? =
                        if (modelDefaultsSource == ModelDefaultsSource.MODEL && reset != null) {
                            @Composable { TextButton(onClick = reset) { Text("Use global defaults") } }
                        } else {
                            null
                        }
                    Text(
                        "Model defaults: used for new chats with $name. Existing chats keep their own parameters. " +
                            when (modelDefaultsSource) {
                                ModelDefaultsSource.MODEL -> "Currently set for this model."
                                ModelDefaultsSource.GLOBAL -> "Not set for this model yet; showing the global defaults from Settings."
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = Carbon.Gray,
                    )
                    modelFileDefaults?.let { FileDefaultsLine(it) }
                    ParamsEditor(
                        stateKey = "model-${conversation.modelId}-${modelDefaultsSource.name}",
                        initialParams = modelDefaultParams,
                        initialPrompt = modelDefaultPrompt,
                        saveLabel = "Save model defaults",
                        onCancel = onDismiss,
                        onSave = onSaveModelDefaults!!,
                        extraAction = resetAction,
                    )
                }
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}

@Composable
private fun FileDefaultsLine(text: String) {
    Spacer(Modifier.size(4.dp))
    Text("Model file defaults: $text", style = MaterialTheme.typography.bodySmall, color = Carbon.Gray)
}

@Composable
private fun ParamsEditor(
    stateKey: String,
    initialParams: GenerationParams,
    initialPrompt: String,
    saveLabel: String,
    onCancel: () -> Unit,
    onSave: (GenerationParams, String) -> Unit,
    extraAction: (@Composable () -> Unit)? = null,
) {
    val p = initialParams
    var temperature by rememberSaveable(stateKey) { mutableFloatStateOf(p.temperature.toFloat()) }
    var topP by rememberSaveable(stateKey) { mutableFloatStateOf(p.topP.toFloat()) }
    var topKText by rememberSaveable(stateKey) { mutableStateOf(p.topK.toString()) }
    var seedText by rememberSaveable(stateKey) { mutableStateOf(p.seed.toString()) }
    var maxTokensText by rememberSaveable(stateKey) { mutableStateOf(p.maxOutputTokens?.toString() ?: "") }
    var systemPrompt by rememberSaveable(stateKey) { mutableStateOf(initialPrompt) }

    val topK = parseTopK(topKText)
    val seed = seedText.trim().toIntOrNull()
    val maxTokens = parseMaxOutputTokens(maxTokensText)
    val valid = topK != null && seed != null && maxTokens != null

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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        extraAction?.invoke()
        TextButton(onClick = onCancel) { Text("Cancel") }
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
        ) { Text(saveLabel) }
    }
}
