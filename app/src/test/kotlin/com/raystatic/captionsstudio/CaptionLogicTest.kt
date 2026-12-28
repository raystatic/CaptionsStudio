package com.raystatic.captionsstudio

import com.raystatic.captionsstudio.media.DevanagariToHinglish
import com.raystatic.captionsstudio.media.GeminiNanoTranscriber
import com.raystatic.captionsstudio.media.GeminiTranscriber
import com.raystatic.captionsstudio.media.SubjectPlacementAnalyzer
import com.raystatic.captionsstudio.model.AnchorZone
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.NormalizedBox
import com.raystatic.captionsstudio.render.CaptionRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionLogicTest {

    @Test
    fun parseCuesJson_parsesHinglishStructureAndWordTimings() {
        val sampleJson = """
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

        val cues = GeminiTranscriber.parseCuesJson(sampleJson)
        assertEquals(1, cues.size)
        assertEquals("Toh", cues[0].topLine)
        assertEquals("Kaise Hain Sab?", cues[0].heroLine)
        assertEquals(4, cues[0].words.size)
        assertEquals(740L, cues[0].startMs)
    }

    @Test
    fun parseSrt_parsesOfflineSubtitlesIntoEditorialLines() {
        val srt = """
            1
            00:00:02,020 --> 00:00:04,080
            Aaj tha Monday matlab Leg Day

            2
            00:00:04,200 --> 00:00:06,650
            Jiska matlab squat toh mandatory tha
        """.trimIndent()

        val cues = GeminiTranscriber.parseSrt(srt)
        assertEquals(2, cues.size)
        assertEquals(2020L, cues[0].startMs)
        assertEquals(4080L, cues[0].endMs)
        assertTrue(cues[0].heroLine.isNotBlank())
        assertTrue(cues[0].words.isNotEmpty())
    }

    @Test
    fun talkingMinimal_slicesLongCueToStrictSingleLine() {
        val text = "Maine apne naye knee sleeves try kare jo ki main pehli baar pehen raha tha"
        val cue = CaptionCue(
            id = 1,
            startMs = 0L,
            endMs = 4000L,
            heroLine = text,
            words = GeminiTranscriber.distributeWords(text, 0L, 4000L),
        )

        val slice = CaptionRenderer.selectSingleLineSlice(cue, timeMs = 1500L, maxChars = 28)
        assertTrue(slice.isNotEmpty())
        assertTrue(slice.joinToString(" ") { it.text }.length <= 28)
    }

    @Test
    fun subjectPlacement_avoidsSubjectInLowerHalfAndAlternates() {
        // Lifter sitting in middle-lower frame (y = 0.35..0.80)
        val lifterBox = NormalizedBox(left = 0.20f, top = 0.35f, right = 0.80f, bottom = 0.78f)
        val first = SubjectPlacementAnalyzer.chooseBestZone(
            subjectBox = lifterBox,
            previousZone = null,
            cueWordCount = 4,
        )
        // Must pick an open pocket outside y=0.35..0.78 (e.g. TOP_CENTER or BOTTOM_CENTER)
        assertTrue(first.ay < 0.30f || first.ay > 0.80f)

        val second = SubjectPlacementAnalyzer.chooseBestZone(
            subjectBox = lifterBox,
            previousZone = first,
            cueWordCount = 4,
        )
        assertNotEquals(first, second)
    }

    @Test
    fun geminiNano_pipeSplitParsesTopHeroBottom() {
        val (top, hero, bottom) = GeminiNanoTranscriber.parsePipeSplit(
            modelOutput = "Liya | 170 kg | ke saath",
            fallbackPhrase = "Liya 170 kg ke saath",
        )
        assertEquals("Liya", top)
        assertEquals("170 kg", hero)
        assertEquals("ke saath", bottom)
    }

    @Test
    fun geminiNano_groupWordsSplitsOnPauses() {
        val raw = listOf(
            GeminiNanoTranscriber.RawTimedWord("Toh", 700L),
            GeminiNanoTranscriber.RawTimedWord("kaise", 900L),
            GeminiNanoTranscriber.RawTimedWord("hain", 1100L),
            GeminiNanoTranscriber.RawTimedWord("sab?", 1300L),
            // 900ms pause before next sentence
            GeminiNanoTranscriber.RawTimedWord("Aaj", 2200L),
            GeminiNanoTranscriber.RawTimedWord("tha", 2400L),
            GeminiNanoTranscriber.RawTimedWord("Monday", 2600L),
        )
        val phrases = GeminiNanoTranscriber.groupWordsIntoPhrases(raw, videoDurationMs = 5000L)
        assertEquals(2, phrases.size)
        assertEquals(4, phrases[0].words.size)
        assertEquals(3, phrases[1].words.size)
    }

    @Test
    fun devanagariToHinglish_transliteratesHindiAndGymTermsOffline() {
        val out = DevanagariToHinglish.transliterate("तो कैसे हैं सब आज था मंडे मतलब लेग डे")
        assertEquals("toh kaise hain sab aaj tha Monday matlab leg day", out)
    }
}
