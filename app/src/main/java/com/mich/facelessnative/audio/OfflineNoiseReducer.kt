package com.mich.facelessnative.audio

import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Offline adaptive noise gate for signed 16-bit little-endian mono/stereo PCM.
 * Estimates the noise floor from the first 300 ms and applies a smooth downward expander.
 * This is a lightweight DSP fallback, not a neural RNNoise model.
 */
object OfflineNoiseReducer {
    fun processPcm16(input: File, output: File, sampleRate: Int, channels: Int, strength: Float = .72f) {
        require(sampleRate in 8000..192000 && channels in 1..2)
        require(input.isFile && input.length() >= 2)
        val bytes=input.readBytes()
        val frameBytes=channels*2
        val frames=bytes.size/frameBytes
        val calibration=minOf(frames,(sampleRate*.30).toInt()).coerceAtLeast(1)
        val magnitudes=FloatArray(calibration)
        for(i in 0 until calibration) {
            var peak=0
            for(ch in 0 until channels) {
                val j=(i*channels+ch)*2
                val v=((bytes[j].toInt() and 255) or (bytes[j+1].toInt() shl 8)).toShort().toInt()
                peak=max(peak,abs(v))
            }
            magnitudes[i]=peak.toFloat()
        }
        magnitudes.sort()
        val floor=magnitudes[(calibration*.65).toInt().coerceIn(0,calibration-1)]
        val threshold=max(90f,floor*1.85f)
        val out=bytes.copyOf()
        val attack=(sampleRate*.008).toInt().coerceAtLeast(1)
        val release=(sampleRate*.09).toInt().coerceAtLeast(1)
        var envelope=0f
        var gain=1f
        val amount=strength.coerceIn(0f,1f)
        for(i in 0 until frames) {
            var peak=0f
            for(ch in 0 until channels) {
                val j=(i*channels+ch)*2
                val v=((bytes[j].toInt() and 255) or (bytes[j+1].toInt() shl 8)).toShort().toInt()
                peak=max(peak,abs(v).toFloat())
            }
            val coeff=if(peak>envelope) 1f/attack else 1f/release
            envelope += (peak-envelope)*coeff
            val target=if(envelope<threshold) (1f-amount*.92f) else 1f
            gain += (target-gain)*(if(target<gain) .045f else .008f)
            for(ch in 0 until channels) {
                val j=(i*channels+ch)*2
                val v=((bytes[j].toInt() and 255) or (bytes[j+1].toInt() shl 8)).toShort().toInt()
                val clean=(v*gain).toInt().coerceIn(-32768,32767)
                out[j]=clean.toByte(); out[j+1]=(clean shr 8).toByte()
            }
        }
        output.writeBytes(out.copyOf(frames*frameBytes))
    }
}
