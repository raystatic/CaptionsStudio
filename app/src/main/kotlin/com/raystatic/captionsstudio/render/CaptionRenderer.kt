package com.raystatic.captionsstudio.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.CaptionPreset
import com.raystatic.captionsstudio.model.WordTiming
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Single-source-of-truth caption drawing engine used identically by both the live Compose
 * preview overlay and the Media3 Transformer 4K HDR export CanvasOverlay.
 */
class CaptionRenderer(private val fonts: CaptionFontStore) {

    private val fadeInMs = 150f
    private val fadeOutMs = 80f
    private val slideMs = 180f

    fun drawAtTime(
        canvas: Canvas,
        width: Float,
        height: Float,
        timeMs: Long,
        cues: List<CaptionCue>,
        preset: CaptionPreset,
    ) {
        val cue = cues.firstOrNull { timeMs in it.startMs until it.endMs } ?: return
        val fadeOut = if (cue.endMs - timeMs >= fadeOutMs) {
            1f
        } else {
            ((cue.endMs - timeMs) / fadeOutMs).coerceIn(0f, 1f)
        }

        // Scale typography cleanly relative to 1080px reference width (handles 720p, 1080p, 4K!)
        val scale = width / 1080f

        when (preset) {
            CaptionPreset.GYM_DYNAMIC -> drawGymDynamic(canvas, width, height, scale, timeMs, cue, fadeOut)
            CaptionPreset.TALKING_MINIMAL -> drawTalkingMinimal(canvas, width, height, scale, timeMs, cue, fadeOut)
            CaptionPreset.EDITORIAL_GOLD -> drawEditorialGold(canvas, width, height, scale, timeMs, cue, fadeOut)
            CaptionPreset.BOLD_WORD_POP -> drawBoldWordPop(canvas, width, height, scale, timeMs, cue, fadeOut)
            CaptionPreset.CLEAN_PILL -> drawCleanPill(canvas, width, height, scale, timeMs, cue, fadeOut)
        }
    }

    private fun drawGymDynamic(
        canvas: Canvas,
        width: Float,
        height: Float,
        scale: Float,
        timeMs: Long,
        cue: CaptionCue,
        fadeOut: Float,
    ) {
        val zone = cue.resolvedZone
        val maxW = width * zone.maxWidthFraction
        val slideProgress = easeOutCubic(((timeMs - cue.startMs) / slideMs).coerceIn(0f, 1f))
        val slideY = (1f - slideProgress) * 14f * scale

        val topText = cue.topLine.trim().uppercase()
        val heroText = cue.heroLine.trim().ifBlank { cue.fullText }.uppercase()
        val bottomText = cue.bottomLine.trim().uppercase()

        val smallPaint = makeTextPaint(fonts.poppinsBold, 40f * scale, Color.WHITE)
        val heroPaint = makeTextPaint(fonts.poppinsBlack, 102f * scale, Color.YELLOW)

        fitTextSize(smallPaint, topText, maxW, 24f * scale)
        fitTextSize(heroPaint, heroText, maxW, 48f * scale)
        val bottomPaint = makeTextPaint(fonts.poppinsBold, smallPaint.textSize, Color.WHITE)
        fitTextSize(bottomPaint, bottomText, maxW, 24f * scale)

        val topW = if (topText.isNotEmpty()) smallPaint.measureText(topText) else 0f
        val heroW = heroPaint.measureText(heroText)
        val botW = if (bottomText.isNotEmpty()) bottomPaint.measureText(bottomText) else 0f
        val blockW = max(heroW, max(topW, botW))

        val margin = width * 0.045f
        val cx = (zone.ax * width).coerceIn(margin + blockW / 2f, width - margin - blockW / 2f)
        val heroLeft = cx - heroW / 2f
        val heroRight = cx + heroW / 2f

        val smallH = lineHeight(smallPaint)
        val heroH = lineHeight(heroPaint)
        val gapOverlap = 12f * scale

        var totalH = heroH
        if (topText.isNotEmpty()) totalH += smallH - gapOverlap
        if (bottomText.isNotEmpty()) totalH += smallH - gapOverlap

        val topEdge = (zone.ay * height - totalH / 2f + slideY)
            .coerceIn(height * 0.08f, height * 0.93f - totalH)

        val wordTimings = alignWordsToLines(cue, listOf(topText, heroText, bottomText))
        var cursorY = topEdge

        if (topText.isNotEmpty()) {
            val x = if (topW <= heroW + 80f * scale) max(margin, heroLeft) else cx - topW / 2f
            drawWordsWithFade(
                canvas = canvas,
                words = wordTimings[0],
                paint = smallPaint,
                startX = x,
                baselineY = cursorY - smallPaint.fontMetrics.ascent,
                timeMs = timeMs,
                fadeOut = fadeOut,
                isYellowGradient = false,
                scale = scale,
            )
            cursorY += smallH - gapOverlap
        }

        drawWordsWithFade(
            canvas = canvas,
            words = wordTimings[1],
            paint = heroPaint,
            startX = heroLeft,
            baselineY = cursorY - heroPaint.fontMetrics.ascent,
            timeMs = timeMs,
            fadeOut = fadeOut,
            isYellowGradient = true,
            scale = scale,
        )
        cursorY += heroH - gapOverlap

        if (bottomText.isNotEmpty()) {
            val x = if (botW <= heroW + 80f * scale) {
                min(width - margin - botW, heroRight - botW)
            } else {
                cx - botW / 2f
            }
            drawWordsWithFade(
                canvas = canvas,
                words = wordTimings[2],
                paint = bottomPaint,
                startX = x,
                baselineY = cursorY - bottomPaint.fontMetrics.ascent,
                timeMs = timeMs,
                fadeOut = fadeOut,
                isYellowGradient = false,
                scale = scale,
            )
        }
    }

