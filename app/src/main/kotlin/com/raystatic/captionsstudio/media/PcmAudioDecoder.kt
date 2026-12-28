package com.raystatic.captionsstudio.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Decodes a video's audio track completely offline on-device into 16 kHz mono 16-bit PCM,
 * writes a WAV file if needed, and detects accurate speech segment timestamps from RMS energy.
 */
object PcmAudioDecoder {

    data class SpeechInterval(
        val startMs: Long,
        val endMs: Long,
    )

    data class DecodedAudio(
        val sampleRate: Int,
        val pcm16Mono: ShortArray,
        val durationMs: Long,
        val speechIntervals: List<SpeechInterval>,
    )

    suspend fun decodeToMono16k(context: Context, videoUri: Uri): DecodedAudio = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, videoUri, null)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            require(audioTrack >= 0 && format != null) { "No audio track found in video." }

            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val rawOut = ByteArrayOutputStream(512 * 1024)
            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val outBuf = codec.getOutputBuffer(outIdx)!!
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            outBuf.get(chunk)
                            rawOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val rawBytes = rawOut.toByteArray()
            val monoSrc = downmixToMonoShorts(rawBytes, srcChannels)
            val mono16k = resampleLinear(monoSrc, srcSampleRate, 16_000)
            val durationMs = (mono16k.size * 1000L) / 16_000L
            val intervals = detectSpeechIntervals(mono16k, 16_000)

            DecodedAudio(
                sampleRate = 16_000,
                pcm16Mono = mono16k,
                durationMs = durationMs,
                speechIntervals = intervals,
            )
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Throwable) {
            }
            extractor.release()
        }
    }

    fun writePcm16MonoToBytes(samples: ShortArray): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    fun writeWavFile(file: File, samples: ShortArray, sampleRate: Int = 16_000): File {
        val pcmBytes = writePcm16MonoToBytes(samples)
        val totalDataLen = pcmBytes.size + 36
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes.size)
        }.array()
        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(pcmBytes)
        }
        return file
    }

    internal fun detectSpeechIntervals(
        samples: ShortArray,
        sampleRate: Int,
        thresholdDb: Double = -34.0,
    ): List<SpeechInterval> {
        if (samples.isEmpty()) return emptyList()
        val win = (sampleRate * 0.02).toInt().coerceAtLeast(1) // 20ms
        val hop = (sampleRate * 0.01).toInt().coerceAtLeast(1) // 10ms
        val frameCount = ((samples.size - win) / hop).coerceAtLeast(0)
        if (frameCount == 0) return emptyList()

        val active = BooleanArray(frameCount)
        for (f in 0 until frameCount) {
            val base = f * hop
            var sumSq = 0.0
            for (j in 0 until win) {
                val v = samples[base + j] / 32768.0
                sumSq += v * v
            }
            val rms = sqrt(sumSq / win)
            val db = 20.0 * log10(rms + 1e-7)
            active[f] = db > thresholdDb
        }

        val raw = mutableListOf<LongArray>()
        var inSeg = false
        var startIdx = 0
        for (i in active.indices) {
            if (active[i] && !inSeg) {
                startIdx = i
                inSeg = true
            } else if (!active[i] && inSeg) {
                raw += longArrayOf(startIdx * 10L, i * 10L)
                inSeg = false
            }
        }
        if (inSeg) raw += longArrayOf(startIdx * 10L, active.size * 10L)

        // Drop tiny clicks (< 80ms), merge short intra-word gaps (< 180ms)
        val merged = mutableListOf<LongArray>()
        for (seg in raw) {
            if (seg[1] - seg[0] < 80L) continue
            if (merged.isNotEmpty() && seg[0] - merged.last()[1] < 180L) {
                merged.last()[1] = seg[1]
            } else {
                merged += seg
            }
        }

        return merged.map { SpeechInterval(startMs = it[0], endMs = it[1]) }
    }

    private fun downmixToMonoShorts(rawBytes: ByteArray, channels: Int): ShortArray {
        val ch = channels.coerceAtLeast(1)
        val totalShorts = rawBytes.size / 2
        val frames = totalShorts / ch
        val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            var sum = 0
            for (c in 0 until ch) {
                sum += bb.short.toInt()
            }
            out[i] = (sum / ch).toShort()
        }
        return out
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (srcRate == dstRate || input.isEmpty()) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (input.size / ratio).toInt().coerceAtLeast(1)
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt().coerceIn(0, input.lastIndex)
            val next = (idx + 1).coerceAtMost(input.lastIndex)
            val frac = pos - idx
            out[i] = (input[idx] * (1.0 - frac) + input[next] * frac).toInt().toShort()
        }
        return out
    }
}
