package com.mich.facelessnative.audio

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.DataInputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** Offline English transcription with Moonshine Tiny (int8). Only the model download needs internet. */
class Transcriber(context: Context) {
    private val name = "sherpa-onnx-moonshine-tiny-en-int8"
    private val model = File(context.filesDir, name)
    private val cache = File(context.filesDir, "transcripts").apply { mkdirs() }
    private val needed = listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")
    val installed get() = needed.all { File(model, it).length() > 0 }

    fun download(cancelled: () -> Boolean, status: (String) -> Unit) {
        val temp = File(model.path + ".part").apply { deleteRecursively(); mkdirs() }
        try {
            val link = URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$name.tar.bz2").openConnection()
            link.connectTimeout = 20000
            link.readTimeout = 30000
            TarArchiveInputStream(BZip2CompressorInputStream(link.getInputStream().buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val file = entry.name.substringAfter('/')
                    if (file !in needed) continue
                    status("Downloading model: $file")
                    File(temp, file).outputStream().use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            check(!cancelled()) { "Cancelled" }
                            val n = tar.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            check(needed.all { File(temp, it).length() > 0 }) { "The model download was incomplete." }
            model.deleteRecursively()
            check(temp.renameTo(model)) { "Could not save the model." }
        } finally {
            temp.deleteRecursively()
        }
    }

    fun transcribe(audio: Narration, cancelled: () -> Boolean, progress: (Int) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        audio.source.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        val saved = File(cache, digest.digest().joinToString("") { "%02x".format(it) } + ".txt")
        if (saved.exists()) return saved.readText()

        // Cut into pieces of at most 20 s, at a pause where one exists.
        val pauses = AutoSync.pauses(audio.pcm, audio.rate, audio.channels)
        val ends = ArrayList<Double>()
        var at = 0.0
        while (audio.duration - at > 20) {
            at = pauses.lastOrNull { it > at + 5 && it <= at + 20 } ?: (at + 20)
            ends.add(at)
        }
        ends.add(audio.duration)

        val path = { file: String -> File(model, file).absolutePath }
        val recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
            moonshine = OfflineMoonshineModelConfig(preprocessor = path("preprocess.onnx"), encoder = path("encode.int8.onnx"),
                uncachedDecoder = path("uncached_decode.int8.onnx"), cachedDecoder = path("cached_decode.int8.onnx")),
            tokens = path("tokens.txt"), numThreads = 2)))
        try {
            val lines = ArrayList<String>()
            DataInputStream(audio.pcm.inputStream().buffered()).use { input ->
                var done = 0L
                for ((i, end) in ends.withIndex()) {
                    check(!cancelled()) { "Cancelled" }
                    val until = if (i == ends.lastIndex) audio.frames else (end * audio.rate).toLong()
                    val bytes = ByteArray((until - done).toInt() * audio.channels * 2)
                    input.readFully(bytes)
                    val samples = FloatArray((until - done).toInt()) { f ->
                        var sum = 0f
                        for (c in 0 until audio.channels) {
                            val b = (f * audio.channels + c) * 2
                            sum += ((bytes[b].toInt() and 255) or (bytes[b + 1].toInt() shl 8)) / 32768f
                        }
                        sum / audio.channels
                    }
                    done = until
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(samples, audio.rate)
                        recognizer.decode(stream)
                        recognizer.getResult(stream).text.trim().takeIf { it.isNotEmpty() }?.let { lines.add(it) }
                    } finally { stream.release() }
                    progress((i + 1) * 100 / ends.size)
                }
            }
            return lines.joinToString("\n").also { saved.writeText(it) }
        } finally {
            recognizer.release()
        }
    }
}
