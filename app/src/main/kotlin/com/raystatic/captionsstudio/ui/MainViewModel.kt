package com.raystatic.captionsstudio.ui

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.raystatic.captionsstudio.data.SettingsStore
import com.raystatic.captionsstudio.media.AudioExtractor
import com.raystatic.captionsstudio.media.GeminiNanoTranscriber
import com.raystatic.captionsstudio.media.GeminiTranscriber
import com.raystatic.captionsstudio.media.SubjectPlacementAnalyzer
import com.raystatic.captionsstudio.media.VideoExporter
import com.raystatic.captionsstudio.model.AnchorZone
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.CaptionLanguage
import com.raystatic.captionsstudio.model.CaptionPreset
import com.raystatic.captionsstudio.model.ExportState
import com.raystatic.captionsstudio.model.NanoAvailability
import com.raystatic.captionsstudio.model.TranscriptionEngine
import com.raystatic.captionsstudio.model.TranscriptionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val videoUri: Uri? = null,
    val videoWidth: Int = 1080,
    val videoHeight: Int = 1920,
    val durationMs: Long = 0L,
    val selectedPreset: CaptionPreset = CaptionPreset.GYM_DYNAMIC,
    val selectedLanguage: CaptionLanguage = CaptionLanguage.HINGLISH,
    val selectedEngine: TranscriptionEngine = TranscriptionEngine.GEMINI_NANO_ON_DEVICE,
    val nanoAvailability: NanoAvailability = NanoAvailability(),
    val cues: List<CaptionCue> = emptyList(),
    val transcriptionState: TranscriptionState = TranscriptionState.Idle,
    val exportState: ExportState = ExportState.Idle,
    val apiKeyConfigured: Boolean = false,
    val geminiApiKey: String = "",
    val geminiModel: String = SettingsStore.DEFAULT_MODEL,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settings = SettingsStore(application)

    private val _uiState = MutableStateFlow(
        MainUiState(
            apiKeyConfigured = settings.geminiApiKey.isNotBlank(),
            geminiApiKey = settings.geminiApiKey,
            geminiModel = settings.geminiModel,
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        refreshNanoStatus()
    }

    fun refreshNanoStatus() {
        viewModelScope.launch {
            val availability = GeminiNanoTranscriber.checkAvailability()
            _uiState.update { it.copy(nanoAvailability = availability) }
        }
    }

    fun selectEngine(engine: TranscriptionEngine) {
        _uiState.update { it.copy(selectedEngine = engine) }
    }

    fun selectLanguage(language: CaptionLanguage) {
        _uiState.update { it.copy(selectedLanguage = language) }
    }

    fun saveSettings(apiKey: String, model: String) {
        settings.geminiApiKey = apiKey
        settings.geminiModel = model
        _uiState.update {
            it.copy(
                geminiApiKey = settings.geminiApiKey,
                geminiModel = settings.geminiModel,
                apiKeyConfigured = settings.geminiApiKey.isNotBlank(),
            )
        }
    }

    fun onVideoSelected(uri: Uri) {
        viewModelScope.launch {
            val (w, h, dur) = readVideoInfo(uri)
            _uiState.update {
                it.copy(
                    videoUri = uri,
                    videoWidth = w,
                    videoHeight = h,
                    durationMs = dur,
                    cues = emptyList(),
                    transcriptionState = TranscriptionState.Idle,
                    exportState = ExportState.Idle,
                )
            }
        }
    }

    fun selectPreset(preset: CaptionPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
    }

    fun loadDemoCues() {
        val state = _uiState.value
        val uri = state.videoUri ?: return
        val demo = GeminiTranscriber.sampleHinglishCues(state.durationMs.coerceAtLeast(12_000L))
        _uiState.update {
            it.copy(
                cues = demo,
                transcriptionState = TranscriptionState.Ready("Loaded ${demo.size} sample Hinglish cues"),
            )
        }
        runSubjectPlacementScan(uri, demo)
    }

    fun importSrtOffline(srtText: String) {
        val parsed = GeminiTranscriber.parseSrt(srtText)
        if (parsed.isEmpty()) {
            _uiState.update {
                it.copy(transcriptionState = TranscriptionState.Error("Could not parse any cues from SRT text."))
            }
            return
        }
        _uiState.update {
            it.copy(
                cues = parsed,
                transcriptionState = TranscriptionState.Ready("Imported ${parsed.size} cues offline"),
            )
        }
        _uiState.value.videoUri?.let { uri ->
            runSubjectPlacementScan(uri, parsed)
        }
    }

    fun transcribe() {
        when (_uiState.value.selectedEngine) {
            TranscriptionEngine.GEMINI_NANO_ON_DEVICE -> transcribeWithGeminiNano()
            TranscriptionEngine.GEMINI_CLOUD_API -> transcribeWithGeminiCloud()
        }
    }

    fun transcribeWithGeminiNano() {
        val state = _uiState.value
        val uri = state.videoUri ?: return

        viewModelScope.launch {
            try {
                val cues = GeminiNanoTranscriber.transcribeOnDevice(
                    context = getApplication(),
                    videoUri = uri,
                    language = state.selectedLanguage,
                ) { step ->
                    _uiState.update { it.copy(transcriptionState = TranscriptionState.Running(step)) }
                }

                _uiState.update {
                    it.copy(
                        cues = cues,
                        transcriptionState = TranscriptionState.Running("Scanning subject positions offline (0/${cues.size})..."),
                    )
                }
                val placed = SubjectPlacementAnalyzer.analyzeAndPlaceCues(
                    context = getApplication(),
                    videoUri = uri,
                    cues = cues,
                ) { done, total ->
                    _uiState.update {
                        it.copy(transcriptionState = TranscriptionState.Running("Scanning subject positions offline ($done/$total)..."))
                    }
                }
                refreshNanoStatus()
                _uiState.update {
                    it.copy(
                        cues = placed,
                        transcriptionState = TranscriptionState.Ready("On-device Gemini Nano generated ${placed.size} Hinglish cues"),
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(transcriptionState = TranscriptionState.Error(t.message ?: "On-device Gemini Nano failed"))
                }
            }
        }
    }

    fun transcribeWithGeminiCloud() {
        val state = _uiState.value
        val uri = state.videoUri ?: return
        val apiKey = settings.geminiApiKey
        if (apiKey.isBlank()) {
            _uiState.update {
                it.copy(transcriptionState = TranscriptionState.Error("Add your Gemini API key in Settings (gear icon) first."))
            }
            return
        }

        viewModelScope.launch {
            var audioFile: java.io.File? = null
            try {
                _uiState.update { it.copy(transcriptionState = TranscriptionState.Running("Extracting audio track on-device...")) }
                audioFile = AudioExtractor.extractAudioM4a(getApplication(), uri)

                _uiState.update { it.copy(transcriptionState = TranscriptionState.Running("Transcribing to ${state.selectedLanguage.label} via Gemini...")) }
                val cues = GeminiTranscriber.transcribeToHinglish(
                    audioFile = audioFile,
                    apiKey = apiKey,
                    model = settings.geminiModel,
                    language = state.selectedLanguage,
                )
                if (cues.isEmpty()) {
                    _uiState.update { it.copy(transcriptionState = TranscriptionState.Error("No speech detected in audio.")) }
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        cues = cues,
                        transcriptionState = TranscriptionState.Running("Scanning subject positions offline (0/${cues.size})..."),
                    )
                }
                val placed = SubjectPlacementAnalyzer.analyzeAndPlaceCues(
                    context = getApplication(),
                    videoUri = uri,
                    cues = cues,
                ) { done, total ->
                    _uiState.update {
                        it.copy(transcriptionState = TranscriptionState.Running("Scanning subject positions offline ($done/$total)..."))
                    }
                }
                _uiState.update {
                    it.copy(
                        cues = placed,
                        transcriptionState = TranscriptionState.Ready("${placed.size} Hinglish cues ready with smart placement"),
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(transcriptionState = TranscriptionState.Error(t.message ?: "Transcription failed"))
                }
            } finally {
                audioFile?.delete()
            }
        }
    }

    fun rescanSubjectPlacement() {
        val state = _uiState.value
        val uri = state.videoUri ?: return
        if (state.cues.isEmpty()) return
        runSubjectPlacementScan(uri, state.cues)
    }

    private fun runSubjectPlacementScan(uri: Uri, cues: List<CaptionCue>) {
        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(transcriptionState = TranscriptionState.Running("Scanning subjects offline (0/${cues.size})..."))
                }
                val placed = SubjectPlacementAnalyzer.analyzeAndPlaceCues(
                    context = getApplication(),
                    videoUri = uri,
                    cues = cues,
                ) { done, total ->
                    _uiState.update {
                        it.copy(transcriptionState = TranscriptionState.Running("Scanning subjects offline ($done/$total)..."))
                    }
                }
                _uiState.update {
                    it.copy(
                        cues = placed,
                        transcriptionState = TranscriptionState.Ready("Updated smart subject-aware placement for ${placed.size} cues"),
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(transcriptionState = TranscriptionState.Error(t.message ?: "Subject scan failed"))
                }
            }
        }
    }

    fun updateCue(cueId: Int, topLine: String, heroLine: String, bottomLine: String, zone: AnchorZone) {
        _uiState.update { state ->
            val updated = state.cues.map { c ->
                if (c.id != cueId) c else {
                    val full = listOf(topLine.trim(), heroLine.trim(), bottomLine.trim())
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                    c.copy(
                        topLine = topLine.trim(),
                        heroLine = heroLine.trim(),
                        bottomLine = bottomLine.trim(),
                        words = GeminiTranscriber.distributeWords(full, c.startMs, c.endMs),
                        manualZone = zone,
                    )
                }
            }
            state.copy(cues = updated)
        }
    }

    fun exportVideo() {
        val state = _uiState.value
        val uri = state.videoUri ?: return
        if (state.cues.isEmpty()) {
            _uiState.update {
                it.copy(exportState = ExportState.Error("Generate or import captions before exporting."))
            }
            return
        }

        viewModelScope.launch {
            try {
                _uiState.update { it.copy(exportState = ExportState.Exporting(0, "Starting 4K HDR export...")) }
                val output = VideoExporter.exportToGallery(
                    context = getApplication(),
                    inputUri = uri,
                    cues = state.cues,
                    preset = state.selectedPreset,
                ) { pct ->
                    _uiState.update {
                        it.copy(exportState = ExportState.Exporting(pct, "Burning captions ($pct%)..."))
                    }
                }
                _uiState.update {
                    it.copy(
                        exportState = ExportState.Success(
                            galleryUri = output.galleryUri.toString(),
                            displayName = output.displayName,
                        )
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(exportState = ExportState.Error(t.message ?: "Export failed"))
                }
            }
        }
    }

    fun dismissExportState() {
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    private suspend fun readVideoInfo(uri: Uri): Triple<Int, Int, Long> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(getApplication(), uri)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val (w, h) = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
            Triple(w.coerceAtLeast(1), h.coerceAtLeast(1), dur)
        } catch (_: Throwable) {
            Triple(1080, 1920, 0L)
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }
}
