package com.mich.facelessnative.audio

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Offline, non-destructive multitrack renderer. Shared by MP4 export and preview mixdown. */
object MultitrackMixer {
    data class Result(val narration: Narration, val temporaryFiles: List<File>)

    fun render(context: Context, base: Narration?, clips: List<AudioClip>, durationSeconds: Double,
               cancelled: () -> Boolean = { false }): Result? {
        val active = clips.filter { !it.muted && it.gain > 0.0 && it.duration > 0.0 && File(it.path).isFile }
        if (base == null && active.isEmpty()) return null
        val rate = (base?.rate ?: 48000).coerceIn(8000,48000)
        val channels = 2
        val frames = (durationSeconds.coerceAtLeast(0.05) * rate).toInt().coerceAtLeast(1)
        val mix = Array(channels) { FloatArray(frames) }
        val temps = mutableListOf<File>()
        fun readNarration(n: Narration): Array<FloatArray> {
            val bytes = n.pcm.readBytes(); val count = bytes.size / (n.channels*2)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return Array(channels) { ch -> FloatArray(count) { i ->
                val frame = i*n.channels
                val sample = if (n.channels == 1) { bb.getShort(frame*2).toInt()/32768f } else bb.getShort((frame+ch)*2).toInt()/32768f
                sample
            } }
        }
        fun place(src: Array<FloatArray>, sourceRate: Int, start: Double, sourceIn: Double,
                  sourceDuration: Double, speed: Double, gain: Double, fadeIn: Double, fadeOut: Double,
                  effects: List<String>) {
            val rateRatio = sourceRate.toDouble()/rate
            val speedSafe = speed.coerceIn(.25,4.0)
            val destStart = (start*rate).toInt().coerceAtLeast(0)
            val outFrames = min(frames-destStart, (sourceDuration/speedSafe*rate).toInt())
            if (outFrames <= 0) return
            val inStart = (sourceIn*sourceRate).toInt().coerceAtLeast(0)
            val low = "Low-pass" in effects; val high = "High-pass" in effects
            val echo = "Echo" in effects; val reverb = "Reverb" in effects
            val compressor = "Compressor" in effects
            val delay = (rate*.22).toInt().coerceAtLeast(1)
            val echoMem = Array(channels) { FloatArray(delay) }
            val prev = FloatArray(channels)
            for (i in 0 until outFrames) {
                if (i % 8192 == 0 && cancelled()) throw InterruptedException("Audio mix cancelled")
                val sourcePos = inStart + i*speedSafe*rateRatio
                val idx = sourcePos.toInt(); val frac = (sourcePos-idx).toFloat()
                if (idx >= src[0].size) break
                val fade = min(1.0, if (fadeIn>0) i.toDouble()/ (fadeIn*rate) else 1.0) *
                    min(1.0, if (fadeOut>0) (outFrames-i).toDouble()/(fadeOut*rate) else 1.0)
                for (ch in 0 until channels) {
                    val data=src[min(ch,src.size-1)]; val a=data[idx]; val b=data[min(idx+1,data.size-1)]
                    var x=(a+(b-a)*frac)*gain.toFloat()*fade.toFloat()
                    if (low) { prev[ch] += .16f*(x-prev[ch]); x=prev[ch] }
                    if (high) { val hp=x-prev[ch]*.96f; prev[ch]=x; x=hp }
                    if (compressor) x=(x/(1f+abs(x)*2.8f))*1.35f
                    val d=echoMem[ch][i%delay]
                    if (echo) { echoMem[ch][i%delay]=x+d*.25f; x+=d*.28f }
                    else if (reverb) { echoMem[ch][i%delay]=x+d*.18f; x+=d*.16f }
                    mix[ch][destStart+i]+=x
                }
            }
        }
        try {
            if (base != null) place(readNarration(base),base.rate,0.0,0.0,base.duration,1.0,1.0,0.0,0.0, emptyList())
            for (clip in active) {
                val source=File(clip.path)
                var decoded = NarrationImporter.load(context, Uri.fromFile(source), persist = false)
                if ("Noise reduction" in clip.effects) {
                    val originalPcm=decoded.pcm
                    val cleaned=File(context.cacheDir,"clean-${clip.id}.pcm"); temps.add(cleaned)
                    OfflineNoiseReducer.processPcm16(originalPcm,cleaned,decoded.rate,decoded.channels,.78f)
                    temps.add(originalPcm)
                    decoded= Narration(decoded.source,cleaned,decoded.rate,decoded.channels,cleaned.length()/(decoded.channels*2),decoded.peaks)
                }
                place(readNarration(decoded),decoded.rate,clip.start,clip.sourceIn,clip.duration,clip.speed,clip.gain,clip.fadeIn,clip.fadeOut,clip.effects)
                // Decoded import cache is temporary; source media remains in app storage.
                temps.add(decoded.pcm); temps.add(decoded.source)
            }
            val out=File(context.cacheDir,"lumen-mix-${System.currentTimeMillis()}.pcm"); temps.add(out)
            val pcm=ByteBuffer.allocate(frames*channels*2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) for (ch in 0 until channels) pcm.putShort((mix[ch][i].coerceIn(-1f,1f)*32767).roundToInt().toShort())
            out.writeBytes(pcm.array())
            val wav=File(context.cacheDir,"lumen-preview-${System.currentTimeMillis()}.wav"); temps.add(wav)
            java.io.DataOutputStream(wav.outputStream().buffered()).use { data ->
                fun le16(v:Int) { data.writeByte(v); data.writeByte(v ushr 8) }
                fun le32(v:Int) { repeat(4) { data.writeByte(v ushr (8*it)) } }
                val dataBytes=out.length().toInt()
                data.writeBytes("RIFF"); le32(36+dataBytes); data.writeBytes("WAVEfmt "); le32(16)
                le16(1); le16(channels); le32(rate); le32(rate*channels*2); le16(channels*2); le16(16)
                data.writeBytes("data"); le32(dataBytes); out.inputStream().use { it.copyTo(data) }
            }
            val n= Narration(wav,out,rate,channels,frames.toLong(),FloatArray(0))
            return Result(n,temps)
        } catch (t: Throwable) { temps.forEach { runCatching { it.delete() } }; throw t }
    }
}
