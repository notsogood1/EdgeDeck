package com.edgedeck.app.feature.chat

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.edgedeck.app.ui.theme.Carbon
import com.edgedeck.domain.Attachment
import com.edgedeck.domain.AttachmentKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* Chat attachment UI: input buttons (photo picker, camera, mic), pending chips, message thumbnails, audio playback. */

// ---- Audio playback -------------------------------------------------------------------------

/** Plays one attachment at a time with [MediaPlayer]; released when it leaves the composition. */
@Stable
class AudioPlayback {
    var playingPath: String? by mutableStateOf(null)
        private set
    var error: String? by mutableStateOf(null)
        private set
    private var player: MediaPlayer? = null

    fun toggle(path: String) {
        val wasPlaying = playingPath == path
        stop()
        if (wasPlaying) return
        error = null
        try {
            val p = MediaPlayer()
            p.setDataSource(path)
            p.setOnCompletionListener { stop() }
            p.setOnErrorListener { _, what, extra ->
                error = "Playback failed (MediaPlayer error $what/$extra)."
                stop()
                true
            }
            p.prepare()
            p.start()
            player = p
            playingPath = path
        } catch (t: Throwable) {
            error = "Playback failed: ${t.message ?: t::class.java.simpleName}"
            stop()
        }
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playingPath = null
    }
}

@Composable
fun rememberAudioPlayback(): AudioPlayback {
    val playback = remember { AudioPlayback() }
    DisposableEffect(playback) { onDispose { playback.stop() } }
    return playback
}

// ---- Images ---------------------------------------------------------------------------------

/** Decodes [path] off the main thread, subsampled to about [maxPx] on the long edge. */
@Composable
private fun rememberImage(path: String, maxPx: Int): State<ImageLoad> =
    produceState<ImageLoad>(ImageLoad.Loading, path, maxPx) {
        value = withContext(Dispatchers.IO) { decodeSampled(path, maxPx) }
    }

private sealed interface ImageLoad {
    data object Loading : ImageLoad
    data class Loaded(val bitmap: ImageBitmap) : ImageLoad
    data object Missing : ImageLoad
}

private fun decodeSampled(path: String, maxPx: Int): ImageLoad {
    val file = File(path)
    if (!file.isFile) return ImageLoad.Missing
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ImageLoad.Missing
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return ImageLoad.Missing
    return ImageLoad.Loaded(bitmap.asImageBitmap())
}

@Composable
fun ImageThumbnail(path: String, size: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val load by rememberImage(path, px)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(Carbon.Charcoal)
            .border(1.dp, Carbon.Steel, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        when (val l = load) {
            ImageLoad.Loading -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Carbon.LightGray)
            ImageLoad.Missing -> Icon(Icons.Outlined.BrokenImage, contentDescription = "Image file missing", tint = Carbon.Gray)
            is ImageLoad.Loaded -> Image(
                bitmap = l.bitmap,
                contentDescription = "Attached image",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Full-screen view of an attached image. */
@Composable
fun ImageViewerDialog(path: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val load by rememberImage(path, 4096)
        Box(Modifier.fillMaxSize().background(Carbon.Black), contentAlignment = Alignment.Center) {
            when (val l = load) {
                ImageLoad.Loading -> CircularProgressIndicator(color = Carbon.LightGray)
                ImageLoad.Missing -> Text("The image file is no longer on this device.", color = Carbon.LightGray)
                is ImageLoad.Loaded -> Image(
                    bitmap = l.bitmap,
                    contentDescription = "Attached image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().clickable(onClick = onDismiss),
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = Carbon.White)
            }
        }
    }
}

// ---- Audio chip -----------------------------------------------------------------------------

@Composable
fun AudioChip(
    attachment: Attachment,
    playing: Boolean,
    onToggle: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Carbon.Charcoal,
        contentColor = Carbon.LightGray,
        border = BorderStroke(1.dp, Carbon.Steel),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = if (onRemove == null) 10.dp else 0.dp)) {
            IconButton(onClick = onToggle, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (playing) "Stop audio" else "Play audio",
                    tint = Carbon.White,
                )
            }
            Text(
                "Audio " + (attachment.durationMs?.let(::formatClipDuration) ?: "length unknown"),
                style = MaterialTheme.typography.labelMedium,
                color = Carbon.LightGray,
            )
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove audio", tint = Carbon.LightGray, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

// ---- Pending attachments (above the input) --------------------------------------------------

@Composable
fun PendingAttachmentsRow(
    pending: List<Attachment>,
    importing: Boolean,
    playback: AudioPlayback,
    onRemove: (Attachment) -> Unit,
    onOpenImage: (String) -> Unit,
) {
    if (pending.isEmpty() && !importing) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        pending.forEach { a ->
            when (a.kind) {
                AttachmentKind.IMAGE -> Box {
                    ImageThumbnail(a.filePath, 64.dp, onClick = { onOpenImage(a.filePath) })
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Carbon.Black,
                        border = BorderStroke(1.dp, Carbon.Slate),
                        modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp).clickable {
                            if (playback.playingPath == a.filePath) playback.stop()
                            onRemove(a)
                        },
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove image", tint = Carbon.White, modifier = Modifier.padding(3.dp))
                    }
                }
                AttachmentKind.AUDIO -> AudioChip(
                    attachment = a,
                    playing = playback.playingPath == a.filePath,
                    onToggle = { playback.toggle(a.filePath) },
                    onRemove = {
                        if (playback.playingPath == a.filePath) playback.stop()
                        onRemove(a)
                    },
                )
            }
        }
        if (importing) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Carbon.LightGray)
        }
    }
}

