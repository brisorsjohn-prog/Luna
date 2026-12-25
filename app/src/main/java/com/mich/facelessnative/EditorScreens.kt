package com.mich.facelessnative

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.mich.facelessnative.engine.AudioMasterTimeline
import com.mich.facelessnative.engine.CueKind
import com.mich.facelessnative.engine.MatchSuggestion
import com.mich.facelessnative.engine.Scene
import com.mich.facelessnative.engine.SentenceSegment
import com.mich.facelessnative.engine.TimingMarker
import com.mich.facelessnative.engine.TimingSource
import com.mich.facelessnative.engine.VisualCue

private fun fmtTime(t: Double): String {
    val safe = if (t.isFinite() && t > 0.0) t else 0.0
    return "%d:%04.1f".format((safe / 60).toInt(), safe % 60)
}

private fun chipBg(fill: Int, stroke: Int, dp: Float) = GradientDrawable().apply {
    setColor(fill)
    setStroke(dp.toInt().coerceAtLeast(1), stroke)
    cornerRadius = 10f * dp
}

private fun safePausePlayer(player: MediaPlayer?) {
    if (player == null) return
    runCatching {
        if (player.isPlaying) player.pause()
    }
}

private fun safeSeekAndPlay(player: MediaPlayer?, startSec: Double, endSec: Double, handler: Handler, stopRun: Runnable) {
    if (player == null) return
    runCatching {
        handler.removeCallbacks(stopRun)
        val durMs = player.duration.toLong().coerceAtLeast(0L)
        if (durMs <= 0L) return@runCatching
        val startMs = (startSec * 1000.0).toLong().coerceIn(0L, maxOf(0L, durMs - 50L))
        player.seekTo(startMs, MediaPlayer.SEEK_CLOSEST)
        player.start()
        val playMs = ((endSec - startSec + 0.15) * 1000.0).toLong().coerceIn(350L, 15000L)
        handler.postDelayed(stopRun, playMs)
    }
}

private fun canShowDialog(activity: Activity): Boolean = !activity.isFinishing && !activity.isDestroyed

private fun studioButton(activity: Activity, label: String, gold: Boolean = false, action: () -> Unit): Button {
    val dp = activity.resources.displayMetrics.density
    return Button(activity).apply {
        text = label
        isAllCaps = false
        textSize = 11.5f
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
        setTextColor(if (gold) Color.rgb(18, 16, 12) else Color.rgb(246, 196, 83))
        background = chipBg(
            if (gold) Color.rgb(246, 196, 83) else Color.rgb(30, 34, 42),
            if (gold) Color.rgb(255, 224, 140) else Color.rgb(90, 78, 52),
            dp,
        )
        setOnClickListener {
            runCatching { action() }
        }
    }
}

/**
 * Word-level Transcript Editor (crash-safe):
 * Shows recognised/aligned words grouped by sentence & paragraph with source badges (CTC/MAN/EST).
 * Tap any word to seek playback, edit word text, or nudge start/end timestamps manually.
 * Updating a word's time automatically propagates to any VisualCue anchored to that word.
 */
