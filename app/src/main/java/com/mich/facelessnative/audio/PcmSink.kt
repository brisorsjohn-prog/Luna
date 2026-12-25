package com.mich.facelessnative.audio

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

enum class PcmType(val bytes: Int) { U8(1), I16(2), I24(3), I32(4), FLOAT(4) }

/**
 * Turns decoded audio into 16-bit PCM (mono or stereo, at most 48 kHz) and collects
 * waveform peaks, 20 per second. The original file is never changed.
 */
class PcmSink(private val out: OutputStream, inRate: Int, private val inChannels: Int, private val type: PcmType) {
    private val step = (inRate + 47999) / 48000
    val rate = inRate / step
    val channels = minOf(2, inChannels)
    var frames = 0L
        private set
    val peaks = ArrayList<Float>()
    private val window = maxOf(1, rate / 20)
    private var peak = 0f
    private var inWindow = 0
    private var skip = 0
    private var rest = ByteArray(0)

    private fun sample(b: ByteBuffer): Int = when (type) {
        PcmType.U8 -> ((b.get().toInt() and 255) - 128) shl 8
        PcmType.I16 -> b.short.toInt()
        PcmType.I24 -> { b.get(); val mid = b.get().toInt() and 255; (b.get().toInt() shl 8) or mid }
        PcmType.I32 -> b.int shr 16
        PcmType.FLOAT -> (b.float.coerceIn(-1f, 1f) * 32767).toInt()
    }

    fun write(data: ByteArray) {
        val all = if (rest.isEmpty()) data else rest + data
        val frameBytes = type.bytes * inChannels
        val whole = all.size / frameBytes
        rest = all.copyOfRange(whole * frameBytes, all.size)
        val input = ByteBuffer.wrap(all, 0, whole * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        val output = ByteBuffer.allocate(whole * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(whole) {
            val values = IntArray(inChannels) { sample(input) }
            if (skip == 0) {
                for (c in 0 until channels) {
                    output.putShort(values[c].toShort())
                    peak = max(peak, abs(values[c]) / 32768f)
                }
                frames++
                if (++inWindow == window) finishWindow()
            }
            skip = (skip + 1) % step
        }
        out.write(output.array(), 0, output.position())
    }

    private fun finishWindow() { peaks.add(peak); peak = 0f; inWindow = 0 }
    fun finish() { if (inWindow > 0) finishWindow(); out.flush() }
}
