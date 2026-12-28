package com.raystatic.captionsstudio.media

import android.content.Context
import android.net.Uri
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.NanoAvailability
import com.raystatic.captionsstudio.model.WordTiming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 100% On-Device Gemini Nano pipeline via Android AICore & ML Kit GenAI APIs:
 *   1. Decodes video audio offline into 16 kHz mono WAV ([PcmAudioDecoder]).
 *   2. Transcribes audio locally with word-level timestamps using ML Kit GenAI Speech Recognition
 *      in MODE_ADVANCED (powered by Gemini Nano via AICore).
 *   3. Converts recognized Hindi / mixed speech into natural Roman-script Hinglish and picks
 *      TOP | HERO | BOTTOM emphasis lines using on-device Gemini Nano Prompt API.
 */
object GeminiNanoTranscriber {

    data class RawTimedWord(
        val text: String,
        val startMs: Long,
    )

    suspend fun checkAvailability(): NanoAvailability = withContext(Dispatchers.IO) {
        var promptStatus = FeatureStatus.UNAVAILABLE
        var speechStatus = FeatureStatus.UNAVAILABLE
        var baseModel = ""
        val notes = mutableListOf<String>()

        val promptModel = try {
            Generation.getClient()
        } catch (t: Throwable) {
            notes += "Prompt init: ${t.message?.take(60)}"
            null
        }
        try {
            if (promptModel != null) {
                promptStatus = promptModel.checkStatus()
                if (promptStatus == FeatureStatus.AVAILABLE) {
                    baseModel = runCatching { promptModel.getBaseModelName() }.getOrDefault("")
                }
            }
        } catch (t: Throwable) {
            notes += "Prompt check: ${t.message?.take(60)}"
        } finally {
            runCatching { promptModel?.close() }
        }

        // Check MODE_ADVANCED first (Gemini Nano), then MODE_BASIC (on-device Speech Services)
        val probeConfigs = listOf(
            Locale.forLanguageTag("hi-IN") to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
            Locale.forLanguageTag("en-US") to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
            Locale.forLanguageTag("hi-IN") to SpeechRecognizerOptions.Mode.MODE_BASIC,
            Locale.forLanguageTag("en-US") to SpeechRecognizerOptions.Mode.MODE_BASIC,
        )
        var matchedSpeechMode = ""
        for ((loc, mode) in probeConfigs) {
            val rec = runCatching { createSpeechRecognizer(loc, mode) }.getOrNull() ?: continue
            try {
                val st = rec.checkStatus()
                if (st != FeatureStatus.UNAVAILABLE) {
                    speechStatus = st
                    val mTag = if (mode == SpeechRecognizerOptions.Mode.MODE_ADVANCED) "Nano" else "Basic"
                    matchedSpeechMode = "$mTag/${loc.toLanguageTag()}"
                    break
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.close() }
            }
        }

        val detail = listOfNotNull(
            baseModel.takeIf { it.isNotBlank() },
            matchedSpeechMode.takeIf { it.isNotBlank() },
            notes.firstOrNull(),
        ).joinToString(" · ")

        NanoAvailability(
            promptStatusLabel = statusLabel(promptStatus),
            speechStatusLabel = statusLabel(speechStatus),
            baseModelName = detail,
            isReadyOrDownloadable = promptStatus != FeatureStatus.UNAVAILABLE || speechStatus != FeatureStatus.UNAVAILABLE,
        )
    }