fun showWordTranscriptEditor(
    activity: Activity,
    master: AudioMasterTimeline,
    player: MediaPlayer?,
    rawTranscriptFallback: String?,
    onSeek: (Double) -> Unit,
    onEditRawText: () -> Unit,
    onChanged: () -> Unit,
) {
    if (!canShowDialog(activity)) return
    val dp = activity.resources.displayMetrics.density
    val handler = Handler(Looper.getMainLooper())
    val stopRun = Runnable { safePausePlayer(player) }
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
        setBackgroundColor(Color.rgb(12, 15, 20))
    }

    val summary = TextView(activity).apply {
        text = "${master.words.size} words · ${master.alignedCount()} aligned · ${master.manualCount()} manual · ${master.sentences.size} sentences"
        textSize = 12f
        setTextColor(Color.rgb(246, 196, 83))
        setPadding(0, 0, 0, (8 * dp).toInt())
    }
    body.addView(summary)

    fun refreshSummary() {
        summary.text = "${master.words.size} words · ${master.alignedCount()} aligned · ${master.manualCount()} manual · ${master.sentences.size} sentences"
    }

    if (master.words.isEmpty()) {
        body.addView(TextView(activity).apply {
            text = rawTranscriptFallback?.takeIf { it.isNotBlank() }
                ?: "No timed words yet. Import visuals + narration audio and run Align Words (Local) or Transcribe."
            setTextColor(Color.LTGRAY)
            textSize = 12.5f
        })
    } else {
        var lastPara = -1
        master.sentences.forEach { seg ->
            if (seg.paragraphIndex != lastPara) {
                lastPara = seg.paragraphIndex
                body.addView(TextView(activity).apply {
                    text = "PARAGRAPH ${seg.paragraphIndex + 1}"
                    textSize = 10f
                    letterSpacing = 0.12f
                    setTextColor(Color.rgb(141, 149, 158))
                    setPadding(0, (8 * dp).toInt(), 0, (3 * dp).toInt())
                })
            }
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = chipBg(Color.rgb(19, 24, 30), Color.rgb(48, 55, 68), dp)
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            }
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(activity).apply {
                text = "S${seg.index + 1}  ${fmtTime(seg.start)}–${fmtTime(seg.end)}"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(244, 241, 233))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            header.addView(studioButton(activity, "▶ Play") {
                runCatching { onSeek(seg.start) }
                safeSeekAndPlay(player, seg.start, seg.end, handler, stopRun)
            })
            card.addView(header)

            val wordsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val startIdx = seg.wordStart.coerceIn(0, master.words.lastIndex)
            val endIdx = seg.wordEndInclusive.coerceIn(startIdx, master.words.lastIndex)
            for (wi in startIdx..endIdx) {
                val w = master.words.getOrNull(wi) ?: continue
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (3 * dp).toInt(), 0, (3 * dp).toInt())
                }
                fun badgeColorFor(src: TimingSource) = when (src) {
                    TimingSource.ALIGNED -> Color.rgb(246, 196, 83)
                    TimingSource.MANUAL -> Color.rgb(102, 223, 192)
                    TimingSource.ESTIMATED -> Color.rgb(150, 158, 174)
                }
                val wordLabel = TextView(activity).apply {
                    text = "${w.text}  [${w.source.tag}] ${"%.2f".format(w.start)}–${"%.2f".format(w.end)}s"
                    textSize = 12f
                    setTextColor(badgeColorFor(w.source))
                    setOnClickListener {
                        val current = master.words.getOrNull(wi) ?: return@setOnClickListener
                        runCatching { onSeek(current.start) }
                        showEditSingleWordDialog(activity, master, wi) {
                            master.words.getOrNull(wi)?.let { updated ->
                                text = "${updated.text}  [${updated.source.tag}] ${"%.2f".format(updated.start)}–${"%.2f".format(updated.end)}s"
                                setTextColor(badgeColorFor(updated.source))
                            }
                            refreshSummary()
                            onChanged()
                        }
                    }
                }
                row.addView(wordLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(studioButton(activity, "−") {
                    val cur = master.words.getOrNull(wi) ?: return@studioButton
                    master.updateWord(wi, newStart = cur.start - 0.05, newEnd = cur.end - 0.05)
                    master.words.getOrNull(wi)?.let { updated ->
                        wordLabel.text = "${updated.text}  [${updated.source.tag}] ${"%.2f".format(updated.start)}–${"%.2f".format(updated.end)}s"
                        wordLabel.setTextColor(badgeColorFor(updated.source))
                    }
                    refreshSummary()
                    onChanged()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (4 * dp).toInt()
                })
                row.addView(studioButton(activity, "+") {
                    val cur = master.words.getOrNull(wi) ?: return@studioButton
                    master.updateWord(wi, newStart = cur.start + 0.05, newEnd = cur.end + 0.05)
                    master.words.getOrNull(wi)?.let { updated ->
                        wordLabel.text = "${updated.text}  [${updated.source.tag}] ${"%.2f".format(updated.start)}–${"%.2f".format(updated.end)}s"
                        wordLabel.setTextColor(badgeColorFor(updated.source))
                    }
                    refreshSummary()
                    onChanged()
                })
                wordsBox.addView(row)
            }
            card.addView(wordsBox)
            body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * dp).toInt() })
        }
    }

    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Word Editor")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Done", null)
            .setNeutralButton("Edit raw text") { _, _ -> onEditRawText() }
            .setOnDismissListener {
                handler.removeCallbacks(stopRun)
                safePausePlayer(player)
            }
            .show()
    }
}

