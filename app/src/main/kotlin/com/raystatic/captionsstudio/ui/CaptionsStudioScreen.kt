package com.raystatic.captionsstudio.ui

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.media3.common.PlaybackException
import com.raystatic.captionsstudio.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.raystatic.captionsstudio.model.AnchorZone
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.CaptionLanguage
import com.raystatic.captionsstudio.model.CaptionPreset
import com.raystatic.captionsstudio.model.ExportState
import com.raystatic.captionsstudio.model.TranscriptionEngine
import com.raystatic.captionsstudio.model.TranscriptionState
import com.raystatic.captionsstudio.render.CaptionFontStore
import com.raystatic.captionsstudio.render.CaptionRenderer
import com.raystatic.captionsstudio.ui.theme.ElectricYellow
import com.raystatic.captionsstudio.ui.theme.MutedText
import com.raystatic.captionsstudio.ui.theme.ObsidianBg
import com.raystatic.captionsstudio.ui.theme.OnYellow
import com.raystatic.captionsstudio.ui.theme.StudioSurface
import com.raystatic.captionsstudio.ui.theme.StudioSurfaceElevated
import kotlinx.coroutines.delay

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun CaptionsStudioScreen(vm: MainViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current

    val fontStore = remember(context) { CaptionFontStore(context.applicationContext) }
    val renderer = remember(fontStore) { CaptionRenderer(fontStore) }

    val player = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(state.videoUri) {
        val uri = state.videoUri
        if (uri != null) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            player.playWhenReady = true
        } else {
            player.stop()
            player.clearMediaItems()
        }
    }

    var currentPosMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var firstFrameRendered by remember(state.videoUri) { mutableStateOf(false) }
    var playerErrorMsg by remember(state.videoUri) { mutableStateOf<String?>(null) }
    var previewThumb by remember(state.videoUri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(state.videoUri) {
        val uri = state.videoUri ?: return@LaunchedEffect
        previewThumb = withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                r.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: r.getFrameAtTime(0L)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { r.release() }
            }
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onPlayerError(error: PlaybackException) {
                playerErrorMsg = "Preview playback error: ${error.errorCodeName}"
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, state.videoUri) {
        while (true) {
            isPlaying = player.isPlaying
            currentPosMs = player.currentPosition.coerceAtLeast(0L)
            delay(33L) // ~30 fps smooth preview overlay sync
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) vm.onVideoSelected(uri)
    }

    var showSettings by remember { mutableStateOf(false) }
    var showSrtDialog by remember { mutableStateOf(false) }
    var editingCue by remember { mutableStateOf<CaptionCue?>(null) }

    Scaffold(
        containerColor = ObsidianBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ObsidianBg),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Captions", fontWeight = FontWeight.Black, fontSize = 20.sp, color = Color.White)
                        Text(" Studio", fontWeight = FontWeight.Black, fontSize = 20.sp, color = ElectricYellow)
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = if (state.apiKeyConfigured) Color.White else ElectricYellow,
                        )
                    }
                    Button(
                        onClick = { vm.exportVideo() },
                        enabled = state.videoUri != null && state.cues.isNotEmpty() && state.exportState !is ExportState.Exporting,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricYellow, contentColor = OnYellow),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(end = 10.dp),
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            // 1. Video Preview Canvas with Live Caption Overlay
            item {
                VideoPreviewCard(
                    state = state,
                    player = player,
                    renderer = renderer,
                    currentPosMs = currentPosMs,
                    isPlaying = isPlaying,
                    firstFrameRendered = firstFrameRendered,
                    previewThumb = previewThumb,
                    playerErrorMsg = playerErrorMsg,
                    onPickVideo = {
                        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    },
                    onTogglePlay = {
                        if (player.isPlaying) player.pause() else player.play()
                    },
                    onSeek = { ms ->
                        player.seekTo(ms)
                        currentPosMs = ms
                    },
                )
            }

            // 2. Engine Selector (On-Device Gemini Nano vs Cloud Gemini) + Action Bar
            if (state.videoUri != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Engine toggle row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TranscriptionEngine.entries.forEach { engine ->
                                val isSel = state.selectedEngine == engine
                                Surface(
                                    onClick = { vm.selectEngine(engine) },
                                    color = if (isSel) StudioSurfaceElevated else StudioSurface,
                                    border = BorderStroke(
                                        width = if (isSel) 1.5.dp else 1.dp,
                                        color = if (isSel) ElectricYellow else Color(0xFF262B3A),
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            engine.title,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSel) Color.White else MutedText,
                                        )
                                        Text(
                                            engine.badge,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (isSel) ElectricYellow else MutedText,
                                        )
                                    }
                                }
                            }
                        }

                        if (state.selectedEngine == TranscriptionEngine.GEMINI_NANO_ON_DEVICE) {
                            val na = state.nanoAvailability
                            val modelSuffix = if (na.baseModelName.isNotBlank()) " · ${na.baseModelName}" else ""
                            Text(
                                "AICore Nano: Prompt ${na.promptStatusLabel} · Speech ${na.speechStatusLabel}$modelSuffix",
                                fontSize = 11.sp,
                                color = MutedText,
                            )
                        }

                        // Caption language chips (Hinglish, English, Hindi, Auto)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(CaptionLanguage.entries) { lang ->
                                FilterChip(
                                    selected = state.selectedLanguage == lang,
                                    onClick = { vm.selectLanguage(lang) },
                                    label = { Text(lang.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val needsKey = state.selectedEngine == TranscriptionEngine.GEMINI_CLOUD_API && !state.apiKeyConfigured
                            Button(
                                onClick = {
                                    if (needsKey) showSettings = true else vm.transcribe()
                                },
                                enabled = state.transcriptionState !is TranscriptionState.Running,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricYellow,
                                    contentColor = OnYellow,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        needsKey -> "Set Gemini Key"
                                        state.selectedEngine == TranscriptionEngine.GEMINI_NANO_ON_DEVICE -> "Run Gemini Nano"
                                        else -> "Run Gemini Cloud"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }

                            OutlinedButton(
                                onClick = { vm.rescanSubjectPlacement() },
                                enabled = state.cues.isNotEmpty() && state.transcriptionState !is TranscriptionState.Running,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Avoid Subject", fontSize = 12.sp)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { showSrtDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Paste SRT (Offline)", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { vm.loadDemoCues() },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Load Sample Cues", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Rounded.VideoLibrary, contentDescription = "Change Video", modifier = Modifier.size(16.dp))
                            }
                        }

                        // Status banner
                        when (val ts = state.transcriptionState) {
                            is TranscriptionState.Running -> {
                                Surface(
                                    color = StudioSurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = ElectricYellow,
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(ts.step, fontSize = 13.sp, color = Color.White)
                                    }
                                }
                            }
                            is TranscriptionState.Error -> {
                                Surface(
                                    color = Color(0xFF3A181C),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        ts.message,
                                        color = Color(0xFFFFA8B0),
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                            is TranscriptionState.Ready -> {
                                Text(ts.message, fontSize = 12.sp, color = ElectricYellow)
                            }
                            TranscriptionState.Idle -> Unit
                        }
                    }
                }
            }

            // 3. Five Caption Style Presets
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Caption Style (${CaptionPreset.entries.size} Presets)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color.White,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(CaptionPreset.entries) { preset ->
                            val selected = preset == state.selectedPreset
                            Card(
                                onClick = { vm.selectPreset(preset) },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) StudioSurfaceElevated else StudioSurface,
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) ElectricYellow else Color(0xFF262B3A),
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.width(168.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Surface(
                                        color = if (selected) ElectricYellow else Color(0xFF252A38),
                                        shape = RoundedCornerShape(6.dp),
                                    ) {
                                        Text(
                                            preset.tag.uppercase(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            color = if (selected) OnYellow else MutedText,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        preset.title,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                    )
                                    Text(
                                        preset.subtitle,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        color = MutedText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Cue List / Inline Hinglish Editor
            if (state.cues.isNotEmpty()) {
                item {
                    Text(
                        "Caption Cues (${state.cues.size}) — Tap to seek or edit",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color.White,
                    )
                }
                items(state.cues, key = { it.id }) { cue ->
                    val isActive = currentPosMs in cue.startMs until cue.endMs
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isActive) StudioSurfaceElevated else StudioSurface,
                        ),
                        border = BorderStroke(1.dp, if (isActive) ElectricYellow else Color(0xFF232836)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                player.seekTo(cue.startMs + 50L)
                                currentPosMs = cue.startMs + 50L
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        "${formatTime(cue.startMs)} – ${formatTime(cue.endMs)}",
                                        fontSize = 11.sp,
                                        color = MutedText,
                                    )
                                    if (state.selectedPreset.supportsDynamicPlacement) {
                                        Surface(
                                            color = Color(0xFF242938),
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                cue.resolvedZone.label,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = ElectricYellow,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    cue.fullText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                                if (cue.heroLine.isNotBlank()) {
                                    Text(
                                        "Hero: ${cue.heroLine}",
                                        fontSize = 11.sp,
                                        color = ElectricYellow,
                                    )
                                }
                            }
                            IconButton(onClick = { editingCue = cue }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit cue", tint = MutedText)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            initialKey = state.geminiApiKey,
            initialModel = state.geminiModel,
            onDismiss = { showSettings = false },
            onSave = { key, model ->
                vm.saveSettings(key, model)
                showSettings = false
            },
        )
    }

    if (showSrtDialog) {
        SrtImportDialog(
            onDismiss = { showSrtDialog = false },
            onImport = { srt ->
                vm.importSrtOffline(srt)
                showSrtDialog = false
            },
        )
    }

    editingCue?.let { cue ->
        CueEditorDialog(
            cue = cue,
            showZonePicker = state.selectedPreset.supportsDynamicPlacement,
            onDismiss = { editingCue = null },
            onSave = { top, hero, bottom, zone ->
                vm.updateCue(cue.id, top, hero, bottom, zone)
                editingCue = null
            },
        )
    }

    when (val exp = state.exportState) {
        is ExportState.Exporting -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Exporting Original Quality", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(exp.label, fontSize = 13.sp, color = MutedText)
                        LinearProgressIndicator(
                            progress = { (exp.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = ElectricYellow,
                        )
                    }
                },
                confirmButton = {},
            )
        }
        is ExportState.Success -> {
            AlertDialog(
                onDismissRequest = { vm.dismissExportState() },
                icon = { Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = ElectricYellow, modifier = Modifier.size(32.dp)) },
                title = { Text("Saved to Gallery!", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Exported ${exp.displayName} to Movies/CaptionsStudio preserving original resolution and HDR.",
                        fontSize = 13.sp,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, Uri.parse(exp.galleryUri))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Captioned Video"))
                            vm.dismissExportState()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricYellow, contentColor = OnYellow),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.dismissExportState() }) { Text("Done") }
                },
            )
        }
        is ExportState.Error -> {
            AlertDialog(
                onDismissRequest = { vm.dismissExportState() },
                title = { Text("Export Failed", fontWeight = FontWeight.Bold) },
                text = { Text(exp.message, fontSize = 13.sp) },
                confirmButton = {
                    TextButton(onClick = { vm.dismissExportState() }) { Text("OK") }
                },
            )
        }
        ExportState.Idle -> Unit
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPreviewCard(
    state: MainUiState,
    player: ExoPlayer,
    renderer: CaptionRenderer,
    currentPosMs: Long,
    isPlaying: Boolean,
    firstFrameRendered: Boolean,
    previewThumb: Bitmap?,
    playerErrorMsg: String?,
    onPickVideo: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    if (state.videoUri == null) {
        Card(
            onClick = onPickVideo,
            colors = CardDefaults.cardColors(containerColor = StudioSurface),
            border = BorderStroke(1.dp, Color(0xFF282E40)),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    color = StudioSurfaceElevated,
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = ElectricYellow, modifier = Modifier.size(30.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Select a Video", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Pick any voiceover reel from your Pixel Gallery.\nPreserves 4K 60fps HDR quality on export.",
                    fontSize = 13.sp,
                    color = MutedText,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        return
    }

    val aspect = (state.videoWidth.toFloat() / state.videoHeight.toFloat()).coerceIn(0.5f, 1.8f)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .height(410.dp)
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .clickable { onTogglePlay() },
        ) {
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.player_texture_view, null, false) as PlayerView).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Crisp frame-0 fallback backdrop while ExoPlayer initializes HDR/4K surface
            if (!firstFrameRendered && previewThumb != null) {
                Image(
                    bitmap = previewThumb.asImageBitmap(),
                    contentDescription = "Video frame preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Live pixel-faithful caption preview overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    renderer.drawAtTime(
                        canvas = canvas.nativeCanvas,
                        width = size.width,
                        height = size.height,
                        timeMs = currentPosMs,
                        cues = state.cues,
                        preset = state.selectedPreset,
                    )
                }
            }

            if (playerErrorMsg != null) {
                Surface(
                    color = Color(0xCC3A181C),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                ) {
                    Text(
                        playerErrorMsg,
                        color = Color(0xFFFFB4BC),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            if (!isPlaying) {
                Surface(
                    color = Color(0x88000000),
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(56.dp),
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                }
            }
        }

        // Compact playback bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = Color.White,
                )
            }
            Text(formatTime(currentPosMs), fontSize = 11.sp, color = MutedText)
            Slider(
                value = if (state.durationMs > 0) (currentPosMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                onValueChange = { frac ->
                    if (state.durationMs > 0) onSeek((frac * state.durationMs).toLong())
                },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Text(formatTime(state.durationMs), fontSize = 11.sp, color = MutedText)
        }
    }
}

