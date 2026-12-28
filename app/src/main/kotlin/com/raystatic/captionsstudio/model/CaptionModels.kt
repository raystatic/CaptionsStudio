package com.raystatic.captionsstudio.model

import kotlinx.serialization.Serializable

enum class CaptionPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val tag: String,
    val supportsDynamicPlacement: Boolean = false,
) {
    GYM_DYNAMIC(
        id = "gym_dynamic",
        title = "Gym Dynamic",
        subtitle = "Bold all-caps yellow hero that moves into open space away from subjects",
        tag = "No-Overlap",
        supportsDynamicPlacement = true,
    ),
    TALKING_MINIMAL(
        id = "talking_minimal",
        title = "Talking Minimal",
        subtitle = "Small crisp 1-line max centered captions for talking-to-camera frames",
        tag = "1-Line Max",
    ),
    EDITORIAL_GOLD(
        id = "editorial_gold",
        title = "Editorial Gold",
        subtitle = "White bold setup line + warm gold italic serif punchline in lower-third",
        tag = "Two-Tone",
    ),
    BOLD_WORD_POP(
        id = "bold_word_pop",
        title = "Word Pop",
        subtitle = "High-energy 1–3 word centered bursts with active yellow word highlight",
        tag = "Hook",
    ),
    CLEAN_PILL(
        id = "clean_pill",
        title = "Clean Pill",
        subtitle = "Compact lower-third Hinglish captions on a soft translucent dark pill",
        tag = "Classic",
    ),
}

enum class AnchorZone(
    val label: String,
    val ax: Float,
    val ay: Float,
    val maxWidthFraction: Float,
) {
    AUTO("Auto", 0.50f, 0.72f, 0.84f),
    TOP_CENTER("Top", 0.50f, 0.15f, 0.84f),
    UPPER_LEFT("Top Left", 0.34f, 0.15f, 0.64f),
    UPPER_RIGHT("Top Right", 0.64f, 0.16f, 0.64f),
    MID_LEFT("Mid Left", 0.27f, 0.55f, 0.48f),
    LOWER_LEFT("Low Left", 0.30f, 0.77f, 0.56f),
    LOWER_RIGHT("Low Right", 0.64f, 0.78f, 0.64f),
    BOTTOM_CENTER("Bottom", 0.50f, 0.86f, 0.84f),
    LOWER_THIRD("Lower 3rd", 0.50f, 0.70f, 0.86f),
    CENTER("Center", 0.50f, 0.50f, 0.84f),
}

@Serializable
data class WordTiming(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

@Serializable
data class CaptionCue(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val topLine: String = "",
    val heroLine: String = "",
    val bottomLine: String = "",
    val words: List<WordTiming> = emptyList(),
    val manualZone: AnchorZone = AnchorZone.AUTO,
    val autoZone: AnchorZone = AnchorZone.LOWER_THIRD,
) {
    val fullText: String
        get() = listOf(topLine, heroLine, bottomLine)
            .filter { it.isNotBlank() }
            .joinToString(" ")

    val resolvedZone: AnchorZone
        get() = if (manualZone != AnchorZone.AUTO) manualZone else autoZone
}

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

enum class CaptionLanguage(
    val label: String,
    val promptDescription: String,
    val speechLocaleTag: String,
) {
    HINGLISH("Hinglish", "clean, natural conversational Hinglish (Roman script, never Devanagari, keeping English words spelled in English)", "hi-IN"),
    ENGLISH("English", "clean, natural English captions", "en-US"),
    HINDI("Hindi", "clean Hindi captions in Devanagari script", "hi-IN"),
    AUTO("Auto", "matching the spoken language naturally (using Roman Hinglish if Hindi + English are mixed)", "en-IN"),
}

enum class TranscriptionEngine(
    val title: String,
    val badge: String,
) {
    GEMINI_NANO_ON_DEVICE("Gemini Nano", "On-Device"),
    GEMINI_CLOUD_API("Gemini Cloud", "API Key"),
}

data class NanoAvailability(
    val promptStatusLabel: String = "Checking...",
    val speechStatusLabel: String = "Checking...",
    val baseModelName: String = "",
    val isReadyOrDownloadable: Boolean = true,
)

sealed interface TranscriptionState {
    data object Idle : TranscriptionState
    data class Running(val step: String) : TranscriptionState
    data class Ready(val message: String) : TranscriptionState
    data class Error(val message: String) : TranscriptionState
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Exporting(val progress: Int, val label: String) : ExportState
    data class Success(val galleryUri: String, val displayName: String) : ExportState
    data class Error(val message: String) : ExportState
}
