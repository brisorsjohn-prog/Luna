package com.mich.facelessnative

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Narration waveform with scene boundaries and playhead. Touch to seek. */
class WaveformView(context: Context) : View(context) {
    private var peaks = FloatArray(0)
    private var audioSeconds = 0.0
    private var total = 1.0
    private var cuts: List<Double> = emptyList()
    private var time = 0.0
    var onSeek: (Double) -> Unit = {}
    private val paint = Paint()

    fun show(peaks: FloatArray, audioSeconds: Double, total: Double, cuts: List<Double>) {
        this.peaks = peaks; this.audioSeconds = audioSeconds; this.total = maxOf(.001, total); this.cuts = cuts
        invalidate()
    }

    fun setTime(seconds: Double) { time = seconds; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (peaks.isEmpty() || w <= 0) return
        // One bar for every 3 pixels, spread over the video's length.
        var x = 0f
        while (x < w) {
            val from = (x / w * total * 20).toInt()
            val to = maxOf(from + 1, ((x + 3) / w * total * 20).toInt())
            var peak = 0f
            for (i in from until minOf(to, peaks.size)) peak = maxOf(peak, peaks[i])
            paint.color = if (x / w * total <= time) 0xFFE9B44C.toInt() else 0xFF5A5D66.toInt()
            val half = maxOf(1f, peak * h / 2)
            canvas.drawRect(x, h / 2 - half, x + 2, h / 2 + half, paint)
            x += 3
        }
        paint.color = 0x66FFFFFF
        for (c in cuts) canvas.drawRect((c / total * w).toFloat(), 0f, (c / total * w).toFloat() + 1, h, paint)
        paint.color = -1
        val px = (time / total * w).toFloat()
        canvas.drawRect(px - 1, 0f, px + 2, h, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || width <= 0) return false
        parent.requestDisallowInterceptTouchEvent(true)
        onSeek((event.x / width).coerceIn(0f, 1f) * total)
        return true
    }
}