    suspend fun transcribeOnDevice(
        context: Context,
        videoUri: Uri,
        language: com.raystatic.captionsstudio.model.CaptionLanguage = com.raystatic.captionsstudio.model.CaptionLanguage.HINGLISH,
        onStep: (String) -> Unit,
    ): List<CaptionCue> = withContext(Dispatchers.IO) {
        onStep("Decoding audio offline to 16 kHz WAV...")
        val decoded = PcmAudioDecoder.decodeToMono16k(context, videoUri)
        val wavFile = File(context.cacheDir, "nano_audio_${System.currentTimeMillis()}.wav")
        PcmAudioDecoder.writeWavFile(wavFile, decoded.pcm16Mono, decoded.sampleRate)

        val promptModel = Generation.getClient()
        var speechRecognizer: SpeechRecognizer? = null

        try {
            // 1. Prepare on-device Speech Recognition (try MODE_ADVANCED Gemini Nano first, then MODE_BASIC fallback)
            onStep("Checking on-device Speech Recognition...")
            val candidateConfigs = listOf(
                Locale.forLanguageTag(language.speechLocaleTag) to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
                Locale.forLanguageTag("en-IN") to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
                Locale.forLanguageTag("en-US") to SpeechRecognizerOptions.Mode.MODE_ADVANCED,
                Locale.forLanguageTag(language.speechLocaleTag) to SpeechRecognizerOptions.Mode.MODE_BASIC,
                Locale.forLanguageTag("en-US") to SpeechRecognizerOptions.Mode.MODE_BASIC,
            ).distinct()

            var selectedLocale = Locale.forLanguageTag(language.speechLocaleTag)
            var sr: SpeechRecognizer? = null
            var srStatus = FeatureStatus.UNAVAILABLE

            for ((loc, mode) in candidateConfigs) {
                val candidate = createSpeechRecognizer(loc, mode)
                val st = runCatching { candidate.checkStatus() }.getOrDefault(FeatureStatus.UNAVAILABLE)
                if (st != FeatureStatus.UNAVAILABLE) {
                    sr = candidate
                    srStatus = st
                    selectedLocale = loc
                    break
                } else {
                    runCatching { candidate.close() }
                }
            }
            speechRecognizer = sr

            when (srStatus) {
                FeatureStatus.UNAVAILABLE -> throw IllegalStateException(
                    "On-device GenAI Speech Recognition returned UNAVAILABLE on ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE}). " +
                        "Check Play Store updates for AICore & Speech Services by Google, ensure bootloader is locked, or switch to Gemini Cloud API."
                )
                FeatureStatus.DOWNLOADABLE -> {
                    onStep("Downloading on-device Speech model (${selectedLocale.toLanguageTag()})...")
                    sr!!.download().collect { ds ->
                        when (ds) {
                            is DownloadStatus.DownloadStarted -> onStep("Downloading Speech model (${ds.bytesToDownload / (1024 * 1024)} MB)...")
                            is DownloadStatus.DownloadProgress -> onStep("Downloading Speech model (${ds.totalBytesDownloaded / (1024 * 1024)} MB)...")
                            DownloadStatus.DownloadCompleted -> onStep("On-device Speech model downloaded.")
                            is DownloadStatus.DownloadFailed -> throw IllegalStateException("Speech model download failed: ${ds.e.message}", ds.e)
                        }
                    }
                }
                FeatureStatus.DOWNLOADING -> onStep("Waiting for Speech model download...")
                FeatureStatus.AVAILABLE -> Unit
            }

            // 2. Run on-device transcription per detected speech chunk using Mode.ONE_SHOT
            //    (AudioSource.fromFile uses Mode.ONE_SHOT, which requires enableWordTiming = false).
            //    Chunking by PCM speech intervals gives accurate phrase-level timestamps offline!
            val activeSr = sr!!
            val chunks = groupSpeechIntervalsForAsr(decoded.speechIntervals, decoded.durationMs)
            val rawPhrases = mutableListOf<TimedPhrase>()

            for ((chunkIdx, iv) in chunks.withIndex()) {
                onStep("Transcribing locally (${chunkIdx + 1}/${chunks.size}) · ${selectedLocale.toLanguageTag()}...")
                val padStartMs = (iv.startMs - 140L).coerceAtLeast(0L)
                val padEndMs = (iv.endMs + 160L).coerceAtMost(decoded.durationMs)
                val startSample = ((padStartMs * decoded.sampleRate) / 1000L).toInt().coerceIn(0, decoded.pcm16Mono.lastIndex.coerceAtLeast(0))
                val endSample = ((padEndMs * decoded.sampleRate) / 1000L).toInt().coerceIn(startSample, decoded.pcm16Mono.size)
                if (endSample - startSample < decoded.sampleRate / 10) continue

                val sliceSamples = decoded.pcm16Mono.copyOfRange(startSample, endSample)
                val chunkFile = File(context.cacheDir, "nano_chunk_${chunkIdx}_${System.currentTimeMillis()}.wav")
                try {
                    PcmAudioDecoder.writeWavFile(chunkFile, sliceSamples, decoded.sampleRate)
                    val chunkText = recognizeChunkOneShot(activeSr, chunkFile)
                    if (chunkText.isNotBlank()) {
                        rawPhrases += TimedPhrase(
                            startMs = iv.startMs,
                            endMs = iv.endMs,
                            words = GeminiTranscriber.distributeWords(chunkText, iv.startMs, iv.endMs),
                        )
                    }
                } finally {
                    chunkFile.delete()
                }
            }

            if (rawPhrases.isEmpty()) {
                // Fallback: single pass over the full WAV file if energy chunks yielded no text
                onStep("Transcribing full audio locally (${selectedLocale.toLanguageTag()})...")
                val fullText = recognizeChunkOneShot(activeSr, wavFile)
                if (fullText.isBlank()) {
                    throw IllegalStateException("No speech recognized locally from audio.")
                }
                rawPhrases += alignPlainTextToIntervals(fullText, decoded.speechIntervals, decoded.durationMs)
            }

            // 3. Prepare on-device Gemini Nano Prompt API to convert to crisp Hinglish + hero lines
            //    (falls back to offline DevanagariToHinglish transliterator if Prompt API is unavailable!)
            val nanoReady = ensurePromptModelReady(promptModel, onStep)

            rawPhrases.mapIndexed { idx, phrase ->
                val rawText = phrase.words.joinToString(" ") { it.text }
                val (top, hero, bottom) = if (nanoReady) {
                    onStep("Gemini Nano formatting ${language.label} (${idx + 1}/${rawPhrases.size})...")
                    formatPhraseWithGeminiNano(promptModel, rawText, language)
                } else {
                    val converted = if (language == com.raystatic.captionsstudio.model.CaptionLanguage.HINGLISH ||
                        language == com.raystatic.captionsstudio.model.CaptionLanguage.AUTO
                    ) {
                        DevanagariToHinglish.transliterate(rawText)
                    } else {
                        rawText
                    }
                    GeminiTranscriber.splitIntoEditorialLines(converted)
                }

                val formattedFull = listOf(top, hero, bottom).filter { it.isNotBlank() }.joinToString(" ")
                val finalWords = if (phrase.words.size == formattedFull.split(Regex("\\s+")).size) {
                    val tokens = formattedFull.split(Regex("\\s+"))
                    phrase.words.mapIndexed { i, w -> w.copy(text = tokens[i]) }
                } else {
                    GeminiTranscriber.distributeWords(formattedFull, phrase.startMs, phrase.endMs)
                }

                CaptionCue(
                    id = idx + 1,
                    startMs = phrase.startMs,
                    endMs = phrase.endMs,
                    topLine = top,
                    heroLine = hero,
                    bottomLine = bottom,
                    words = finalWords,
                )
            }
        } finally {
            wavFile.delete()
            runCatching { speechRecognizer?.close() }
            runCatching { promptModel.close() }
        }
    }

