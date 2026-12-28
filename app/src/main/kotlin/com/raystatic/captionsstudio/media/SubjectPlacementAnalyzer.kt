package com.raystatic.captionsstudio.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.raystatic.captionsstudio.model.AnchorZone
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.NormalizedBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

object SubjectPlacementAnalyzer {

    private val dynamicCandidates = listOf(
        AnchorZone.TOP_CENTER,
        AnchorZone.BOTTOM_CENTER,
        AnchorZone.UPPER_RIGHT,
        AnchorZone.LOWER_RIGHT,
        AnchorZone.UPPER_LEFT,
        AnchorZone.LOWER_LEFT,
        AnchorZone.MID_LEFT,
    )

    /**
     * Runs 100% on-device ML Kit Pose Detection on each cue's midpoint frame to locate
     * the subject(s) and pick a non-overlapping dynamic AnchorZone that moves around naturally.
     */
    suspend fun analyzeAndPlaceCues(
        context: Context,
        videoUri: Uri,
        cues: List<CaptionCue>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<CaptionCue> = withContext(Dispatchers.Default) {
        if (cues.isEmpty()) return@withContext cues

        val options = PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE)
            .build()
        val detector = PoseDetection.getClient(options)
        val retriever = MediaMetadataRetriever()

        try {
            retriever.setDataSource(context, videoUri)
            var previousZone: AnchorZone? = null

            cues.mapIndexed { index, cue ->
                onProgress(index + 1, cues.size)
                val midUs = ((cue.startMs + cue.endMs) / 2L) * 1000L
                val frame = retriever.getFrameAtTime(midUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                val subjectBox = frame?.let { detectSubjectBox(detector, it) }
                frame?.recycle()

                val chosen = chooseBestZone(
                    subjectBox = subjectBox,
                    previousZone = previousZone,
                    cueWordCount = cue.fullText.split(Regex("\\s+")).size,
                )
                previousZone = chosen
                cue.copy(autoZone = chosen)
            }
        } finally {
            detector.close()
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun detectSubjectBox(
        detector: com.google.mlkit.vision.pose.PoseDetector,
        bitmap: Bitmap,
    ): NormalizedBox? {
        val scaled = if (bitmap.width > 480) {
            val h = (bitmap.height * (480f / bitmap.width)).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, 480, h, true)
        } else {
            bitmap
        }
        return try {
            val pose = detector.process(InputImage.fromBitmap(scaled, 0)).await()
            val landmarks = pose.allPoseLandmarks.filter { it.inFrameLikelihood >= 0.45f }
            if (landmarks.isEmpty()) return null

            val w = scaled.width.toFloat()
            val h = scaled.height.toFloat()
            var minX = 1f
            var minY = 1f
            var maxX = 0f
            var maxY = 0f
            for (lm in landmarks) {
                val nx = (lm.position.x / w).coerceIn(0f, 1f)
                val ny = (lm.position.y / h).coerceIn(0f, 1f)
                minX = min(minX, nx)
                minY = min(minY, ny)
                maxX = max(maxX, nx)
                maxY = max(maxY, ny)
            }
            // Add generous padding for hair/head, barbell plates, and shoes
            NormalizedBox(
                left = (minX - 0.08f).coerceAtLeast(0f),
                top = (minY - 0.10f).coerceAtLeast(0f),
                right = (maxX + 0.08f).coerceAtMost(1f),
                bottom = (maxY + 0.05f).coerceAtMost(1f),
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * Pure placement solver (also unit-tested directly) that scores each candidate open pocket
     * by subject overlap penalty + visual variety penalty relative to the previous card.
     */
    fun chooseBestZone(
        subjectBox: NormalizedBox?,
        previousZone: AnchorZone?,
        cueWordCount: Int,
    ): AnchorZone {
        val candidates = if (cueWordCount >= 6) {
            // Wider phrases fit best in full-width top/bottom pockets
            listOf(
                AnchorZone.TOP_CENTER,
                AnchorZone.BOTTOM_CENTER,
                AnchorZone.LOWER_RIGHT,
                AnchorZone.UPPER_RIGHT,
                AnchorZone.UPPER_LEFT,
                AnchorZone.LOWER_LEFT,
            )
        } else {
            dynamicCandidates
        }

        if (subjectBox == null) {
            // Alternate cleanly when no pose is detected
            val fallbackCycle = listOf(AnchorZone.BOTTOM_CENTER, AnchorZone.TOP_CENTER, AnchorZone.LOWER_RIGHT, AnchorZone.UPPER_LEFT)
            return fallbackCycle.firstOrNull { it != previousZone } ?: AnchorZone.BOTTOM_CENTER
        }

        return candidates.minBy { zone ->
            val halfW = (zone.maxWidthFraction * 0.45f).coerceAtMost(0.42f)
            val halfH = 0.065f
            val captionBox = NormalizedBox(
                left = (zone.ax - halfW).coerceAtLeast(0.04f),
                top = (zone.ay - halfH).coerceAtLeast(0.06f),
                right = (zone.ax + halfW).coerceAtMost(0.96f),
                bottom = (zone.ay + halfH).coerceAtMost(0.94f),
            )
            val overlapArea = intersectionArea(captionBox, subjectBox)
            val sameZonePenalty = if (zone == previousZone) 0.12f else 0f
            val sameRowPenalty = if (previousZone != null && kotlin.math.abs(zone.ay - previousZone.ay) < 0.12f) 0.04f else 0f
            // Heavy weight on avoiding subject overlap first, then reward dynamic movement!
            overlapArea * 10.0f + sameZonePenalty + sameRowPenalty
        }
    }

    private fun intersectionArea(a: NormalizedBox, b: NormalizedBox): Float {
        val ix = (min(a.right, b.right) - max(a.left, b.left)).coerceAtLeast(0f)
        val iy = (min(a.bottom, b.bottom) - max(a.top, b.top)).coerceAtLeast(0f)
        return ix * iy
    }
}