@Composable
private fun SettingsDialog(
    initialKey: String,
    initialModel: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var apiKey by remember { mutableStateOf(initialKey) }
    var model by remember { mutableStateOf(initialModel) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gemini Transcription Settings", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Stored locally on your Pixel only. Used strictly to transcribe your extracted audio track into timed Hinglish.",
                    fontSize = 12.sp,
                    color = MutedText,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Gemini API Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(apiKey, model) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricYellow, contentColor = OnYellow),
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun SrtImportDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    var srt by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import SRT Offline", fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = srt,
                onValueChange = { srt = it },
                label = { Text("Paste .srt subtitles here") },
                minLines = 6,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onImport(srt) },
                enabled = srt.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricYellow, contentColor = OnYellow),
            ) {
                Text("Import", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CueEditorDialog(
    cue: CaptionCue,
    showZonePicker: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String, AnchorZone) -> Unit,
) {
    var top by remember { mutableStateOf(cue.topLine) }
    var hero by remember { mutableStateOf(cue.heroLine) }
    var bottom by remember { mutableStateOf(cue.bottomLine) }
    var zone by remember { mutableStateOf(cue.manualZone) }

    val zoneChoices = listOf(
        AnchorZone.AUTO,
        AnchorZone.TOP_CENTER,
        AnchorZone.BOTTOM_CENTER,
        AnchorZone.UPPER_LEFT,
        AnchorZone.UPPER_RIGHT,
        AnchorZone.MID_LEFT,
        AnchorZone.LOWER_LEFT,
        AnchorZone.LOWER_RIGHT,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Cue (${formatTime(cue.startMs)})", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = top,
                    onValueChange = { top = it },
                    label = { Text("Top Setup Line (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = hero,
                    onValueChange = { hero = it },
                    label = { Text("Hero Highlight Phrase") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bottom,
                    onValueChange = { bottom = it },
                    label = { Text("Bottom Line (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showZonePicker) {
                    Text("Position Zone", fontSize = 12.sp, color = MutedText)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(zoneChoices) { z ->
                            FilterChip(
                                selected = zone == z,
                                onClick = { zone = z },
                                label = { Text(z.label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(top, hero, bottom, zone) },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricYellow, contentColor = OnYellow),
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (ms % 1000L) / 100L
    return "%d:%02d.%d".format(mins, secs, tenths)
}
