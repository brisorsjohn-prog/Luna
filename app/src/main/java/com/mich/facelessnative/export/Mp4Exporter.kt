package com.mich.facelessnative.export

import com.mich.facelessnative.engine.Frame
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import com.mich.facelessnative.audio.Narration
import com.mich.facelessnative.engine.Fonts
import com.mich.facelessnative.engine.Project
import com.mich.facelessnative.engine.Renderer
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

class ExportResult(val uri: Uri, val frames: Int, val written: Int, val seconds: Double)

/**
 * Frames are drawn by the GPU straight into the hardware H.264 encoder's input
 * surface. No pixels are copied or converted on the CPU.
 */
class Mp4Exporter(private val context: Context, private val fonts: Fonts) {
    fun export(
        project: Project, narration: Narration?, shortSide: Int, fps: Int, cancelled: AtomicBoolean,
        onProgress: (frame: Int, total: Int, rate: Double) -> Unit,
        onStatus: ((String) -> Unit)? = null,
    ): ExportResult {
        val (width, height) = Frame.size(project.aspect, shortSide)
        val total = maxOf(1, (project.total * fps).roundToInt())
        val name = project.name.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "video" }
        // Encoded before the video starts: the muxer needs both formats to begin.
        if (narration != null) onStatus?.invoke("Encoding narration audio…")
        val sound = narration?.let { encodeNarration(it, total.toDouble() / fps, cancelled) }
        onStatus?.invoke("Preparing hardware video encoder…")
        val resolver = context.contentResolver
        val aspectTag = project.aspect.replace(':', 'x')
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name-${shortSide}p-$aspectTag.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Faceless Studio")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: error("Could not create the output video.")

        val thread = HandlerThread("encoder-output").apply { start() }
        var codec: MediaCodec? = null
        var surface: Surface? = null
        var muxer: MediaMuxer? = null
        var success = false
        try {
            val file = resolver.openFileDescriptor(uri, "rw") ?: error("Cannot open the output file.")
            file.use {
                val mux = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux
                val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec = encoder

                val done = CountDownLatch(1)
                val failure = AtomicReference<Throwable?>(null)
                var track = -1
                var written = 0
                var audioTrack = -1
                var audioNext = 0
                // Audio is interleaved with the video, up to the time of each video frame.
                fun writeAudioUpTo(timeUs: Long) {
                    val samples = sound?.samples ?: return
                    while (audioNext < samples.size && samples[audioNext].timeUs <= timeUs) {
                        val s = samples[audioNext++]
                        val info = MediaCodec.BufferInfo()
                        info.set(0, s.data.size, s.timeUs, s.flags)
                        mux.writeSampleData(audioTrack, ByteBuffer.wrap(s.data), info)
                    }
                }
                // Output is drained on its own thread so drawing never waits on the file.
                encoder.setCallback(object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {}
                    override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                        try {
                            track = mux.addTrack(format)
                            if (sound != null) audioTrack = mux.addTrack(sound.format)
                            mux.start()
                        } catch (e: Throwable) { failure.set(e); done.countDown() }
                    }
                    override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        try {
                            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (info.size > 0 && !config && track >= 0) {
                                val buffer = codec.getOutputBuffer(index)!!
                                // A drawn surface is stamped with the wall clock. Use the frame's own time.
                                info.presentationTimeUs = written * 1_000_000L / fps
                                mux.writeSampleData(track, buffer, info)
                                written++
                                writeAudioUpTo(info.presentationTimeUs)
                            }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done.countDown()
                        } catch (e: Throwable) { failure.set(e); done.countDown() }
                    }
                    override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { failure.set(e); done.countDown() }
                }, Handler(thread.looper))

                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    val baseBitrate = when {
                        shortSide >= 1080 -> 12_000_000
                        shortSide >= 720 -> 6_000_000
                        else -> 3_500_000
                    }
                    setInteger(MediaFormat.KEY_BIT_RATE, baseBitrate * (if (fps > 30) 3 else 2) / 2)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    // B-frames would leave the encoder out of order and break the timestamps above.
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val input = encoder.createInputSurface()
                surface = input
                encoder.start()

                val renderer = Renderer(fonts)
                val started = SystemClock.elapsedRealtime()
                for (i in 0 until total) {
                    if (cancelled.get()) throw InterruptedException("Export cancelled")
                    failure.get()?.let { throw it }
                    val canvas = input.lockHardwareCanvas()
                    try {
                        renderer.render(canvas, width, height, project, i.toDouble() / fps)
                    } finally {
                        input.unlockCanvasAndPost(canvas)
                    }
                    if (i == 0 || i % 10 == 0 || i == total - 1) {
                        val secs = maxOf(.001, (SystemClock.elapsedRealtime() - started) / 1000.0)
                        onProgress(i + 1, total, (i + 1) / secs)
                    }
                    if (i % 4 == 3) Thread.yield()
                }
                encoder.signalEndOfInputStream()
                check(done.await(60, TimeUnit.SECONDS)) { "The encoder did not finish." }
                failure.get()?.let { throw it }
                check(written > 0) { "The encoder produced no video." }
                writeAudioUpTo(Long.MAX_VALUE)
                mux.stop()
                mux.release()
                muxer = null
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                success = true
                return ExportResult(uri, total, written, (SystemClock.elapsedRealtime() - started) / 1000.0)
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { surface?.release() }
            runCatching { muxer?.release() }
            thread.quitSafely()
            if (!success) runCatching { resolver.delete(uri, null, null) }
        }
    }
}
