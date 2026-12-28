package com.raystatic.captionsstudio.media

import android.util.Base64
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.WordTiming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object GeminiTranscriber {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Serializable
    internal data class RawCueResponse(
        val cues: List<RawCue> = emptyList(),
    )

    @Serializable
    internal data class RawCue(
        val startSec: Double = 0.0,
        val endSec: Double = 0.0,
        val topLine: String = "",
        val heroLine: String = "",
        val bottomLine: String = "",
        val words: List<RawWord> = emptyList(),
    )

    @Serializable
    internal data class RawWord(
        val text: String = "",
        val startSec: Double = 0.0,
        val endSec: Double = 0.0,
    )

    /**
     * Transcribes a Hindi / Hinglish voiceover audio file via Gemini API into structured
     * Hinglish caption cues with word-level timestamps and hero punchline emphasis.
     */
    suspend fun transcribeToHinglish(
        audioFile: File,
        apiKey: String,
        model: String,
        language: com.raystatic.captionsstudio.model.CaptionLanguage = com.raystatic.captionsstudio.model.CaptionLanguage.HINGLISH,
    ): List<CaptionCue> = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Add your Gemini API key in Settings first." }
        require(audioFile.exists() && audioFile.length() > 0) { "Audio file is empty." }

        val audioBase64 = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
        val prompt = """
            Listen carefully to this voiceover audio and produce tightly timed
            short-form video captions written in ${language.promptDescription}.

            Rules:
            - Break speech into punchy short-form caption cards (1.2 to 3.5 seconds each, 2 to 8 words max).
            - Keep English words spelled accurately in English (e.g., "squat", "knee sleeves", "rep", "180 kg").
            - Split each card into up to 3 display lines matching viral reel typography:
              * topLine: short setup words (0-4 words, optional)
              * heroLine: the punchy emphasis/key phrase (1-4 words, required)
              * bottomLine: short trailing words (0-3 words, optional)
              Together `topLine + heroLine + bottomLine` MUST equal the exact spoken words of that card in order.
            - Provide accurate word-level `startSec` and `endSec` for every word in the card.
            - Never invent speech during silence.

            Return ONLY valid JSON with this exact shape:
            {
              "cues": [
                {
                  "startSec": 0.74,
                  "endSec": 1.88,
                  "topLine": "Toh",
                  "heroLine": "Kaise Hain Sab?",
                  "bottomLine": "",
                  "words": [
                    {"text": "Toh", "startSec": 0.74, "endSec": 0.88},
                    {"text": "Kaise", "startSec": 0.88, "endSec": 1.12},
                    {"text": "Hain", "startSec": 1.12, "endSec": 1.28},
                    {"text": "Sab?", "startSec": 1.28, "endSec": 1.54}
                  ]
                }
              ]
            }
        """.trimIndent()

        val requestBody = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                        add(buildJsonObject {
                            put("inline_data", buildJsonObject {
                                put("mime_type", "audio/mp4")
                                put("data", audioBase64)
                            })
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseMimeType", "application/json")
                put("temperature", 0.2)
            })
        }.toString()

        val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }

        try {
            conn.outputStream.use { it.write(requestBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Gemini API error ($code): ${body.take(300)}")
            }
            val parsedText = extractCandidateText(body)
            parseCuesJson(parsedText)
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractCandidateText(responseBody: String): String {
        val root = json.parseToJsonElement(responseBody).jsonObject
        val candidates = root["candidates"]?.jsonArray
            ?: throw IllegalStateException("No candidates returned by Gemini API.")
        val first = candidates.firstOrNull()?.jsonObject
            ?: throw IllegalStateException("Empty candidates array from Gemini API.")
        val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray
            ?: throw IllegalStateException("Missing content parts in Gemini response.")
        return parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
            ?: throw IllegalStateException("Missing text payload in Gemini response.")
    }

    fun parseCuesJson(rawJson: String): List<CaptionCue> {
        val cleaned = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val decoded = json.decodeFromString<RawCueResponse>(cleaned)
        return decoded.cues.mapIndexedNotNull { idx, raw ->
            val startMs = (raw.startSec * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = (raw.endSec * 1000.0).toLong().coerceAtLeast(startMs + 250L)
            val top = raw.topLine.trim()
            val hero = raw.heroLine.trim().ifBlank { top }
            val bottom = raw.bottomLine.trim()
            if (hero.isBlank() && top.isBlank() && bottom.isBlank()) return@mapIndexedNotNull null

            val words = if (raw.words.isNotEmpty()) {
                raw.words.map { w ->
                    val ws = (w.startSec * 1000.0).toLong().coerceIn(startMs, endMs)
                    val we = (w.endSec * 1000.0).toLong().coerceIn(ws + 40L, endMs.coerceAtLeast(ws + 40L))
                    WordTiming(w.text.trim(), ws, we)
                }
            } else {
                distributeWords(listOf(top, hero, bottom).filter { it.isNotBlank() }.joinToString(" "), startMs, endMs)
            }

            CaptionCue(
                id = idx + 1,
                startMs = startMs,
                endMs = endMs,
                topLine = if (raw.heroLine.isBlank()) "" else top,
                heroLine = hero,
                bottomLine = bottom,
                words = words,
            )
        }
    }

    /**
     * Offline SRT parser so the user can import/edit captions without any network call.
     */
    fun parseSrt(srtText: String): List<CaptionCue> {
        val blocks = srtText.trim().replace("\r\n", "\n").split(Regex("\n\\s*\n"))
        val result = mutableListOf<CaptionCue>()
        val timeRegex = Regex("""(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})""")

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val timeLineIndex = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeLineIndex < 0 || timeLineIndex + 1 >= lines.size) continue

            val match = timeRegex.find(lines[timeLineIndex]) ?: continue
            val startMs = toMillis(match.groupValues[1], match.groupValues[2], match.groupValues[3], match.groupValues[4])
            val endMs = toMillis(match.groupValues[5], match.groupValues[6], match.groupValues[7], match.groupValues[8])
                .coerceAtLeast(startMs + 250L)

            val captionText = lines.drop(timeLineIndex + 1).joinToString(" ").replace(Regex("\\s+"), " ").trim()
            if (captionText.isBlank()) continue
            val (top, hero, bottom) = splitIntoEditorialLines(captionText)
            result += CaptionCue(
                id = result.size + 1,
                startMs = startMs,
                endMs = endMs,
                topLine = top,
                heroLine = hero,
                bottomLine = bottom,
                words = distributeWords(captionText, startMs, endMs),
            )
        }
        return result
    }

    fun splitIntoEditorialLines(sentence: String): Triple<String, String, String> {
        val tokens = sentence.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            tokens.size <= 2 -> Triple("", tokens.joinToString(" "), "")
            tokens.size <= 4 -> Triple(tokens.first(), tokens.drop(1).joinToString(" "), "")
            tokens.size <= 6 -> {
                val split = tokens.size / 2
                Triple(tokens.take(split).joinToString(" "), tokens.drop(split).joinToString(" "), "")
            }
            else -> {
                val topCount = (tokens.size / 3).coerceAtLeast(2)
                val heroCount = (tokens.size / 3).coerceAtLeast(2)
                Triple(
                    tokens.take(topCount).joinToString(" "),
                    tokens.drop(topCount).take(heroCount).joinToString(" "),
                    tokens.drop(topCount + heroCount).joinToString(" "),
                )
            }
        }
    }

    fun distributeWords(text: String, startMs: Long, endMs: Long): List<WordTiming> {
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val span = (endMs - startMs).coerceAtLeast(200L)
        val totalChars = tokens.sumOf { it.length.coerceAtLeast(2) }.toFloat()
        var cursor = startMs
        return tokens.mapIndexed { idx, token ->
            val weight = token.length.coerceAtLeast(2) / totalChars
            val dur = if (idx == tokens.lastIndex) {
                (endMs - cursor).coerceAtLeast(60L)
            } else {
                (span * weight).toLong().coerceAtLeast(60L)
            }
            val wEnd = (cursor + dur).coerceAtMost(endMs)
            WordTiming(token, cursor, wEnd).also { cursor = wEnd }
        }
    }

    private fun toMillis(h: String, m: String, s: String, ms: String): Long =
        h.toLong() * 3_600_000L + m.toLong() * 60_000L + s.toLong() * 1_000L + ms.toLong()

    /**
     * Built-in sample Hinglish cues so the user can test all 5 presets immediately on any video.
     */
    fun sampleHinglishCues(durationMs: Long): List<CaptionCue> {
        val d = durationMs.coerceAtLeast(10_000L)
        val step = (d / 5L).coerceAtMost(2800L)
        val samples = listOf(
            Triple("Toh", "Kaise Hain Sab?", ""),
            Triple("Aaj tha Monday, matlab", "Leg Day", ""),
            Triple("Liya", "170 kg", "ke saath"),
            Triple("Jiske do clean reps", "Bohot Easily", "aa gaye"),
            Triple("Aur ab milte hain", "Next Lift Mein", ""),
        )
        return samples.mapIndexed { i, (top, hero, bottom) ->
            val s = (i * step + 300L).coerceAtMost(d - 500L)
            val e = ((i + 1) * step).coerceAtMost(d)
            val full = listOf(top, hero, bottom).filter { it.isNotBlank() }.joinToString(" ")
            CaptionCue(
                id = i + 1,
                startMs = s,
                endMs = e,
                topLine = top,
                heroLine = hero,
                bottomLine = bottom,
                words = distributeWords(full, s, e),
            )
        }
    }
}