    private suspend fun recognizeChunkOneShot(
        sr: SpeechRecognizer,
        wavFile: File,
    ): String {
        val segments = mutableListOf<String>()
        var lastPartial = ""
        val audioSource = AudioSource.fromFile(wavFile)
        try {
            val request = speechRecognizerRequest {
                this.audioSource = audioSource
                recognitionOptions {
                    enableWordTiming = false
                }
            }
            sr.startRecognition(request).collect { response ->
                when (response) {
                    is SpeechRecognizerResponse.PartialTextResponse -> {
                        if (response.text.isNotBlank()) lastPartial = response.text.trim()
                    }
                    is SpeechRecognizerResponse.FinalTextResponse -> {
                        if (response.text.isNotBlank()) segments += response.text.trim()
                    }
                    is SpeechRecognizerResponse.ErrorResponse -> {
                        // Treat no-speech-in-chunk gracefully so remaining chunks still succeed
                        val msg = response.e.message.orEmpty()
                        if (!msg.contains("no speech", ignoreCase = true) && !msg.contains("no match", ignoreCase = true)) {
                            throw IllegalStateException("On-device speech error: $msg", response.e)
                        }
                    }
                    SpeechRecognizerResponse.CompletedResponse -> Unit
                    is SpeechRecognizerResponse.AudioLevelResponse -> Unit
                }
            }
        } finally {
            runCatching { audioSource.close() }
        }
        return segments.joinToString(" ").ifBlank { lastPartial }.trim()
    }

