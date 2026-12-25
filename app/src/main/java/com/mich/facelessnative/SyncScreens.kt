package com.mich.facelessnative

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mich.facelessnative.engine.SyncMath
import com.mich.facelessnative.engine.SyncUnit

private fun clock(t: Double) = "%d:%04.1f".format((t / 60).toInt(), t % 60)

/**
 * Full-screen "tap along" editor: play the narration and tap as each next line starts.
 * [kept] are times already marked, so a mistake late in a long video does not mean starting over.
 */
class TapSyncScreen(
    private val activity: Activity, private val units: List<SyncUnit>, private val player: MediaPlayer,
    private val duration: Double, private val silences: List<Pair<Double, Double>>, kept: List<Double>,
    private val onSave: (List<Double>) -> Unit,
) {
    private val taps = ArrayList<Double>().apply { add(0.0); addAll(kept.drop(1).take(units.size - 1)) }
    private val handler = Handler(Looper.getMainLooper())
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
    private var slow = false
    private lateinit var header: TextView
    private lateinit var current: TextView
    private lateinit var next: TextView
    private lateinit var tapButton: Button
    private lateinit var playButton: Button

    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 100) }
    }

    fun show() {
        val d = activity.resources.displayMetrics.density
        val pad = (16 * d).toInt()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); setBackgroundColor(Color.rgb(10, 11, 14)) }
        fun label(size: Float, color: Int) = TextView(activity).apply { textSize = size; setTextColor(color); setPadding(0, pad / 2, 0, pad / 2) }
        fun button(text: String, action: () -> Unit) = Button(activity).apply { this.text = text; isAllCaps = false; setOnClickListener { action() } }
        header = label(13f, Color.LTGRAY); root.addView(header)
        root.addView(label(12f, Color.GRAY).apply { text = "NOW" })
        current = label(20f, Color.WHITE); root.addView(current)
        root.addView(label(12f, Color.rgb(214, 174, 91)).apply { text = "TAP WHEN YOU HEAR" })
        next = label(20f, Color.rgb(242, 216, 160)); root.addView(next)

        tapButton = button("TAP") {}
        tapButton.textSize = 28f
        // Mark on finger-down; a normal click waits until the finger lifts.
        tapButton.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) mark(); true }
        root.addView(tapButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(activity)
        fun LinearLayout.add(b: Button) = addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        playButton = button("Play") { if (player.isPlaying) pause() else play() }
        row.add(playButton)
        row.add(button("Undo") { undo() })
        root.addView(row)
        root.addView(CheckBox(activity).apply {
            text = "Slower playback (0.75×)"; setTextColor(Color.LTGRAY)
            setOnCheckedChangeListener { _, on -> slow = on; if (player.isPlaying) applySpeed() }
        })
        val end = LinearLayout(activity)
        end.add(button("Cancel") { close() })
        end.add(button("Save timing") { save() })
        root.addView(end)

        dialog.setContentView(root)
        dialog.setCancelable(false)
        dialog.show()
        player.seekTo(((taps.last() - 1.5).coerceAtLeast(0.0) * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
        tick.run()
    }

    private fun applySpeed() { player.playbackParams = PlaybackParams().setSpeed(if (slow) .75f else 1f) }

    private fun play() {
        if (player.currentPosition >= player.duration - 100) player.seekTo(0L, MediaPlayer.SEEK_CLOSEST)
        player.start()
        applySpeed() // only while playing: setting a speed on a paused player starts it
        refresh()
    }

    fun pause() {
        if (player.isPlaying) player.pause()
        refresh()
    }

    /** For the activity going to the background. */
    fun interrupt() { if (!closed) pause() }

    private fun mark() {
        if (!player.isPlaying) { play(); return }
        if (taps.size >= units.size) return
        val t = SyncMath.correctTap(player.currentPosition / 1000.0, if (slow) .11 else .15, silences)
        if (t > taps.last() + .15) taps.add(t)
        refresh()
    }

    private fun undo() {
        if (taps.size <= 1) return
        val removed = taps.removeAt(taps.lastIndex)
        player.seekTo((maxOf(0.0, removed - 2) * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
        refresh()
    }

    private fun refresh() {
        val i = taps.lastIndex
        header.text = "Line ${i + 1} of ${units.size}  ·  ${clock(player.currentPosition / 1000.0)} / ${clock(duration)}"
        current.text = units[i].text
        next.text = units.getOrNull(i + 1)?.text ?: "All lines marked. Press Save timing."
        playButton.text = if (player.isPlaying) "Pause" else "Play"
        tapButton.text = if (!player.isPlaying) "START" else if (taps.size >= units.size) "DONE" else "TAP"
    }

    private fun save() {
        val left = units.size - taps.size
        if (left == 0) return finish()
        pause()
        AlertDialog.Builder(activity).setTitle("$left lines not marked")
            .setMessage("They will be estimated from the remaining narration.")
            .setPositiveButton("Save anyway") { _, _ -> finish() }
            .setNegativeButton("Keep tapping", null).show()
    }

    private fun finish() {
        close()
        onSave(SyncMath.fill(units, taps, duration))
    }

    private var closed = false

    fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacks(tick)
        pause()
        // Restore normal speed for the preview. Setting it starts the player, so pause again.
        if (slow) { slow = false; applySpeed(); player.pause() }
        dialog.dismiss()
    }
}

/** Nudge each line's start time by a tenth of a second and listen to the result. */
fun showFineTune(activity: Activity, units: List<SyncUnit>, times: List<Double>, duration: Double,
                 player: MediaPlayer?, onSave: (List<Double>) -> Unit) {
    val starts = times.toMutableList()
    val handler = Handler(Looper.getMainLooper())
    val stop = Runnable { if (player?.isPlaying == true) player.pause() }
    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
    units.forEachIndexed { i, unit ->
        val label = TextView(activity)
        fun show() { label.text = "${clock(starts[i])}  ${unit.text}" }
        show()
        body.addView(label)
        val row = LinearLayout(activity).apply { gravity = Gravity.END }
        fun button(text: String, action: () -> Unit) =
            row.addView(Button(activity).apply { this.text = text; isAllCaps = false; setOnClickListener { action() } })
        fun move(by: Double) {
            val low = starts[i - 1] + .1
            val high = (starts.getOrNull(i + 1) ?: duration) - .1
            if (high >= low) starts[i] = (starts[i] + by).coerceIn(low, high)
            show()
        }
        if (i > 0) { button("−0.1 s") { move(-.1) }; button("+0.1 s") { move(.1) } }
        button("▶") {
            player?.let {
                handler.removeCallbacks(stop)
                it.seekTo((starts[i] * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
                it.start()
                handler.postDelayed(stop, 2500)
            }
        }
        body.addView(row)
    }
    AlertDialog.Builder(activity).setTitle("Fine-tune timing")
        .setView(ScrollView(activity).apply { addView(body) })
        .setPositiveButton("Save") { _, _ -> onSave(starts) }
        .setNegativeButton("Cancel", null)
        .setOnDismissListener { handler.removeCallbacks(stop); stop.run() }
        .show()
}
