package com.mich.facelessnative

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import com.mich.facelessnative.engine.AudioMasterTimeline
import com.mich.facelessnative.engine.CueKind
import com.mich.facelessnative.engine.Project
import com.mich.facelessnative.engine.Slice
import com.mich.facelessnative.engine.SyncMath
import com.mich.facelessnative.engine.TimingSource
import com.mich.facelessnative.engine.VisualCue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * CapCut-style compact multitrack timeline with a fixed center playhead:
 *  - Swipe left/right anywhere (with momentum fling) to scrub across scenes and words.
 *  - Pinch to zoom smoothly from full-project overview to word-level precision.
 *  - Tap a scene clip to select it; drag its thick white edge handles to trim with snap guides.
 *  - Long-press a scene clip to slide/reposition it along the master audio clock.
 *  - Tap a word segment or visual cue chip to jump or edit immediately.
 *
 * Tracks (compact mobile proportions):
 *  1. Ruler    — time ticks + blue diamond markers
 *  2. VISUALS  — hero scene strip with color accents, title, duration badge & trim handles
 *  3. AUDIO    — waveform peaks (gold = played) + subtle pause bands
 *  4. TEXT     — zoom-aware caption phrases / word pills (gold = CTC, teal = manual, muted = est.)
 *  5. EFFECTS  — word-anchored visual cue chips
 */
class TimelineEditorView(context: Context) : View(context) {
    private var project: Project? = null
    private var master: AudioMasterTimeline? = null
    private var peaks: FloatArray = FloatArray(0)
    private var duration: Double = 1.0
    private var playhead: Double = 0.0
    private var selectedScene: Int = 0
    private var scrollTime: Double = 0.0

    var pxPerSec: Float = 96f
        set(value) {
            val clamped = value.coerceIn(20f, 360f)
            if (clamped != field) {
                field = clamped
                invalidate()
            }
        }

    var onSeek: (Double) -> Unit = {}
    var onSelectScene: (Int) -> Unit = {}
    var onSceneBoundsChanged: (sceneIndex: Int, newStart: Double, newEnd: Double) -> Unit = { _, _, _ -> }
    var onCueTapped: (VisualCue) -> Unit = {}
    var onWordTapped: (Int) -> Unit = {}

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // Compact mobile dimensions (~148dp total height).
    private val rulerH = 20f * density
    private val visualsH = 44f * density
    private val audioH = 30f * density
    private val textH = 26f * density
    private val effectsH = 20f * density
    private val trackGap = 2.5f * density
    private val padBottom = 4f * density

    private val visualsTop = rulerH + trackGap
    private val audioTop = visualsTop + visualsH + trackGap
    private val textTop = audioTop + audioH + trackGap
    private val effectsTop = textTop + textH + trackGap

    private val handleHitW = 22f * density
    private val handleDrawW = 9f * density

    // Subtle scene accent palette so adjacent clips are easy to distinguish while swiping.
    private val sceneAccents = intArrayOf(
        0xFFD6AE5B.toInt(), // warm gold
        0xFF5D9CEB.toInt(), // sky blue
        0xFF58C7A8.toInt(), // mint teal
        0xFFE88B68.toInt(), // coral
        0xFFA988F5.toInt(), // soft violet
    )
    private val sceneFills = intArrayOf(
        0xFF2B251B.toInt(),
        0xFF1B2433.toInt(),
        0xFF1A2A27.toInt(),
        0xFF2D211D.toInt(),
        0xFF241F32.toInt(),
    )

