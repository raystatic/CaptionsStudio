package com.raystatic.captionsstudio.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.raystatic.captionsstudio.model.CaptionCue
import com.raystatic.captionsstudio.model.CaptionPreset
import com.raystatic.captionsstudio.render.CaptionFontStore
import com.raystatic.captionsstudio.render.CaptionRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(UnstableApi::class)
object VideoExporter {

    data class ExportOutput(
        val galleryUri: Uri,
        val displayName: String,
    )

    /**
     * Burns the selected Hinglish caption preset directly onto the video using Media3 Transformer,
     * keeping native resolution (up to 4K 60fps) and HDR mode intact, then publishes to Gallery.
     */
    suspend fun exportToGallery(
        context: Context,
        inputUri: Uri,
        cues: List<CaptionCue>,
        preset: CaptionPreset,
        onProgress: (Int) -> Unit,
    ): ExportOutput {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "CaptionsStudio_${preset.id}_$stamp.mp4"
        val tempFile = File(exportDir, displayName)
        if (tempFile.exists()) tempFile.delete()

        val renderer = CaptionRenderer(CaptionFontStore(context.applicationContext))
        val overlay = object : CanvasOverlay(/* useInputFrameSize = */ true) {
            private var videoSize = Size(1080, 1920)

            override fun configure(videoSize: Size) {
                super.configure(videoSize)
                this.videoSize = videoSize
            }

            override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                renderer.drawAtTime(
                    canvas = canvas,
                    width = videoSize.width.toFloat(),
                    height = videoSize.height.toFloat(),
                    timeMs = presentationTimeUs / 1000L,
                    cues = cues,
                    preset = preset,
                )
            }
        }

        val effects = Effects(
            /* audioProcessors = */ emptyList(),
            /* videoEffects = */ listOf(OverlayEffect(listOf(overlay))),
        )
        val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
            .setEffects(effects)
            .build()

        val composition = Composition.Builder(
            androidx.media3.transformer.EditedMediaItemSequence.Builder(editedMediaItem).build()
        )
            .setHdrMode(Composition.HDR_MODE_KEEP_HDR)
            .build()

        runTransformer(context, composition, tempFile.absolutePath, onProgress)

        val galleryUri = saveToMediaStore(context, tempFile, displayName)
        tempFile.delete()
        return ExportOutput(galleryUri = galleryUri, displayName = displayName)
    }

    private suspend fun runTransformer(
        context: Context,
        composition: Composition,
        outputPath: String,
        onProgress: (Int) -> Unit,
    ) = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        val progressHolder = ProgressHolder()
        var transformer: Transformer? = null

        val pollRunnable = object : Runnable {
            override fun run() {
                val t = transformer ?: return
                val state = t.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progressHolder.progress.coerceIn(0, 99))
                }
                if (cont.isActive) {
                    mainHandler.postDelayed(this, 180L)
                }
            }
        }

        mainHandler.post {
            val t = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        mainHandler.removeCallbacks(pollRunnable)
                        onProgress(100)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        mainHandler.removeCallbacks(pollRunnable)
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })
                .build()
            transformer = t
            t.start(composition, outputPath)
            mainHandler.postDelayed(pollRunnable, 180L)
        }

        cont.invokeOnCancellation {
            mainHandler.post {
                mainHandler.removeCallbacks(pollRunnable)
                transformer?.cancel()
            }
        }
    }

    private suspend fun saveToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Captions Studio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create MediaStore entry in Gallery.")
        resolver.openOutputStream(uri)?.use { out ->
            sourceFile.inputStream().use { input -> input.copyTo(out) }
        } ?: throw IllegalStateException("Could not open Gallery output stream.")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        uri
    }
}
