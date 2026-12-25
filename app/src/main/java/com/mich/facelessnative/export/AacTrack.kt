package com.mich.facelessnative.export

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.mich.facelessnative.audio.Narration
import java.io.DataInputStream
import java.util.concurrent.atomic.AtomicBoolean

class AacSample(val data: ByteArray, val timeUs: Long, val flags: Int)
class AacTrack(val format: MediaFormat, val samples: List<AacSample>)

/** Encodes the narration to AAC up front. A few minutes of speech is only a few MB. */
fun encodeNarration(narration: Narration, maxSeconds: Double, cancelled: AtomicBoolean): AacTrack {
    val rate = narration.rate
    val frameBytes = narration.channels * 2
    var remaining = minOf(narration.frames, (maxSeconds * rate).toLong()) * frameBytes
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, narration.channels).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, if (rate >= 32000) 96_000 * narration.channels else 32_000 * narration.channels)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
    }
    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    try {
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val samples = ArrayList<AacSample>()
        var outputFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var fed = 0L
        var inputDone = false
        var idle = 0
        DataInputStream(narration.pcm.inputStream().buffered()).use { input ->
            while (true) {
                if (cancelled.get()) throw InterruptedException("Export cancelled")
                if (!inputDone) {
                    val i = encoder.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val buffer = encoder.getInputBuffer(i)!!
                        buffer.clear()
                        val room = minOf(buffer.capacity(), 8192) / frameBytes * frameBytes
                        val size = minOf(room.toLong(), remaining).toInt()
                        val time = fed * 1_000_000L / rate
                        if (size <= 0) {
                            encoder.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val chunk = ByteArray(size)
                            input.readFully(chunk)
                            buffer.put(chunk)
                            encoder.queueInputBuffer(i, 0, size, time, 0)
                            fed += size / frameBytes
                            remaining -= size
                        }
                    }
                }
                val o = encoder.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outputFormat = encoder.outputFormat
                else if (o >= 0) {
                    idle = 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = encoder.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        val bytes = ByteArray(info.size).also { buffer.get(it) }
                        val previous = samples.lastOrNull()?.timeUs ?: -1L
                        samples.add(AacSample(bytes, maxOf(info.presentationTimeUs, previous + 1), info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()))
                    }
                    encoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (inputDone) {
                    check(++idle < 1000) { "The audio encoder stopped responding." }
                }
            }
        }
        return AacTrack(outputFormat ?: error("The audio encoder gave no format."), samples)
    } finally {
        runCatching { encoder.stop() }
        encoder.release()
    }
}