    // Pre-allocated paints — zero allocations during onDraw().
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0D12.toInt() }
    private val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF11141B.toInt() }
    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF12151E.toInt() }
    private val trackBgAltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0F1219.toInt() }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F2432.toInt(); strokeWidth = density }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF394155.toInt(); strokeWidth = density }
    private val markerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x4D6CB8FF; strokeWidth = density }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pausePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26E9B44C }
    private val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F2EA.toInt() }
    private val handleGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF14161D.toInt(); strokeWidth = 1.6f * density }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC16181F.toInt() }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF2EEE4.toInt()
        textSize = 10.5f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9EA6B8.toInt()
        textSize = 8.8f * density
    }
    private val rulerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7D869B.toInt()
        textSize = 8.8f * density
        typeface = Typeface.MONOSPACE
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFECE7DB.toInt()
        textSize = 8.2f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val playheadLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        strokeWidth = 2f * density
    }
    private val playheadShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x77000000
        strokeWidth = 4.5f * density
    }
    private val snapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE9B44C.toInt()
        strokeWidth = 1.8f * density
    }
    private val tooltipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6D6AE5B.toInt() }
    private val tooltipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF14120D.toInt()
        textSize = 9.5f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val handleRect = RectF()
    private val diamond = Path()

    private enum class DragMode { NONE, SCROLL, TRIM_LEFT, TRIM_RIGHT, MOVE_SCENE }
    private var dragMode = DragMode.NONE
    private var dragScene = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragStartTime = 0.0
    private var origStart = 0.0
    private var origEnd = 0.0
    private var previewStart = 0.0
    private var previewEnd = 0.0
    private var snapGuideTime: Double? = null
    private var downMoved = false
    private var isScaling = false
    private var pendingLongPressSlice: Slice? = null

    private val longPressRunnable = Runnable {
        val sl = pendingLongPressSlice ?: return@Runnable
        if (!downMoved && !isScaling && dragMode == DragMode.SCROLL) {
            selectedScene = sl.index
            onSelectScene(sl.index)
            dragScene = sl.index
            dragMode = DragMode.MOVE_SCENE
            origStart = sl.start
            origEnd = sl.end
            previewStart = sl.start
            previewEnd = sl.end
            dragStartTime = xToTime(downX)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            parent?.requestDisallowInterceptTouchEvent(true)
            invalidate()
        }
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            isScaling = true
            mainHandler.removeCallbacks(longPressRunnable)
            scroller.forceFinished(true)
            dragMode = DragMode.NONE
            dragScene = -1
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val anchorTime = scrollTime
            pxPerSec = (pxPerSec * detector.scaleFactor).coerceIn(20f, 360f)
            scrollTime = anchorTime.coerceIn(0.0, duration)
            invalidate()
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            isScaling = false
        }
    })

    fun bind(
        project: Project?,
        master: AudioMasterTimeline?,
        peaks: FloatArray,
        duration: Double,
        selectedScene: Int,
    ) {
        this.project = project
        this.master = master
        this.peaks = peaks
        this.duration = max(1.0, max(duration, project?.total ?: 0.0))
        this.selectedScene = selectedScene
        scrollTime = scrollTime.coerceIn(0.0, this.duration)
        playhead = playhead.coerceIn(0.0, this.duration)
        invalidate()
    }

    fun setPlayhead(seconds: Double) {
        val clamped = seconds.coerceIn(0.0, duration)
        playhead = clamped
        if (dragMode == DragMode.NONE && scroller.isFinished) {
            scrollTime = clamped
        }
        invalidate()
    }

    fun scrollToTime(seconds: Double, animate: Boolean = false) {
        val clamped = seconds.coerceIn(0.0, duration)
        playhead = clamped
        if (animate) {
            val fromPx = (scrollTime * pxPerSec).toInt()
            val toPx = (clamped * pxPerSec).toInt()
            scroller.forceFinished(true)
            scroller.startScroll(fromPx, 0, toPx - fromPx, 0, 220)
            postInvalidateOnAnimation()
        } else {
            scroller.forceFinished(true)
            scrollTime = clamped
            invalidate()
        }
    }

    fun setSelectedScene(index: Int) {
        selectedScene = index
        invalidate()
    }

    private fun centerX(): Float = width / 2f
    private fun timeToX(sec: Double): Float = centerX() + ((sec - scrollTime) * pxPerSec).toFloat()
    private fun xToTime(x: Float): Double = (scrollTime + (x - centerX()) / pxPerSec).coerceIn(0.0, duration)

    private fun totalHeightPx(): Int =
        (effectsTop + effectsH + padBottom).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(totalHeightPx(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val newTime = (scroller.currX / pxPerSec.toDouble()).coerceIn(0.0, duration)
            if (abs(newTime - scrollTime) > 0.0005) {
                scrollTime = newTime
                playhead = newTime
                onSeek(newTime)
            }
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Track backgrounds.
        canvas.drawRect(0f, rulerH, w, visualsTop + visualsH, trackBgPaint)
        canvas.drawRect(0f, audioTop, w, audioTop + audioH, trackBgAltPaint)
        canvas.drawRect(0f, textTop, w, textTop + textH, trackBgPaint)
        canvas.drawRect(0f, effectsTop, w, effectsTop + effectsH, trackBgAltPaint)

        // Subtle horizontal separators.
        canvas.drawLine(0f, visualsTop + visualsH + trackGap * 0.5f, w, visualsTop + visualsH + trackGap * 0.5f, linePaint)
        canvas.drawLine(0f, audioTop + audioH + trackGap * 0.5f, w, audioTop + audioH + trackGap * 0.5f, linePaint)
        canvas.drawLine(0f, textTop + textH + trackGap * 0.5f, w, textTop + textH + trackGap * 0.5f, linePaint)

        val visibleStart = max(0.0, xToTime(0f) - 0.5)
        val visibleEnd = min(duration, xToTime(w) + 0.5)

        drawRulerAndMarkers(canvas, w, h, visibleStart, visibleEnd)
        drawVisualsTrack(canvas, w, visualsTop, visualsH, visibleStart, visibleEnd)
        drawAudioTrack(canvas, w, audioTop, audioH, visibleStart, visibleEnd)
        drawTextTrack(canvas, w, textTop, textH, visibleStart, visibleEnd)
        drawEffectsTrack(canvas, w, effectsTop, effectsH, visibleStart, visibleEnd)

        // Live gold snap guide while trimming or sliding a scene.
        snapGuideTime?.let { st ->
            val sx = timeToX(st)
            canvas.drawLine(sx, rulerH, sx, h, snapPaint)
        }

        // Fixed center white playhead (CapCut style).
        val cx = centerX()
        canvas.drawLine(cx, 0f, cx, h, playheadShadowPaint)
        canvas.drawLine(cx, 0f, cx, h, playheadLinePaint)
        diamond.reset()
        diamond.moveTo(cx - 5.5f * density, 0f)
        diamond.lineTo(cx + 5.5f * density, 0f)
        diamond.lineTo(cx + 5.5f * density, 4f * density)
        diamond.lineTo(cx, 9f * density)
        diamond.lineTo(cx - 5.5f * density, 4f * density)
        diamond.close()
        canvas.drawPath(diamond, playheadLinePaint)

        // Subtle left-side micro labels for orientation.
        drawMiniLabels(canvas)

        // Floating trim/move duration badge.
        if (dragScene >= 0 && (dragMode == DragMode.TRIM_LEFT || dragMode == DragMode.TRIM_RIGHT || dragMode == DragMode.MOVE_SCENE)) {
            val mid = timeToX((previewStart + previewEnd) / 2.0).coerceIn(38f * density, w - 38f * density)
            val txt = "%.1fs".format(previewEnd - previewStart)
            rect.set(mid - 24f * density, rulerH + 1f * density, mid + 24f * density, rulerH + 15f * density)
            canvas.drawRoundRect(rect, 7f * density, 7f * density, tooltipBgPaint)
            canvas.drawText(txt, mid, rulerH + 11.2f * density, tooltipTextPaint)
        }
    }

    private fun drawMiniLabels(canvas: Canvas) {
        val labelX = 6f * density
        tagTextPaint.color = 0xAA9EA6B8.toInt()
        canvas.drawText("SC", labelX, visualsTop + 10f * density, tagTextPaint)
        canvas.drawText("AU", labelX, audioTop + 10f * density, tagTextPaint)
        canvas.drawText("TX", labelX, textTop + 10f * density, tagTextPaint)
        canvas.drawText("FX", labelX, effectsTop + 10f * density, tagTextPaint)
        tagTextPaint.color = 0xFFECE7DB.toInt()
    }

    private fun drawRulerAndMarkers(canvas: Canvas, w: Float, h: Float, visibleStart: Double, visibleEnd: Double) {
        canvas.drawRect(0f, 0f, w, rulerH, rulerBgPaint)
        canvas.drawLine(0f, rulerH, w, rulerH, linePaint)

        val step = when {
            pxPerSec >= 180f -> 0.5
            pxPerSec >= 85f -> 1.0
            pxPerSec >= 42f -> 2.0
            else -> 5.0
        }
        val firstTick = Math.floor(visibleStart / step) * step
        var t = max(0.0, firstTick)
        while (t <= visibleEnd + step * 0.5 && t <= duration + 0.001) {
            val x = timeToX(t)
            if (x in -20f..(w + 20f)) {
                canvas.drawLine(x, rulerH - 5f * density, x, rulerH, tickPaint)
                val label = if (step < 1.0) "%.1f".format(t) else if (t >= 60.0) "%d:%02d".format((t / 60).toInt(), (t % 60).toInt()) else "${t.toInt()}s"
                canvas.drawText(label, x + 3f * density, rulerH - 6.5f * density, rulerTextPaint)
            }
            t += step
        }

        // User timing markers.
        val markers = master?.markers ?: return
        for (i in markers.indices) {
            val m = markers[i]
            val mx = timeToX(m.time)
            if (mx < -10f || mx > w + 10f) continue
            clipPaint.color = 0xFF6CB8FF.toInt()
            diamond.reset()
            diamond.moveTo(mx, 2f * density)
            diamond.lineTo(mx + 4.5f * density, 7f * density)
            diamond.lineTo(mx, 12f * density)
            diamond.lineTo(mx - 4.5f * density, 7f * density)
            diamond.close()
            canvas.drawPath(diamond, clipPaint)
            canvas.drawLine(mx, 12f * density, mx, h, markerLinePaint)
        }
    }

    private fun drawVisualsTrack(canvas: Canvas, w: Float, top: Float, th: Float, visibleStart: Double, visibleEnd: Double) {
        val p = project
        if (p == null || p.slices.isEmpty()) {
            subTextPaint.color = 0xFF7D869B.toInt()
            canvas.drawText("Import JSON project to see scene clips", centerX() - 88f * density, top + th * 0.56f, subTextPaint)
            return
        }

        for (i in p.slices.indices) {
            val sl = p.slices[i]
            val isDragging = (dragMode == DragMode.MOVE_SCENE || dragMode == DragMode.TRIM_LEFT || dragMode == DragMode.TRIM_RIGHT) && dragScene == sl.index
            val s = if (isDragging) previewStart else sl.start
            val e = if (isDragging) previewEnd else sl.end
            if (!isDragging && (e < visibleStart || s > visibleEnd)) continue

            val x0 = timeToX(s) + 1.2f * density
            val x1 = max(x0 + 8f * density, timeToX(e) - 1.2f * density)
            if (x1 < -16f || x0 > w + 16f) continue

            val isSel = sl.index == selectedScene
            val accent = sceneAccents[sl.index % sceneAccents.size]
            val fill = if (isSel) 0xFF342C1F.toInt() else sceneFills[sl.index % sceneFills.size]
            val padY = if (isSel) 2f * density else 3.5f * density
            rect.set(x0, top + padY, x1, top + th - padY)

            clipPaint.color = fill
            canvas.drawRoundRect(rect, 6f * density, 6f * density, clipPaint)

            // Top colored accent stripe inside each clip.
            canvas.save()
            canvas.clipRect(rect)
            clipPaint.color = if (isSel) 0xFFE9B44C.toInt() else accent
            canvas.drawRect(x0, top + padY, x1, top + padY + 3.2f * density, clipPaint)
            canvas.restore()

            // Clip border.
            strokePaint.color = if (isSel) 0xFFF5F2EA.toInt() else (accent and 0x00FFFFFF) or 0x88000000.toInt()
            strokePaint.strokeWidth = if (isSel) 1.8f * density else 1f * density
            canvas.drawRoundRect(rect, 6f * density, 6f * density, strokePaint)

            // Selected clip left/right CapCut-style white trim handles.
            val clipW = x1 - x0
            if (isSel && clipW > 26f * density) {
                val hw = handleDrawW
                handleRect.set(x0 - 0.5f, top + padY, x0 + hw, top + th - padY)
                canvas.drawRoundRect(handleRect, 4f * density, 4f * density, handlePaint)
                val lx = handleRect.centerX()
                canvas.drawLine(lx, handleRect.top + 10f * density, lx, handleRect.bottom - 10f * density, handleGripPaint)

                handleRect.set(x1 - hw, top + padY, x1 + 0.5f, top + th - padY)
                canvas.drawRoundRect(handleRect, 4f * density, 4f * density, handlePaint)
                val rx = handleRect.centerX()
                canvas.drawLine(rx, handleRect.top + 10f * density, rx, handleRect.bottom - 10f * density, handleGripPaint)
            }

            // Scene title & duration pill.
            if (clipW > 30f * density) {
                val insetL = if (isSel) handleDrawW + 5f * density else 7f * density
                val insetR = if (isSel) handleDrawW + 4f * density else 6f * density
                canvas.save()
                canvas.clipRect(x0 + insetL - 2f, top + padY, x1 - insetR + 2f, top + th - padY)
                titlePaint.color = if (isSel) 0xFFFFF4D6.toInt() else 0xFFE8EBF2.toInt()
                canvas.drawText("${sl.index + 1}. ${sl.scene.name}", x0 + insetL, top + th * 0.48f, titlePaint)
                subTextPaint.color = if (isSel) 0xFFD6AE5B.toInt() else 0xFF9EA6B8.toInt()
                canvas.drawText("%.1fs".format(e - s), x0 + insetL, top + th * 0.78f, subTextPaint)
                canvas.restore()
            }
        }
    }

    private fun drawAudioTrack(canvas: Canvas, w: Float, top: Float, th: Float, visibleStart: Double, visibleEnd: Double) {
        val pauses = master?.pauses
        if (pauses != null) {
            for (i in pauses.indices) {
                val (a, b) = pauses[i]
                if (b < visibleStart || a > visibleEnd) continue
                canvas.drawRect(timeToX(a), top, timeToX(b), top + th, pausePaint)
            }
        }
        if (peaks.isEmpty()) {
            subTextPaint.color = 0xFF667085.toInt()
            canvas.drawText("Add narration audio for waveform", centerX() - 78f * density, top + th * 0.62f, subTextPaint)
            return
        }
        val midY = top + th / 2f
        val maxHalf = th * 0.42f
        val stepPx = 3f * density
        val barW = 1.9f * density
        val startX = max(0f, timeToX(0.0))
        val endX = min(w, timeToX(duration))
        var x = startX
        while (x < endX) {
            val t0 = xToTime(x)
            val t1 = xToTime(x + stepPx)
            val i0 = (t0 * 20).toInt().coerceIn(0, peaks.lastIndex)
            val i1 = max(i0 + 1, (t1 * 20).toInt().coerceAtMost(peaks.size))
            var peak = 0f
            for (i in i0 until i1) if (peaks[i] > peak) peak = peaks[i]
            val half = max(1.4f * density, peak * maxHalf)
            wavePaint.color = if (t0 <= scrollTime) 0xFFE9B44C.toInt() else 0xFF475166.toInt()
            canvas.drawRect(x, midY - half, x + barW, midY + half, wavePaint)
            x += stepPx
        }
    }

    private fun drawTextTrack(canvas: Canvas, w: Float, top: Float, th: Float, visibleStart: Double, visibleEnd: Double) {
        val m = master
        if (m != null && m.words.isNotEmpty()) {
            if (pxPerSec < 82f) {
                for (i in m.sentences.indices) {
                    val seg = m.sentences[i]
                    if (seg.end < visibleStart || seg.start > visibleEnd) continue
                    val x0 = timeToX(seg.start) + 1f
                    val x1 = max(x0 + 6f, timeToX(seg.end) - 1f)
                    if (x1 < 0f || x0 > w) continue
                    rect.set(x0, top + 3f * density, x1, top + th - 3f * density)
                    clipPaint.color = 0xFF1E2636.toInt()
                    canvas.drawRoundRect(rect, 4f * density, 4f * density, clipPaint)
                    strokePaint.color = 0xFF3E557A.toInt()
                    strokePaint.strokeWidth = 0.9f * density
                    canvas.drawRoundRect(rect, 4f * density, 4f * density, strokePaint)
                    if (x1 - x0 > 22f * density) {
                        canvas.save()
                        canvas.clipRect(rect)
                        subTextPaint.color = 0xFFC8D2E5.toInt()
                        canvas.drawText(seg.text, x0 + 5f * density, top + th * 0.64f, subTextPaint)
                        canvas.restore()
                    }
                }
                return
            }
            for (i in m.words.indices) {
                val word = m.words[i]
                if (word.end < visibleStart || word.start > visibleEnd) continue
                val x0 = timeToX(word.start) + 0.8f
                val x1 = max(x0 + 4f, timeToX(word.end) - 0.8f)
                if (x1 < 0f || x0 > w) continue
                rect.set(x0, top + 3f * density, x1, top + th - 3f * density)
                val fill = when (word.source) {
                    TimingSource.ALIGNED -> 0xFF3E331A.toInt()
                    TimingSource.MANUAL -> 0xFF193732.toInt()
                    TimingSource.ESTIMATED -> 0xFF1F2430.toInt()
                }
                val border = when (word.source) {
                    TimingSource.ALIGNED -> 0xFFD6AE5B.toInt()
                    TimingSource.MANUAL -> 0xFF5CE0BE.toInt()
                    TimingSource.ESTIMATED -> 0xFF424A5C.toInt()
                }
                clipPaint.color = fill
                canvas.drawRoundRect(rect, 3f * density, 3f * density, clipPaint)
                strokePaint.color = border
                strokePaint.strokeWidth = 0.9f * density
                canvas.drawRoundRect(rect, 3f * density, 3f * density, strokePaint)
                if (x1 - x0 > 18f * density) {
                    canvas.save()
                    canvas.clipRect(rect)
                    subTextPaint.color = 0xFFF2ECE0.toInt()
                    canvas.drawText(word.text, x0 + 4f * density, top + th * 0.64f, subTextPaint)
                    canvas.restore()
                }
            }
            return
        }

        // Fallback: caption phrases from project slices.
        val p = project ?: return
        for (i in p.slices.indices) {
            val sl = p.slices[i]
            if (sl.end < visibleStart || sl.start > visibleEnd) continue
            val toks = sl.scene.narration.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (toks.isEmpty()) continue
            val phrases = SyncMath.phrases(toks)
            val syncWords = sl.scene.sync?.words.orEmpty()
            for (range in phrases) {
                val s = if (syncWords.size == toks.size && syncWords[range.first].start != null) syncWords[range.first].start!!
                else sl.start + (range.first.toDouble() / toks.size) * sl.duration
                val e = if (syncWords.size == toks.size) syncWords[range.last].end
                else sl.start + ((range.last + 1).toDouble() / toks.size) * sl.duration
                if (e < visibleStart || s > visibleEnd) continue
                val x0 = timeToX(s) + 1f
                val x1 = max(x0 + 6f, timeToX(e) - 1f)
                rect.set(x0, top + 3f * density, x1, top + th - 3f * density)
                clipPaint.color = 0xFF1C212E.toInt()
                canvas.drawRoundRect(rect, 3f * density, 3f * density, clipPaint)
                if (x1 - x0 > 22f * density) {
                    canvas.save()
                    canvas.clipRect(rect)
                    subTextPaint.color = 0xFFB0B8CC.toInt()
                    canvas.drawText(toks.slice(range).joinToString(" "), x0 + 4f * density, top + th * 0.64f, subTextPaint)
                    canvas.restore()
                }
            }
        }
    }

    private fun drawEffectsTrack(canvas: Canvas, w: Float, top: Float, th: Float, visibleStart: Double, visibleEnd: Double) {
        val cues = master?.cues ?: project?.visualCues.orEmpty()
        if (cues.isEmpty()) {
            subTextPaint.color = 0xFF5D657A.toInt()
            canvas.drawText("+ Cue to attach camera/text effects to words", centerX() - 96f * density, top + th * 0.68f, subTextPaint)
            return
        }
        for (i in cues.indices) {
            val cue = cues[i]
            val end = cue.time + cue.durationSec
            if (end < visibleStart - 0.5 || cue.time > visibleEnd + 0.5) continue
            val x0 = timeToX(cue.time)
            val x1 = max(x0 + 28f * density, timeToX(end))
            if (x1 < 0f || x0 > w) continue
            rect.set(x0, top + 2f * density, x1, top + th - 2f * density)
            val base = cue.kind.colorHex
            clipPaint.color = (base and 0x00FFFFFF) or 0x3A000000
            canvas.drawRoundRect(rect, 4f * density, 4f * density, clipPaint)
            strokePaint.color = base
            strokePaint.strokeWidth = 1.2f * density
            canvas.drawRoundRect(rect, 4f * density, 4f * density, strokePaint)
            canvas.save()
            canvas.clipRect(rect)
            tagTextPaint.color = base
            val tag = if (cue.label.isNotBlank() && cue.kind == CueKind.TEXT_POP) cue.label else cue.kind.shortTag
            canvas.drawText(tag, x0 + 4f * density, top + th * 0.68f, tagTextPaint)
            canvas.restore()
        }
        tagTextPaint.color = 0xFFECE7DB.toInt()
    }

    private fun hitSlice(x: Float): Slice? {
        val p = project ?: return null
        val t = xToTime(x)
        return p.slices.firstOrNull { t >= it.start && t <= it.end }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (isScaling) return true

        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                downX = x
                downY = y
                lastX = x
                downMoved = false
                snapGuideTime = null
                pendingLongPressSlice = null
                dragScene = -1
                dragMode = DragMode.SCROLL
                parent?.requestDisallowInterceptTouchEvent(true)

                // Check trim handles of the currently selected scene first (big touch target!).
                if (y in visualsTop..(visualsTop + visualsH)) {
                    val selSlice = project?.slices?.getOrNull(selectedScene)
                    if (selSlice != null) {
                        val x0 = timeToX(selSlice.start)
                        val x1 = timeToX(selSlice.end)
                        if (abs(x - x0) <= handleHitW && (x1 - x0) > 20f * density) {
                            dragScene = selSlice.index
                            dragMode = DragMode.TRIM_LEFT
                            origStart = selSlice.start
                            origEnd = selSlice.end
                            previewStart = selSlice.start
                            previewEnd = selSlice.end
                            dragStartTime = xToTime(x)
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            return true
                        }
                        if (abs(x - x1) <= handleHitW && (x1 - x0) > 20f * density) {
                            dragScene = selSlice.index
                            dragMode = DragMode.TRIM_RIGHT
                            origStart = selSlice.start
                            origEnd = selSlice.end
                            previewStart = selSlice.start
                            previewEnd = selSlice.end
                            dragStartTime = xToTime(x)
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            return true
                        }
                    }
                    // Queue long-press to slide/move a scene clip; quick horizontal swipe scrolls timeline!
                    val sl = hitSlice(x)
                    if (sl != null) {
                        pendingLongPressSlice = sl
                        mainHandler.postDelayed(longPressRunnable, 340L)
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val totalDx = x - downX
                val dx = x - lastX
                lastX = x
                if (abs(totalDx) > touchSlop || abs(y - downY) > touchSlop) {
                    downMoved = true
                    mainHandler.removeCallbacks(longPressRunnable)
                }

                when (dragMode) {
                    DragMode.TRIM_LEFT -> {
                        val dt = (totalDx / pxPerSec).toDouble()
                        val (snapped, guide) = master?.snap(origStart + dt) ?: (origStart + dt to null)
                        previewStart = snapped.coerceIn(0.0, origEnd - 0.2)
                        previewEnd = origEnd
                        snapGuideTime = guide
                        invalidate()
                    }
                    DragMode.TRIM_RIGHT -> {
                        val dt = (totalDx / pxPerSec).toDouble()
                        val (snapped, guide) = master?.snap(origEnd + dt) ?: (origEnd + dt to null)
                        previewStart = origStart
                        previewEnd = snapped.coerceIn(origStart + 0.2, duration)
                        snapGuideTime = guide
                        invalidate()
                    }
                    DragMode.MOVE_SCENE -> {
                        val len = origEnd - origStart
                        val dt = (totalDx / pxPerSec).toDouble()
                        val (snapped, guide) = master?.snap(origStart + dt) ?: (origStart + dt to null)
                        val clamped = snapped.coerceIn(0.0, max(0.0, duration - len))
                        previewStart = clamped
                        previewEnd = clamped + len
                        snapGuideTime = guide
                        invalidate()
                    }
                    DragMode.SCROLL -> {
                        // Swipe right moves timeline right -> earlier time under center playhead.
                        scrollTime = (scrollTime - dx / pxPerSec.toDouble()).coerceIn(0.0, duration)
                        playhead = scrollTime
                        onSeek(scrollTime)
                        invalidate()
                    }
                    DragMode.NONE -> {}
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                mainHandler.removeCallbacks(longPressRunnable)
                if (dragScene >= 0 && (dragMode == DragMode.TRIM_LEFT || dragMode == DragMode.TRIM_RIGHT || dragMode == DragMode.MOVE_SCENE)) {
                    if (downMoved || dragMode == DragMode.MOVE_SCENE) {
                        onSceneBoundsChanged(dragScene, previewStart, previewEnd)
                    }
                } else if (!downMoved) {
                    handleTap(x, y)
                } else if (dragMode == DragMode.SCROLL) {
                    velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    val vx = velocityTracker?.xVelocity ?: 0f
                    if (abs(vx) > minFlingVelocity) {
                        val startPx = (scrollTime * pxPerSec).toInt()
                        val maxPx = (duration * pxPerSec).toInt()
                        scroller.fling(startPx, 0, (-vx).toInt(), 0, 0, maxPx, 0, 0)
                        postInvalidateOnAnimation()
                    }
                }
                cleanupTouch()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                cleanupTouch()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleTap(x: Float, y: Float) {
        if (y in visualsTop..(visualsTop + visualsH)) {
            val sl = hitSlice(x)
            if (sl != null) {
                selectedScene = sl.index
                onSelectScene(sl.index)
                scrollToTime(xToTime(x), animate = true)
                onSeek(xToTime(x))
                invalidate()
                return
            }
        }
        if (y in effectsTop..(effectsTop + effectsH)) {
            val cues = master?.cues ?: project?.visualCues.orEmpty()
            val t = xToTime(x)
            val hit = cues.firstOrNull { t >= it.time - 0.15 && t <= it.time + max(0.4, it.durationSec) }
            if (hit != null) {
                onCueTapped(hit)
                return
            }
        }
        if (y in textTop..(textTop + textH)) {
            val t = xToTime(x)
            val wi = master?.nearestWordIndex(t)
            if (wi != null) {
                onWordTapped(wi)
                val wt = master!!.words[wi].start
                scrollToTime(wt, animate = true)
                onSeek(wt)
                return
            }
        }
        val target = xToTime(x)
        scrollToTime(target, animate = true)
        onSeek(target)
    }

    private fun cleanupTouch() {
        velocityTracker?.recycle()
        velocityTracker = null
        dragMode = DragMode.NONE
        dragScene = -1
        pendingLongPressSlice = null
        snapGuideTime = null
        invalidate()
    }
}