private fun showEditSingleWordDialog(
    activity: Activity,
    master: AudioMasterTimeline,
    wordIndex: Int,
    onSaved: () -> Unit,
) {
    if (!canShowDialog(activity)) return
    val w = master.words.getOrNull(wordIndex) ?: return
    val dp = activity.resources.displayMetrics.density
    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
    }
    val textEdit = EditText(activity).apply { setText(w.text); hint = "Word text"; setTextColor(Color.WHITE) }
    val startEdit = EditText(activity).apply {
        setText("%.3f".format(w.start))
        hint = "Start (sec)"
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        setTextColor(Color.WHITE)
    }
    val endEdit = EditText(activity).apply {
        setText("%.3f".format(w.end))
        hint = "End (sec)"
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        setTextColor(Color.WHITE)
    }
    box.addView(TextView(activity).apply { text = "Word text (visual cues anchored here follow automatically):"; setTextColor(Color.LTGRAY); textSize = 11.5f })
    box.addView(textEdit)
    box.addView(TextView(activity).apply { text = "Start time (seconds):"; setTextColor(Color.LTGRAY); textSize = 11.5f })
    box.addView(startEdit)
    box.addView(TextView(activity).apply { text = "End time (seconds):"; setTextColor(Color.LTGRAY); textSize = 11.5f })
    box.addView(endEdit)

    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Edit word #${wordIndex + 1}")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                master.updateWord(
                    wordIndex,
                    newText = textEdit.text.toString(),
                    newStart = startEdit.text.toString().toDoubleOrNull(),
                    newEnd = endEdit.text.toString().toDoubleOrNull(),
                    markManual = true,
                )
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/**
 * Manual Word/Sentence-to-Visual Sync dialog:
 * Lets the user listen to each spoken narration phrase and choose which imported visual matches it.
 * Timing follows the narration master clock from the local forced-alignment model.
 */
fun showAssistedSyncDialog(
    activity: Activity,
    sentences: List<SentenceSegment>,
    libraryScenes: List<Scene>,
    player: MediaPlayer?,
    onApply: (List<Pair<SentenceSegment, Int>>) -> Unit,
) {
    if (!canShowDialog(activity) || sentences.isEmpty() || libraryScenes.isEmpty()) return
    val dp = activity.resources.displayMetrics.density
    val handler = Handler(Looper.getMainLooper())
    val stopRun = Runnable { safePausePlayer(player) }
    val choices = IntArray(sentences.size) { i ->
        sentences[i].assignedSceneIndex?.coerceIn(libraryScenes.indices)
            ?: (i * libraryScenes.size / sentences.size).coerceIn(libraryScenes.indices)
    }
    val names = libraryScenes.mapIndexed { i, s ->
        val tag = if (s.kind == "draw") "${s.layers.size}L" else s.kind
        "${i + 1}. ${s.name} [$tag]"
    }.toTypedArray()

    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        setBackgroundColor(Color.rgb(12, 15, 20))
    }
    body.addView(TextView(activity).apply {
        text = "Listen to each spoken phrase and pick the imported visual that matches it. Scene cuts lock automatically to your narration timing."
        textSize = 12f
        setTextColor(Color.rgb(184, 192, 212))
        setPadding(0, 0, 0, (10 * dp).toInt())
    })
    sentences.forEachIndexed { i, seg ->
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = chipBg(Color.rgb(19, 24, 30), Color.rgb(55, 62, 78), dp)
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
        }
        val topRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(TextView(activity).apply {
            text = "${fmtTime(seg.start)}–${fmtTime(seg.end)}  ·  \"${seg.text}\""
            textSize = 12f
            setTextColor(Color.rgb(244, 241, 233))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (6 * dp).toInt() })
        topRow.addView(studioButton(activity, "▶ Hear", gold = true) {
            safeSeekAndPlay(player, seg.start, seg.end, handler, stopRun)
        })
        card.addView(topRow)
        val spinner = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(choices[i].coerceIn(names.indices))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { choices[i] = pos }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        card.addView(spinner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() })
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * dp).toInt() })
    }

    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Sync visuals to narration")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Apply sync") { _, _ ->
                onApply(sentences.mapIndexed { i, seg -> seg to choices[i] })
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                handler.removeCallbacks(stopRun)
                safePausePlayer(player)
            }
            .show()
    }
}

/**
 * Intelligent Script-to-Visual Matching dialog:
 * Shows explainable suggestions requiring explicit approval before replacing any visual assignment.
 */