    internal fun groupSpeechIntervalsForAsr(
        intervals: List<PcmAudioDecoder.SpeechInterval>,
        durationMs: Long,
    ): List<PcmAudioDecoder.SpeechInterval> {
        if (intervals.isEmpty()) {
            // Split into clean 4s windows if audio was continuous/loud
            val out = mutableListOf<PcmAudioDecoder.SpeechInterval>()
            var t = 0L
            while (t < durationMs) {
                val end = minOf(t + 4000L, durationMs)
                if (end - t >= 400L) out += PcmAudioDecoder.SpeechInterval(t, end)
                t = end
            }
            return out
        }
        // Keep intervals within 0.5s..4.5s for punchy short-form caption cards
        val result = mutableListOf<PcmAudioDecoder.SpeechInterval>()
        for (iv in intervals) {
            val dur = iv.endMs - iv.startMs
            if (dur <= 4500L) {
                // Merge tiny <600ms fragments with previous if close (<350ms) and combined <= 3.8s
                val prev = result.lastOrNull()
                if (prev != null && dur < 650L && (iv.startMs - prev.endMs) < 350L && (iv.endMs - prev.startMs) <= 3800L) {
                    result[result.lastIndex] = PcmAudioDecoder.SpeechInterval(prev.startMs, iv.endMs)
                } else {
                    result += iv
                }
            } else {
                // Sub-split long continuous speech runs into ~3.0s caption cards
                var s = iv.startMs
                while (s < iv.endMs) {
                    val e = minOf(s + 3000L, iv.endMs)
                    if (e - s >= 350L) result += PcmAudioDecoder.SpeechInterval(s, e)
                    s = e
                }
            }
        }
        return result
    }

    private fun createSpeechRecognizer(
        locale: Locale,
        mode: Int = SpeechRecognizerOptions.Mode.MODE_ADVANCED,
    ): SpeechRecognizer {
        val opts = speechRecognizerOptions {
            this.locale = locale
            preferredMode = mode
        }
        return SpeechRecognition.getClient(opts)
    }

