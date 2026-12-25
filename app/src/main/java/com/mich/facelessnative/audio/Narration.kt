package com.mich.facelessnative.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONArray
import org.json.JSONObject

class Narration(val source: File, val pcm: File, val rate: Int, val channels: Int, val frames: Long, val peaks: FloatArray) {
    val duration: Double get() = frames.toDouble() / rate
}

/** Imports WAV, MP3, M4A, AAC or FLAC using Android's own decoders. Works offline. */
object NarrationImporter {
    fun load(context: Context, uri: Uri, onProgress: (Int) -> Unit = {}, persist: Boolean = true): Narration {
        val dir = File(context.filesDir, "narration").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val source = File(dir, "$stamp.audio")
        val pcm = File(dir, "$stamp.pcm")
        try {
            context.contentResolver.openInputStream(uri)!!.use { input -> source.outputStream().use { input.copyTo(it) } }
            val result = decode(source, pcm, onProgress)
            if (persist) NarrationStore.save(context, result)
            return result
        } catch (e: Throwable) {
            source.delete(); pcm.delete()
            throw e
        }
    }

    private fun pcmType(format: MediaFormat): PcmType {
        val code = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else 2
        // AudioFormat encodings: 3 = 8-bit, 4 = float, 21 = 24-bit packed, 22 = 32-bit.
        return when (code) { 3 -> PcmType.U8; 4 -> PcmType.FLOAT; 21 -> PcmType.I24; 22 -> PcmType.I32; else -> PcmType.I16 }
    }

    private fun decode(source: File, pcm: File, onProgress: (Int) -> Unit): Narration {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            } ?: error("This file has no audio track.")
            val format = extractor.getTrackFormat(index)
            extractor.selectTrack(index)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val lengthUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            var lastPercent = -1
            fun progress(timeUs: Long) {
                if (lengthUs <= 0) return
                val percent = (timeUs * 100 / lengthUs).toInt().coerceIn(0, 100)
                if (percent != lastPercent) { lastPercent = percent; onProgress(percent) }
            }

            pcm.outputStream().buffered().use { out ->
                var sink: PcmSink? = null
                fun open(f: MediaFormat) = PcmSink(out, f.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), pcmType(f))

                if (mime == "audio/raw") {
                    val s = open(format)
                    sink = s
                    val buffer = ByteBuffer.allocate(1 shl 18)
                    while (true) {
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) break
                        s.write(ByteArray(size).also { buffer.position(0); buffer.get(it) })
                        progress(extractor.sampleTime)
                        extractor.advance()
                    }
                } else {
                    val decoder = MediaCodec.createDecoderByType(mime)
                    codec = decoder
                    decoder.configure(format, null, null, 0)
                    decoder.start()
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var idle = 0
                    while (true) {
                        if (!inputDone) {
                            val i = decoder.dequeueInputBuffer(5000)
                            if (i >= 0) {
                                val size = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                                if (size < 0) {
                                    decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    decoder.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val o = decoder.dequeueOutputBuffer(info, 5000)
                        if (o >= 0) {
                            idle = 0
                            if (info.size > 0) {
                                val s = sink ?: open(decoder.outputFormat).also { sink = it }
                                val buffer = decoder.getOutputBuffer(o)!!
                                buffer.position(info.offset)
                                s.write(ByteArray(info.size).also { buffer.get(it) })
                                progress(info.presentationTimeUs)
                            }
                            decoder.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        } else if (inputDone) {
                            check(++idle < 1000) { "The audio decoder stopped responding." }
                        }
                    }
                }
                val s = sink ?: error("No audio could be decoded from this file.")
                s.finish()
                require(s.frames > 0) { "The audio file is empty." }
                return Narration(source, pcm, s.rate, s.channels, s.frames, s.peaks.toFloatArray())
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }
}


object NarrationStore {
    private const val PREFS = "faceless_narration"
    fun save(context: Context, narration: Narration) {
        val peaks = JSONArray().apply { narration.peaks.forEach { put(it.toDouble()) } }
        val data = JSONObject().put("source", narration.source.absolutePath).put("pcm", narration.pcm.absolutePath)
            .put("rate", narration.rate).put("channels", narration.channels).put("frames", narration.frames).put("peaks", peaks)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("latest", data.toString()).apply()
    }
    fun restore(context: Context): Narration? = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("latest", null) ?: return null
        val o = JSONObject(raw); val source = File(o.getString("source")); val pcm = File(o.getString("pcm"))
        if (!source.isFile || !pcm.isFile) return null
        val a = o.getJSONArray("peaks"); val peaks = FloatArray(a.length()) { a.getDouble(it).toFloat() }
        Narration(source, pcm, o.getInt("rate"), o.getInt("channels"), o.getLong("frames"), peaks)
    }.getOrNull()
}