    /**
     * Talking-Head Minimal: strictly 1 line max, small crisp centered Hinglish caption.
     * Long cues are automatically chunked into short 1-line temporal slices so text never wraps.
     */
    private fun drawTalkingMinimal(
        canvas: Canvas,
        width: Float,
        height: Float,
        scale: Float,
        timeMs: Long,
        cue: CaptionCue,
        fadeOut: Float,
    ) {
        val slice = selectSingleLineSlice(cue, timeMs, maxChars = 28)
        if (slice.isEmpty()) return

        val text = slice.joinToString(" ") { it.text }
        val paint = makeTextPaint(fonts.poppinsSemiBold, 36f * scale, Color.WHITE)
        fitTextSize(paint, text, width * 0.84f, 24f * scale)

        val lineW = paint.measureText(text)
        val startX = (width - lineW) / 2f
        val baselineY = height * 0.56f

        drawWordsWithFade(
            canvas = canvas,
            words = slice,
            paint = paint,
            startX = startX,
            baselineY = baselineY,
            timeMs = timeMs,
            fadeOut = fadeOut,
            isYellowGradient = false,
            scale = scale,
        )
    }

    /**
     * Editorial Gold (Reference #1): crisp white Poppins Bold setup line +
     * larger warm-gold gradient Playfair Display Bold Italic punchline in lower-third.
     */
    private fun drawEditorialGold(
        canvas: Canvas,
        width: Float,
        height: Float,
        scale: Float,
        timeMs: Long,
        cue: CaptionCue,
        fadeOut: Float,
    ) {
        val line1 = cue.topLine.trim()
        val line2 = listOf(cue.heroLine.trim(), cue.bottomLine.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifBlank { cue.fullText }
            .toTitleCase()

        val maxW = width * 0.86f
        val p1 = makeTextPaint(fonts.poppinsBold, 40f * scale, Color.WHITE)
        val p2 = makeTextPaint(fonts.playfairBoldItalic, 70f * scale, Color.rgb(255, 200, 55))

        fitTextSize(p1, line1, maxW, 26f * scale)
        fitTextSize(p2, line2, maxW, 38f * scale)

        val wordTimings = alignWordsToLines(cue, listOf(line1, line2))
        val y1 = height * 0.665f

        if (line1.isNotEmpty()) {
            val w1 = p1.measureText(line1)
            drawWordsWithFade(
                canvas = canvas,
                words = wordTimings[0],
                paint = p1,
                startX = (width - w1) / 2f,
                baselineY = y1,
                timeMs = timeMs,
                fadeOut = fadeOut,
                isYellowGradient = false,
                scale = scale,
            )
        }

        val w2 = p2.measureText(line2)
        val y2 = if (line1.isNotEmpty()) y1 + lineHeight(p2) * 0.78f else height * 0.69f
        drawWordsWithFade(
            canvas = canvas,
            words = wordTimings[1],
            paint = p2,
            startX = (width - w2) / 2f,
            baselineY = y2,
            timeMs = timeMs,
            fadeOut = fadeOut,
            isYellowGradient = true,
            warmGold = true,
            scale = scale,
        )
    }

    /**
     * Bold Word Pop: high-energy 1–3 uppercase words centered with active-word electric yellow highlight.
     */
    private fun drawBoldWordPop(
        canvas: Canvas,
        width: Float,
        height: Float,
        scale: Float,
        timeMs: Long,
        cue: CaptionCue,
        fadeOut: Float,
    ) {
        val slice = selectSingleLineSlice(cue, timeMs, maxChars = 16, maxWords = 3)
        if (slice.isEmpty()) return

        val upperWords = slice.map { it.copy(text = it.text.uppercase()) }
        val full = upperWords.joinToString(" ") { it.text }
        val paint = makeTextPaint(fonts.poppinsBlack, 74f * scale, Color.WHITE)
        fitTextSize(paint, full, width * 0.86f, 40f * scale)

        val spaceW = paint.measureText(" ")
        val totalW = paint.measureText(full)
        var x = (width - totalW) / 2f
        val baselineY = height * 0.54f

        for (w in upperWords) {
            val isActive = timeMs in w.startMs..w.endMs
            val color = if (isActive) Color.rgb(255, 214, 0) else Color.WHITE
            val popScale = if (isActive) 1.06f else 1.0f
            val wordW = paint.measureText(w.text)

            canvas.save()
            canvas.scale(popScale, popScale, x + wordW / 2f, baselineY - paint.textSize * 0.35f)
            paint.shader = null
            paint.color = color
            paint.alpha = (255f * fadeOut).toInt().coerceIn(0, 255)
            paint.setShadowLayer(14f * scale, 0f, 5f * scale, Color.argb((220 * fadeOut).toInt(), 0, 0, 0))
            canvas.drawText(w.text, x, baselineY, paint)
            canvas.restore()

            x += wordW + spaceW
        }
    }

    /**
     * Clean Pill: classic compact lower-third Hinglish text inside a soft translucent dark pill.
     */
    private fun drawCleanPill(
        canvas: Canvas,
        width: Float,
        height: Float,
        scale: Float,
        timeMs: Long,
        cue: CaptionCue,
        fadeOut: Float,
    ) {
        val text = cue.fullText.trim()
        if (text.isEmpty()) return

        val paint = makeTextPaint(fonts.poppinsSemiBold, 34f * scale, Color.WHITE)
        val maxTextW = width * 0.78f
        val lines = wrapLines(text, paint, maxTextW, maxLines = 2)
        val widest = lines.maxOf { paint.measureText(it) }
        val lh = lineHeight(paint)
        val padX = 28f * scale
        val padY = 16f * scale
        val boxW = widest + padX * 2f
        val boxH = lh * lines.size + padY * 2f

        val left = (width - boxW) / 2f
        val bottom = height * 0.79f
        val top = bottom - boxH

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((178 * fadeOut).toInt().coerceIn(0, 255), 10, 12, 16)
        }
        val radius = 20f * scale
        canvas.drawRoundRect(RectF(left, top, left + boxW, bottom), radius, radius, bgPaint)

        paint.shader = null
        paint.color = Color.WHITE
        paint.alpha = (255 * fadeOut).toInt().coerceIn(0, 255)
        paint.clearShadowLayer()
        lines.forEachIndexed { idx, line ->
            val lw = paint.measureText(line)
            val lx = (width - lw) / 2f
            val ly = top + padY + idx * lh - paint.fontMetrics.ascent
            canvas.drawText(line, lx, ly, paint)
        }
    }