// ---- Attachments inside a sent USER message -------------------------------------------------

@Composable
fun MessageAttachments(attachments: List<Attachment>, playback: AudioPlayback, onOpenImage: (String) -> Unit) {
    if (attachments.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val images = attachments.filter { it.kind == AttachmentKind.IMAGE }
        if (images.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                images.forEach { ImageThumbnail(it.filePath, 96.dp, onClick = { onOpenImage(it.filePath) }) }
            }
        }
        attachments.filter { it.kind == AttachmentKind.AUDIO }.forEach { a ->
            AudioChip(a, playing = playback.playingPath == a.filePath, onToggle = { playback.toggle(a.filePath) })
        }
    }
}

// ---- Notes about missing modalities --------------------------------------------------------

@Composable
fun ModalityNotes(notes: List<String>) {
    if (notes.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        notes.forEach { note ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Info, contentDescription = null, tint = Carbon.Gray, modifier = Modifier.size(14.dp).padding(top = 1.dp))
                Spacer(Modifier.width(6.dp))
                Text(note, style = MaterialTheme.typography.labelSmall, color = Carbon.Gray, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- Input buttons --------------------------------------------------------------------------

/**
 * Photo picker / camera / mic buttons. Only the buttons in [buttons] are shown. Camera and mic ask for their
 * runtime permission first; the photo picker needs none.
 */
@Composable
fun AttachmentButtonsRow(
    buttons: AttachmentButtons,
    enabled: Boolean,
    remainingImageSlots: Int,
    maxImages: Int,
    onImagesPicked: (List<String>) -> Unit,
    onCameraCaptured: (File) -> Unit,
    onStartRecording: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current

    // Photo picker (no permission). PickMultipleVisualMedia requires maxItems >= 2; one image uses PickVisualMedia.
    val multiContract = remember(maxImages) { ActivityResultContracts.PickMultipleVisualMedia(maxItems = maxImages.coerceAtLeast(2)) }
    val pickMany = rememberLauncherForActivityResult(multiContract) { uris: List<Uri> ->
        if (uris.isNotEmpty()) onImagesPicked(uris.map(Uri::toString))
    }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) onImagesPicked(listOf(uri.toString()))
    }

    // Camera: TakePicture into cacheDir/camera via the "<applicationId>.media" FileProvider.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = cameraPath?.let(::File)
        cameraPath = null
        if (file != null) {
            if (saved) onCameraCaptured(file) else file.delete()
        }
    }
    val launchCamera = {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.media", file)
            cameraPath = file.absolutePath
            takePicture.launch(uri)
        } catch (e: ActivityNotFoundException) {
            cameraPath = null
            onMessage("No camera app is available to take a photo.")
        } catch (e: IllegalArgumentException) {
            cameraPath = null
            onMessage("Could not prepare the camera file: ${e.message}")
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else onMessage("Camera permission was denied, so EdgeDeck cannot take a photo.")
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStartRecording() else onMessage("Microphone permission was denied, so EdgeDeck cannot record audio.")
    }

    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (buttons.photo) {
            IconButton(
                onClick = {
                    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    if (maxImages >= 2) pickMany.launch(request) else pickOne.launch(request)
                },
                enabled = enabled && buttons.photoEnabled && remainingImageSlots > 0,
            ) { Icon(Icons.Filled.PhotoLibrary, contentDescription = "Add photos") }
        }
        if (buttons.camera) {
            IconButton(
                onClick = { if (granted(Manifest.permission.CAMERA)) launchCamera() else cameraPermission.launch(Manifest.permission.CAMERA) },
                enabled = enabled && buttons.cameraEnabled && remainingImageSlots > 0,
            ) { Icon(Icons.Filled.PhotoCamera, contentDescription = "Take a photo") }
        }
        if (buttons.mic) {
            IconButton(
                onClick = {
                    if (granted(Manifest.permission.RECORD_AUDIO)) onStartRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = enabled && buttons.micEnabled,
            ) { Icon(Icons.Filled.Mic, contentDescription = "Record audio") }
        }
        if ((buttons.photo || buttons.camera) && !buttons.photoEnabled) {
            Text("Images off for this load", style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
        } else if (buttons.photo || buttons.camera) {
            Text(
                if (remainingImageSlots > 0) "$remainingImageSlots of $maxImages images left" else "Image limit reached ($maxImages)",
                style = MaterialTheme.typography.labelSmall,
                color = Carbon.Gray,
            )
        }
    }
}

/** True if the device reports any camera. */
@Composable
fun rememberHasCamera(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
}

// ---- Recorder panel -------------------------------------------------------------------------

@Composable
fun RecordingPanel(state: RecordingUi, onStop: () -> Unit, onCancel: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = Carbon.Graphite,
        border = BorderStroke(1.dp, Carbon.Slate),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is RecordingUi.Recording -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Mic, contentDescription = null, tint = Carbon.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Recording ${formatClipDuration(state.elapsedMs)} / ${formatClipDuration(MAX_RECORDING_MS)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Carbon.White,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { state.level },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = Carbon.White,
                        trackColor = Carbon.Steel,
                    )
                    Text("Input level (16 kHz mono)", style = MaterialTheme.typography.labelSmall, color = Carbon.Gray)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onStop) {
                            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stop and attach")
                        }
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                }
                RecordingUi.Saving -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Carbon.LightGray)
                    Spacer(Modifier.width(8.dp))
                    Text("Saving the clip…", style = MaterialTheme.typography.bodySmall, color = Carbon.LightGray)
                }
                RecordingUi.Idle -> Unit
            }
        }
    }
}