fun showScriptMatcherDialog(
    activity: Activity,
    suggestions: List<MatchSuggestion>,
    libraryScenes: List<Scene>,
    onApplyApproved: (List<Pair<MatchSuggestion, Int>>) -> Unit,
) {
    if (!canShowDialog(activity) || suggestions.isEmpty() || libraryScenes.isEmpty()) return
    val dp = activity.resources.displayMetrics.density
    val approved = BooleanArray(suggestions.size) { suggestions[it].approved }
    val sceneIdx = IntArray(suggestions.size) { suggestions[it].suggestedSceneIndex }
    val names = libraryScenes.mapIndexed { i, s -> "${i + 1}. ${s.name}" }.toTypedArray()

    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        setBackgroundColor(Color.rgb(12, 15, 20))
    }
    body.addView(TextView(activity).apply {
        text = "Review suggested visual placements. Uncheck any line you want to keep unchanged."
        textSize = 12f
        setTextColor(Color.rgb(246, 196, 83))
        setPadding(0, 0, 0, (8 * dp).toInt())
    })
    suggestions.forEachIndexed { i, s ->
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = chipBg(Color.rgb(19, 24, 30), Color.rgb(55, 62, 78), dp)
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
        }
        card.addView(CheckBox(activity).apply {
            isChecked = approved[i]
            text = "${fmtTime(s.sentenceStart)}  \"${s.sentenceText.take(64)}\""
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked -> approved[i] = checked }
        })
        val matchReason = if (s.matchedTerms.isNotEmpty()) "Matched: ${s.matchedTerms.joinToString(", ")}" else "Order-based flow suggestion"
        card.addView(TextView(activity).apply {
            text = "${(s.score * 100).toInt()}% match  ·  $matchReason"
            textSize = 11f
            setTextColor(Color.rgb(150, 196, 172))
        })
        val spinner = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(sceneIdx[i].coerceIn(names.indices))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { sceneIdx[i] = pos }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        card.addView(spinner)
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * dp).toInt() })
    }

    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Match visuals to script")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Apply approved") { _, _ ->
                val picked = suggestions.indices.filter { approved[it] }.map { suggestions[it] to sceneIdx[it] }
                if (picked.isNotEmpty()) onApplyApproved(picked)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/** Create or edit a VisualCue attached to a spoken word or exact master timestamp. */
fun showVisualCueEditor(
    activity: Activity,
    master: AudioMasterTimeline,
    playheadSec: Double,
    existing: VisualCue? = null,
    onSave: (VisualCue) -> Unit,
    onDelete: ((VisualCue) -> Unit)? = null,
) {
    if (!canShowDialog(activity)) return
    val dp = activity.resources.displayMetrics.density
    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
    }
    val kinds = CueKind.values()
    val kindSpinner = Spinner(activity).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, kinds.map { it.label })
        setSelection((existing?.kind?.ordinal ?: CueKind.CAMERA_ZOOM.ordinal).coerceIn(kinds.indices))
    }
    val wordLabels = buildList {
        add("(Free timestamp ${fmtTime(existing?.time ?: playheadSec)})")
        master.words.forEachIndexed { i, w -> add("#${i + 1} \"${w.text}\" (${"%.2f".format(w.start)}s)") }
    }
    val nearest = existing?.wordIndex ?: master.nearestWordIndex(playheadSec)
    val wordSpinner = Spinner(activity).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, wordLabels)
        setSelection(if (nearest != null) (nearest + 1).coerceIn(wordLabels.indices) else 0)
    }
    val labelEdit = EditText(activity).apply {
        setText(existing?.label.orEmpty())
        hint = "Callout text (for Text pop) or note"
    }
    val paramEdit = EditText(activity).apply {
        setText(existing?.param.orEmpty())
        hint = "Param: zoom/out, left/right/up/down, flash/slide"
    }
    val durEdit = EditText(activity).apply {
        setText("%.2f".format(existing?.durationSec ?: 0.9))
        hint = "Duration in seconds (e.g. 0.9)"
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
    }

    box.addView(TextView(activity).apply { text = "Visual event type:" })
    box.addView(kindSpinner)
    box.addView(TextView(activity).apply { text = "Anchor to spoken word (follows re-timing):" })
    box.addView(wordSpinner)
    box.addView(TextView(activity).apply { text = "Label / Text Pop copy:" })
    box.addView(labelEdit)
    box.addView(TextView(activity).apply { text = "Effect parameter:" })
    box.addView(paramEdit)
    box.addView(TextView(activity).apply { text = "Duration (seconds):" })
    box.addView(durEdit)

    runCatching {
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) "Add visual cue" else "Edit visual cue")
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("Save cue") { _, _ ->
                val kind = kinds.getOrNull(kindSpinner.selectedItemPosition) ?: CueKind.CAMERA_ZOOM
                val wi = if (wordSpinner.selectedItemPosition > 0) (wordSpinner.selectedItemPosition - 1).takeIf { it in master.words.indices } else null
                val t = wi?.let { master.words.getOrNull(it)?.start } ?: (existing?.time ?: playheadSec)
                onSave(VisualCue(
                    id = existing?.id ?: "cue-${System.nanoTime()}",
                    kind = kind,
                    time = t,
                    durationSec = durEdit.text.toString().toDoubleOrNull()?.coerceIn(0.15, 10.0) ?: 0.9,
                    wordIndex = wi,
                    anchorOffset = existing?.anchorOffset ?: 0.0,
                    sceneIndex = existing?.sceneIndex,
                    label = labelEdit.text.toString().trim(),
                    param = paramEdit.text.toString().trim(),
                ))
            }
            .setNegativeButton("Cancel", null)
        if (existing != null && onDelete != null) {
            builder.setNeutralButton("Delete") { _, _ -> onDelete(existing) }
        }
        builder.show()
    }
}