    private fun drawWordsWithFade(
        canvas: Canvas,
        words: List<WordTiming>,
        paint: Paint,
        startX: Float,
        baselineY: Float,
        timeMs: Long,
        fadeOut: Float,
        isYellowGradient: Boolean,
        warmGold: Boolean = false,
        scale: Float,
    ) {
        if (words.isEmpty()) return
        val spaceW = paint.measureText(" ")
        var x = startX
        val fm = paint.fontMetrics
        val topY = baselineY + fm.ascent
        val botY = baselineY + fm.descent

        val gradColors = if (warmGold) {
            intArrayOf(Color.rgb(255, 236, 132), Color.rgb(255, 196, 56), Color.rgb(236, 148, 22))
        } else {
            intArrayOf(Color.rgb(255, 234, 40), Color.rgb(255, 206, 12), Color.rgb(245, 174, 0))
        }

        for (w in words) {
            val wordW = paint.measureText(w.text)
            if (timeMs >= w.startMs) {
                val alphaF = easeOutCubic(((timeMs - w.startMs) / fadeInMs).coerceIn(0f, 1f)) * fadeOut
                val alphaInt = (alphaF * 255f).toInt().coerceIn(0, 255)
                if (alphaInt > 2) {
                    // Deep crisp drop shadow pass for readability on bright/dark video backgrounds
                    paint.shader = null
                    paint.color = Color.argb((alphaInt * 0.85f).toInt(), 0, 0, 0)
                    paint.setShadowLayer(16f * scale, 0f, 5f * scale, Color.argb((alphaInt * 0.90f).toInt(), 0, 0, 0))
                    canvas.drawText(w.text, x + 1.5f * scale, baselineY + 3f * scale, paint)

                    // Foreground fill pass
                    if (isYellowGradient) {
                        paint.shader = LinearGradient(
                            0f, topY, 0f, botY,
                            gradColors, floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                        paint.setShadowLayer(
                            18f * scale, 0f, 0f,
                            Color.argb((alphaInt * 0.42f).toInt(), 255, 195, 20),
                        )
                    } else {
                        paint.shader = null
                        paint.color = Color.WHITE
                        paint.setShadowLayer(
                            10f * scale, 0f, 3f * scale,
                            Color.argb((alphaInt * 0.80f).toInt(), 0, 0, 0),
                        )
                    }
                    paint.alpha = alphaInt
                    canvas.drawText(w.text, x, baselineY, paint)
                }
            }
            x += wordW + spaceW
        }
        paint.shader = null
        paint.clearShadowLayer()
    }

    private fun makeTextPaint(typeface: Typeface, sizePx: Float, color: Int): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            textSize = sizePx
            this.color = color
        }