    private suspend fun ensurePromptModelReady(
        model: GenerativeModel,
        onStep: (String) -> Unit,
    ): Boolean {
        return try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> true
                FeatureStatus.DOWNLOADABLE -> {
                    onStep("Downloading Gemini Nano weights via AICore...")
                    var ok = false
                    model.download().collect { ds ->
                        when (ds) {
                            is DownloadStatus.DownloadStarted -> onStep("Downloading Gemini Nano (${ds.bytesToDownload / (1024 * 1024)} MB)...")
                            is DownloadStatus.DownloadProgress -> onStep("Downloading Gemini Nano (${ds.totalBytesDownloaded / (1024 * 1024)} MB)...")
                            DownloadStatus.DownloadCompleted -> ok = true
                            is DownloadStatus.DownloadFailed -> ok = false
                        }
                    }
                    ok
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun formatPhraseWithGeminiNano(
        model: GenerativeModel,
        rawPhrase: String,
        language: com.raystatic.captionsstudio.model.CaptionLanguage,
    ): Triple<String, String, String> {
        val prompt = """
            Format this short spoken phrase into ${language.promptDescription}.
            Split the exact words in order into 3 parts separated by | :
            TOP | HERO | BOTTOM
            where HERO is the 1 to 3 most impactful words to highlight in yellow (TOP and BOTTOM can be empty).
            Return ONLY the single line `TOP | HERO | BOTTOM` with no extra explanation.

            Phrase: $rawPhrase
        """.trimIndent()

        return try {
            val response = model.generateContent(prompt)
            val text = response.candidates.firstOrNull()?.text.orEmpty()
            parsePipeSplit(text, fallbackPhrase = rawPhrase)
        } catch (_: Throwable) {
            GeminiTranscriber.splitIntoEditorialLines(rawPhrase)
        }
    }

    internal fun parsePipeSplit(modelOutput: String, fallbackPhrase: String): Triple<String, String, String> {
        val line = modelOutput.lineSequence()
            .map { it.trim().removePrefix("`").removeSuffix("`").trim() }
            .firstOrNull { it.contains("|") }
            ?: return GeminiTranscriber.splitIntoEditorialLines(fallbackPhrase)

        val parts = line.split("|").map { it.trim() }
        if (parts.size < 2) return GeminiTranscriber.splitIntoEditorialLines(fallbackPhrase)

        val top = parts.getOrNull(0).orEmpty()
        val hero = parts.getOrNull(1).orEmpty()
        val bottom = parts.getOrNull(2).orEmpty()

        return if (hero.isBlank() && top.isBlank()) {
            GeminiTranscriber.splitIntoEditorialLines(fallbackPhrase)
        } else if (hero.isBlank()) {
            Triple("", top, bottom)
        } else {
            Triple(top, hero, bottom)
        }
    }

    internal data class TimedPhrase(
        val startMs: Long,
        val endMs: Long,
        val words: List<WordTiming>,
    )

    internal fun groupWordsIntoPhrases(
        rawWords: List<RawTimedWord>,
        videoDurationMs: Long,
        pauseSplitMs: Long = 450L,
        maxWordsPerPhrase: Int = 7,
    ): List<TimedPhrase> {
        if (rawWords.isEmpty()) return emptyList()

        // Convert start timestamps into WordTiming ranges
        val timedWords = rawWords.mapIndexed { i, w ->
            val nextStart = rawWords.getOrNull(i + 1)?.startMs
            val estEnd = if (nextStart != null && nextStart > w.startMs) {
                minOf(nextStart, w.startMs + 550L)
            } else {
                minOf(videoDurationMs.coerceAtLeast(w.startMs + 300L), w.startMs + 420L)
            }
            WordTiming(w.text, w.startMs, estEnd.coerceAtLeast(w.startMs + 80L))
        }

        val phrases = mutableListOf<TimedPhrase>()
        val bucket = mutableListOf<WordTiming>()
        for (w in timedWords) {
            val gap = if (bucket.isNotEmpty()) w.startMs - bucket.last().endMs else 0L
            val span = if (bucket.isNotEmpty()) w.endMs - bucket.first().startMs else 0L
            val endsSentence = bucket.lastOrNull()?.text?.let {
                it.endsWith(".") || it.endsWith("?") || it.endsWith("!") || it.endsWith("।")
            } == true

            if (bucket.isNotEmpty() && (gap >= pauseSplitMs || bucket.size >= maxWordsPerPhrase || span > 3200L || endsSentence)) {
                phrases += TimedPhrase(bucket.first().startMs, bucket.last().endMs + 120L, bucket.toList())
                bucket.clear()
            }
            bucket += w
        }
        if (bucket.isNotEmpty()) {
            val end = minOf(videoDurationMs.coerceAtLeast(bucket.last().endMs), bucket.last().endMs + 220L)
            phrases += TimedPhrase(bucket.first().startMs, end, bucket.toList())
        }
        return phrases
    }

    private fun alignPlainTextToIntervals(
        fullText: String,
        intervals: List<PcmAudioDecoder.SpeechInterval>,
        durationMs: Long,
    ): List<TimedPhrase> {
        val tokens = fullText.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val usable = intervals.ifEmpty {
            listOf(PcmAudioDecoder.SpeechInterval(200L, durationMs.coerceAtLeast(2000L)))
        }
        val totalIntervalMs = usable.sumOf { (it.endMs - it.startMs).coerceAtLeast(200L) }.toDouble()
        var wordCursor = 0
        val out = mutableListOf<TimedPhrase>()
        for ((idx, iv) in usable.withIndex()) {
            if (wordCursor >= tokens.size) break
            val weight = (iv.endMs - iv.startMs).coerceAtLeast(200L) / totalIntervalMs
            val count = if (idx == usable.lastIndex) {
                tokens.size - wordCursor
            } else {
                (tokens.size * weight).toInt().coerceIn(1, tokens.size - wordCursor)
            }
            val sliceText = tokens.subList(wordCursor, wordCursor + count).joinToString(" ")
            wordCursor += count
            out += TimedPhrase(
                startMs = iv.startMs,
                endMs = iv.endMs,
                words = GeminiTranscriber.distributeWords(sliceText, iv.startMs, iv.endMs),
            )
        }
        return out
    }

    private fun statusLabel(status: Int): String = when (status) {
        FeatureStatus.AVAILABLE -> "Available"
        FeatureStatus.DOWNLOADABLE -> "Downloadable"
        FeatureStatus.DOWNLOADING -> "Downloading"
        else -> "Unavailable"
    }
}