/** Lists all visual cues on the master timeline with quick jump, edit, and add actions. */
fun showCueListDialog(
    activity: Activity,
    master: AudioMasterTimeline,
    onJump: (Double) -> Unit,
    onAdd: () -> Unit,
    onEdit: (VisualCue) -> Unit,
) {
    if (!canShowDialog(activity)) return
    val dp = activity.resources.displayMetrics.density
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        setBackgroundColor(Color.rgb(12, 15, 20))
    }
    if (master.cues.isEmpty()) {
        body.addView(TextView(activity).apply {
            text = "No visual cues attached yet. Attach camera zoom, pan, transitions, highlights, or text pops to specific words!"
            setTextColor(Color.LTGRAY)
        })
    } else {
        master.cues.forEach { cue ->
            val anchor = cue.wordIndex?.let { master.words.getOrNull(it)?.text }?.let { "on \"$it\"" } ?: "at time"
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = chipBg(Color.rgb(19, 24, 30), cue.kind.colorHex, dp)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            }
            row.addView(TextView(activity).apply {
                text = "${fmtTime(cue.time)}  ${cue.kind.label} $anchor\n${cue.label.ifBlank { cue.param.ifBlank { "${"%.1f".format(cue.durationSec)}s" } }}"
                textSize = 11.5f
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(studioButton(activity, "Go") { onJump(cue.time) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = (4 * dp).toInt() })
            row.addView(studioButton(activity, "Edit") { onEdit(cue) })
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (6 * dp).toInt() })
        }
    }
    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Visual cues (${master.cues.size})")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Close", null)
            .setNeutralButton("+ Add cue") { _, _ -> onAdd() }
            .show()
    }
}

/** Manage timing markers on the master narration timeline. */
fun showMarkersDialog(
    activity: Activity,
    master: AudioMasterTimeline,
    playheadSec: Double,
    onJump: (Double) -> Unit,
    onChanged: () -> Unit,
) {
    if (!canShowDialog(activity)) return
    val dp = activity.resources.displayMetrics.density
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
    }
    val addRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val nameEdit = EditText(activity).apply { hint = "Marker at ${fmtTime(playheadSec)}" }
    addRow.addView(nameEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    addRow.addView(studioButton(activity, "+ Add", gold = true) {
        master.addMarker(playheadSec, nameEdit.text.toString())
        onChanged()
    })
    body.addView(addRow)
    master.markers.forEach { m: TimingMarker ->
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(activity).apply {
            text = "${fmtTime(m.time)}  ·  ${m.label}"
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(studioButton(activity, "Go") { onJump(m.time) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = (4 * dp).toInt() })
        row.addView(studioButton(activity, "Del") { master.removeMarker(m.id); onChanged() })
        body.addView(row)
    }
    runCatching {
        AlertDialog.Builder(activity)
            .setTitle("Timing markers (${master.markers.size})")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Done", null)
            .show()
    }
}