    private fun fitTextSize(paint: Paint, text: String, maxWidth: Float, minSizePx: Float) {
        if (text.isEmpty()) return
        while (paint.measureText(text) > maxWidth && paint.textSize > minSizePx) {
            paint.textSize = (paint.textSize - 2f).coerceAtLeast(minSizePx)
        }
    }

    private fun lineHeight(paint: Paint): Float {
        val fm = paint.fontMetrics
        return fm.descent - fm.ascent
    }

    private fun wrapLines(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val lines = mutableListOf<String>()
        var current = ""
        for (w in words) {
            val candidate = if (current.isEmpty()) w else "$current $w"
            if (paint.measureText(candidate) <= maxWidth || current.isEmpty()) {
                current = candidate
            } else {
                lines += current
                current = w
                if (lines.size == maxLines - 1) {
                    val idx = words.indexOf(w)
                    val remaining = words.drop(idx).joinToString(" ")
                    fitTextSize(paint, remaining, maxWidth, paint.textSize * 0.65f)
                    current = remaining
                    break
                }
            }
        }
        if (current.isNotEmpty()) lines += current
        return lines.take(maxLines)
    }

    private fun alignWordsToLines(cue: CaptionCue, lineTexts: List<String>): List<List<WordTiming>> {
        val sourceWords = cue.words.ifEmpty {
            com.raystatic.captionsstudio.media.GeminiTranscriber.distributeWords(cue.fullText, cue.startMs, cue.endMs)
        }
        var cursor = 0
        return lineTexts.map { line ->
            val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            tokens.map { token ->
                val timing = sourceWords.getOrNull(cursor)
                cursor++
                if (timing != null) {
                    WordTiming(token, timing.startMs, timing.endMs)
                } else {
                    WordTiming(token, cue.startMs, cue.endMs)
                }
            }
        }
    }

    companion object {
        fun easeOutCubic(x: Float): Float {
            val c = x.coerceIn(0f, 1f)
            return 1f - (1f - c).pow(3)
        }

        /**
         * Splits a cue's words into short single-line temporal chunks (used by Talking-Head
         * Minimal and Bold Word Pop) and returns the active chunk at [timeMs].
         */
        fun selectSingleLineSlice(
            cue: CaptionCue,
            timeMs: Long,
            maxChars: Int = 28,
            maxWords: Int = 5,
        ): List<WordTiming> {
            val words = cue.words.ifEmpty {
                com.raystatic.captionsstudio.media.GeminiTranscriber.distributeWords(cue.fullText, cue.startMs, cue.endMs)
            }
            if (words.isEmpty()) return emptyList()

            val chunks = mutableListOf<List<WordTiming>>()
            val current = mutableListOf<WordTiming>()
            var chars = 0
            for (w in words) {
                val add = if (current.isEmpty()) w.text.length else w.text.length + 1
                if (current.isNotEmpty() && (chars + add > maxChars || current.size >= maxWords)) {
                    chunks += current.toList()
                    current.clear()
                    chars = 0
                }
                current += w
                chars += if (current.size == 1) w.text.length else w.text.length + 1
            }
            if (current.isNotEmpty()) chunks += current.toList()

            return chunks.firstOrNull { chunk ->
                val cStart = chunk.first().startMs
                val cEnd = chunk.last().endMs
                timeMs in cStart..cEnd
            } ?: chunks.lastOrNull { it.first().startMs <= timeMs } ?: chunks.first()
        }

        private fun String.toTitleCase(): String =
            split(Regex("\\s+")).joinToString(" ") { w ->
                w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
    }
}
