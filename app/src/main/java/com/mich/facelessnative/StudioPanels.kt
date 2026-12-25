package com.mich.facelessnative

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.mich.facelessnative.engine.Project
import com.mich.facelessnative.engine.ProjectEdit
import com.mich.facelessnative.engine.TemplateRenderer
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lumen Studio native bottom-sheet panels:
 * Tabs: Scenes | Visual | Text | Style | Audio  +  Story & Draw workspaces.
 */
class StudioPanels(private val activity: Activity, private val host: Host) {
    interface Host {
        fun project(): Project?
        var scene: Int
        fun showScene(index: Int)
        fun edit(change: (JSONObject) -> Unit)
        fun chip(label: String, gold: Boolean, action: () -> Unit): Button
        fun customSize()
        fun setAspect(aspect: String)
        fun syncSummary(): String
        fun syncHealthy(): Boolean
        fun syncOffsetMs(): Int
        fun setSyncOffsetMs(ms: Int)
        fun fixSync()
        fun importProject()
        fun importAudio()
        fun importAudioClip()
        fun recordVoiceover()
        fun audioChanged()
        fun currentTime(): Double
        fun openScriptGenerator()
    }

    var layer = 0
    var freehand = false

    private val cardBg = Color.rgb(19, 24, 30)
    private val line = Color.argb(26, 255, 255, 255)
    private val muted = Color.rgb(141, 149, 158)
    private val paper = Color.rgb(244, 241, 233)
    private val gold = Color.rgb(246, 196, 83)
    private val lime = Color.rgb(200, 242, 107)
    private val dp get() = activity.resources.displayMetrics.density
    private fun fmtTime(t: Double): String = "%d:%04.1f".format((t.coerceAtLeast(0.0)/60).toInt(), t.coerceAtLeast(0.0)%60)

    private fun card(strokeColor: Int = line, radiusDp: Float = 12f) = GradientDrawable().apply {
        setColor(cardBg)
        setStroke(dp.toInt().coerceAtLeast(1), strokeColor)
        cornerRadius = radiusDp * dp
    }

    fun show(box: LinearLayout, tab: Int, tools: List<View>) {
        box.removeAllViews()
        tools.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        val p = host.project()
        if (tab == AUDIO) {
            audioPanel(box, p, tools)
            return
        }
        if (p == null || p.scenes.isEmpty()) {
            emptyState(box)
            return
        }
        val index = host.scene.coerceIn(0, p.scenes.lastIndex)
        when (tab) {
            SCENES -> scenes(box, p, index, tools)
            VISUAL -> visualPanel(box, p, index)
            TEXT -> textPanel(box, p, index)
            STYLE -> stylePanel(box, p, index)
            DRAW -> draw(box, p, index)
            STORY -> storyPanel(box, p, index)
        }
    }

    private fun emptyState(box: LinearLayout) {
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = card()
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        }
        wrap.addView(TextView(activity).apply {
            text = "Import visuals or start from a script"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(paper)
        })
        wrap.addView(TextView(activity).apply {
            text = "Load visual-only JSON scenes, add narration audio, then sync visuals to spoken words using the local alignment model."
            textSize = 11f
            setTextColor(muted)
            setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
        })
        row(wrap, listOf(
            chip("Import JSON", true) { host.importProject() },
            chip("Script → Video") { host.openScriptGenerator() },
            chip("Add Audio") { host.importAudio() },
        ))
        box.addView(wrap)
    }

    private fun audioPanel(box: LinearLayout, p: Project?, tools: List<View>) {
        val healthy = host.syncHealthy()
        val healthCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = card(if (healthy) Color.argb(70, 200, 242, 107) else line, 12f)
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
        }
        val topLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topLine.addView(TextView(activity).apply {
            text = host.syncSummary()
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (healthy) lime else paper)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = (6 * dp).toInt()
        })
        topLine.addView(chip("Sync Visuals", true) { host.fixSync() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (30 * dp).toInt()))
        healthCard.addView(topLine)

        val offsetLabel = TextView(activity).apply {
            val ms = host.syncOffsetMs()
            text = "Audio ↔ Visual Offset: ${if (ms >= 0) "+" else ""}${ms}ms"
            textSize = 10f
            setTextColor(muted)
            setPadding(0, (6 * dp).toInt(), 0, (1 * dp).toInt())
        }
        healthCard.addView(offsetLabel)

        val offsetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val offsetSeek = SeekBar(activity).apply {
            max = 1000
            progress = (host.syncOffsetMs() + 500).coerceIn(0, 1000)
            progressTintList = ColorStateList.valueOf(lime)
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(40, 255, 255, 255))
            thumbTintList = ColorStateList.valueOf(paper)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    val ms = value - 500
                    offsetLabel.text = "Audio ↔ Visual Offset: ${if (ms >= 0) "+" else ""}${ms}ms"
                    if (fromUser) host.setSyncOffsetMs(ms)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        offsetRow.addView(chip("−25") {
            val next = (host.syncOffsetMs() - 25).coerceIn(-500, 500)
            offsetSeek.progress = next + 500
            host.setSyncOffsetMs(next)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (26 * dp).toInt()).apply { rightMargin = (3 * dp).toInt() })
        offsetRow.addView(offsetSeek, LinearLayout.LayoutParams(0, (28 * dp).toInt(), 1f))
        offsetRow.addView(chip("+25") {
            val next = (host.syncOffsetMs() + 25).coerceIn(-500, 500)
            offsetSeek.progress = next + 500
            host.setSyncOffsetMs(next)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (26 * dp).toInt()).apply { leftMargin = (3 * dp).toInt() })
        offsetRow.addView(chip("0") {
            offsetSeek.progress = 500
            host.setSyncOffsetMs(0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (26 * dp).toInt()).apply { leftMargin = (3 * dp).toInt() })
        healthCard.addView(offsetRow)

        box.addView(healthCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (6 * dp).toInt()
        })

        // Independent multitrack audio editor. These clips are stored separately from scene JSON.
        label(box, "Independent audio tracks")
        row(box, listOf(
            chip("+ Import clip", true) { host.importAudioClip() },
            chip("● Record voiceover") { host.recordVoiceover() },
        ))
        val audioClips = com.mich.facelessnative.audio.AudioClipStore.all(activity).sortedBy { it.start }
        if (audioClips.isEmpty()) {
            box.addView(TextView(activity).apply {
                text = "No independent clips yet. Import or record audio to create Voice, Music or SFX clips."
                textSize = 10.5f; setTextColor(muted); setPadding(0, (4*dp).toInt(), 0, (6*dp).toInt())
            })
        } else audioClips.forEach { clip ->
            val cardBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; background = card(line, 10f)
                setPadding((9*dp).toInt(), (7*dp).toInt(), (9*dp).toInt(), (7*dp).toInt())
            }
            cardBox.addView(TextView(activity).apply {
                text = "${clip.track.uppercase()}  ·  ${clip.name}"; textSize=11f
                typeface=Typeface.DEFAULT_BOLD; setTextColor(paper)
            })
            cardBox.addView(TextView(activity).apply {
                text = "Start ${fmtTime(clip.start)}  ·  Source ${fmtTime(clip.sourceIn)}  ·  ${"%.2f".format(clip.duration)}s  ·  ${clip.speed}×  ·  Gain ${"%.2f".format(clip.gain)}"
                textSize=9.5f; setTextColor(muted)
            })
            row(cardBox, listOf(
                chip("Split at playhead") {
                    val t = host.currentTime()
                    if (!com.mich.facelessnative.audio.AudioClipStore.split(activity, clip.id, t))
                        android.widget.Toast.makeText(activity, "Move playhead inside this clip before splitting.", android.widget.Toast.LENGTH_SHORT).show()
                    show(box, AUDIO, tools)
                },
                chip("Trim") {
                    val fields = LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; setPadding(12,8,12,4) }
                    val start = EditText(activity).apply { setSingleLine(); hint="Source in (seconds)"; setText(clip.sourceIn.toString()) }
                    val duration = EditText(activity).apply { setSingleLine(); hint="Source duration (seconds)"; setText(clip.duration.toString()) }
                    fields.addView(start); fields.addView(duration)
                    AlertDialog.Builder(activity).setTitle("Trim audio clip").setView(fields)
                        .setPositiveButton("Apply") { _, _ ->
                            val s=start.text.toString().toDoubleOrNull() ?: clip.sourceIn
                            val len=duration.text.toString().toDoubleOrNull() ?: clip.duration
                            com.mich.facelessnative.audio.AudioClipStore.trim(activity,clip.id,s,len); host.audioChanged(); show(box,AUDIO,tools)
                        }.setNegativeButton("Cancel",null).show()
                },
                chip("Gain / Speed / Track") {
                    val fields=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; setPadding(12,8,12,4) }
                    val start=EditText(activity).apply { setSingleLine(); hint="Timeline start (seconds)"; setText(clip.start.toString()) }
                    val gain=EditText(activity).apply { setSingleLine(); hint="Gain (0–2)"; setText(clip.gain.toString()) }
                    val speed=EditText(activity).apply { setSingleLine(); hint="Playback speed (0.25–4)"; setText(clip.speed.toString()) }
                    val track=Spinner(activity).apply {
                        adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,arrayOf("Voice","Music","SFX","Ambient","Original"))
                        setSelection(listOf("Voice","Music","SFX","Ambient","Original").indexOf(clip.track).coerceAtLeast(0))
                    }
                    val fadeIn=EditText(activity).apply { setSingleLine(); hint="Fade in (seconds)"; setText(clip.fadeIn.toString()) }
                    val fadeOut=EditText(activity).apply { setSingleLine(); hint="Fade out (seconds)"; setText(clip.fadeOut.toString()) }
                    val mute=CheckBox(activity).apply { text="Mute clip"; isChecked=clip.muted; setTextColor(paper) }
                    fields.addView(start); fields.addView(gain); fields.addView(speed); fields.addView(fadeIn); fields.addView(fadeOut); fields.addView(track); fields.addView(mute)
                    AlertDialog.Builder(activity).setTitle("Audio clip properties").setView(fields)
                        .setPositiveButton("Apply") { _,_ ->
                            val at=(start.text.toString().toDoubleOrNull() ?: clip.start).coerceAtLeast(0.0)
                            val g=(gain.text.toString().toDoubleOrNull() ?: clip.gain).coerceIn(0.0,2.0)
                            val s=(speed.text.toString().toDoubleOrNull() ?: clip.speed).coerceIn(.25,4.0)
                            val fi=(fadeIn.text.toString().toDoubleOrNull() ?: clip.fadeIn).coerceIn(0.0,clip.duration/s)
                            val fo=(fadeOut.text.toString().toDoubleOrNull() ?: clip.fadeOut).coerceIn(0.0,clip.duration/s)
                            com.mich.facelessnative.audio.AudioClipStore.update(activity,clip.copy(start=at,gain=g,speed=s,track=track.selectedItem.toString(),muted=mute.isChecked,fadeIn=fi,fadeOut=fo))
                            host.audioChanged(); show(box,AUDIO,tools)
                        }.setNegativeButton("Cancel",null).show()
                },
                chip("Effects") {
                    val options=arrayOf("High-pass","Low-pass","Compressor","Echo","Reverb","Noise reduction")
                    val chosen=clip.effects.toMutableList()
                    AlertDialog.Builder(activity).setTitle("Clip effects")
                        .setMultiChoiceItems(options, BooleanArray(options.size){options[it] in chosen}) { _,which,on ->
                            if(on) chosen.add(options[which]) else chosen.remove(options[which])
                        }.setPositiveButton("Save") { _,_ ->
                            com.mich.facelessnative.audio.AudioClipStore.update(activity,clip.copy(effects=chosen)); host.audioChanged(); show(box,AUDIO,tools)
                        }.setNegativeButton("Cancel",null).show()
                },
                chip("Delete") {
                    AlertDialog.Builder(activity).setTitle("Delete ${clip.name}?")
                        .setMessage("Only this audio segment will be removed. Visual scenes remain unchanged.")
                        .setPositiveButton("Delete") { _,_ -> com.mich.facelessnative.audio.AudioClipStore.delete(activity,clip.id); host.audioChanged(); show(box,AUDIO,tools) }
                        .setNegativeButton("Cancel",null).show()
                }
            ))
            box.addView(View(activity).apply {
                // Clip duration strip: a visual timing cue; edits remain independent of scene timing.
                background = GradientDrawable().apply { cornerRadius=5*dp; setColor(if (clip.muted) line else gold) }
                alpha = if (clip.muted) .25f else .75f
            }, LinearLayout.LayoutParams(-1,(3*dp).toInt()).apply { bottomMargin=(5*dp).toInt() })
            box.addView(cardBox, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=(5*dp).toInt() })
        }

        if (audioClips.isNotEmpty()) {
            label(box, "Multitrack timeline · independent audio clips")
            val tracks = listOf("Voice", "Music", "SFX", "Ambient", "Original")
            val pxPerSecond = 42f * dp
            val totalSeconds = maxOf(host.project()?.total ?: 0.0, audioClips.maxOfOrNull { it.end } ?: 0.0, 8.0)
            val contentWidth = (totalSeconds * pxPerSecond).toInt().coerceAtLeast((320*dp).toInt())
            val scroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled=true; setFillViewport(false) }
            val lanes = LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; setPadding(0,(3*dp).toInt(),0,(8*dp).toInt()) }
            tracks.forEach { trackName ->
                val lane = LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
                lane.addView(TextView(activity).apply {
                    text=trackName; textSize=9f; typeface=Typeface.DEFAULT_BOLD; setTextColor(muted)
                    gravity=Gravity.CENTER_VERTICAL; setPadding(0,0,(7*dp).toInt(),0)
                }, LinearLayout.LayoutParams((54*dp).toInt(),(39*dp).toInt()))
                val rail=android.widget.FrameLayout(activity).apply {
                    background=GradientDrawable().apply { setColor(Color.rgb(24,29,35)); cornerRadius=5*dp }
                }
                audioClips.filter { it.track==trackName }.forEach { clip ->
                    val left=(clip.start*pxPerSecond).toInt().coerceAtLeast(0)
                    val width=(clip.duration/clip.speed.coerceAtLeast(.05)*pxPerSecond).toInt().coerceAtLeast((28*dp).toInt())
                    val bar=TextView(activity).apply {
                        text=clip.name.take(15); textSize=8.5f; gravity=Gravity.CENTER_VERTICAL
                        setTextColor(Color.WHITE); setPadding((5*dp).toInt(),0,(4*dp).toInt(),0)
                        background=GradientDrawable().apply {
                            cornerRadius=4*dp
                            setColor(when(trackName) { "Voice" -> Color.rgb(64,126,105); "Music" -> Color.rgb(69,103,153); "SFX" -> Color.rgb(145,103,62); "Ambient" -> Color.rgb(105,91,145); else -> Color.rgb(90,105,112) })
                            setStroke((1*dp).toInt(), if(clip.muted) Color.GRAY else Color.TRANSPARENT)
                        }
                        alpha=if(clip.muted) .35f else 1f
                        setOnClickListener { android.widget.Toast.makeText(activity,"${clip.name} · ${fmtTime(clip.start)}–${fmtTime(clip.end)} · ${clip.speed}×",android.widget.Toast.LENGTH_SHORT).show() }
                    }
                    rail.addView(bar,android.widget.FrameLayout.LayoutParams(width,(31*dp).toInt()).apply {
                        leftMargin=left; topMargin=(4*dp).toInt()
                    })
                }
                lane.addView(rail,LinearLayout.LayoutParams(contentWidth,(39*dp).toInt()))
                lanes.addView(lane)
            }
            scroll.addView(lanes)
            box.addView(scroll,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=(8*dp).toInt() })
        }

        val primary = tools.take(4)
        val advanced = tools.drop(4)
        if (primary.isNotEmpty()) row(box, primary)
        if (advanced.isNotEmpty()) {
            label(box, "Local Model & Word Sync Tools")
            advanced.chunked(4).forEach { row(box, it) }
        }
        if (p == null) {
            row(box, listOf(chip("Import Visuals JSON", false) { host.importProject() }))
        }
    }

    private fun label(box: LinearLayout, value: String) = box.addView(TextView(activity).apply {
        text = value.uppercase()
        textSize = 9.5f
        letterSpacing = 0.08f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(muted)
        setPadding(0, (7 * dp).toInt(), 0, (2 * dp).toInt())
    })

    private fun row(box: LinearLayout, views: List<View>) {
        val line = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        views.forEach { v ->
            (v.parent as? ViewGroup)?.removeView(v)
            line.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * dp).toInt()).apply {
                rightMargin = (5 * dp).toInt()
            })
        }
        box.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            addView(line)
        })
    }

    private fun chip(label: String, on: Boolean = false, action: () -> Unit) = host.chip(label, on, action)

    private fun field(box: LinearLayout, title: String, value: String): EditText {
        label(box, title)
        val input = EditText(activity).apply {
            setText(value)
            textSize = 12.5f
            setTextColor(paper)
            setHintTextColor(muted)
            background = card(line, 8f)
            setPadding((9 * dp).toInt(), (6 * dp).toInt(), (9 * dp).toInt(), (6 * dp).toInt())
        }
        box.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return input
    }

    private fun scenes(box: LinearLayout, p: Project, index: Int, tools: List<View>) {
        fun curProject(): Project? = host.project()?.takeIf { it.scenes.isNotEmpty() }
        fun curIndex(proj: Project): Int = host.scene.coerceIn(0, proj.scenes.lastIndex)

        // Match screenshot 2 primary action row: "+ Add Scene", "Script", "JSON"
        row(box, listOf(
            chip("+ Add Scene", true) {
                val proj = curProject() ?: return@chip
                val idx = curIndex(proj)
                host.scene = idx + 1
                host.edit { ProjectEdit.addAfter(it, idx) }
            },
            chip("Script") { host.openScriptGenerator() },
            chip("JSON") { host.importProject() },
            chip("↑") {
                val proj = curProject() ?: return@chip
                val idx = curIndex(proj)
                if (idx > 0) { host.scene = idx - 1; host.edit { ProjectEdit.move(it, idx, idx - 1) } }
            },
            chip("↓") {
                val proj = curProject() ?: return@chip
                val idx = curIndex(proj)
                if (idx < proj.scenes.lastIndex) { host.scene = idx + 1; host.edit { ProjectEdit.move(it, idx, idx + 1) } }
            },
            chip("Duplicate") {
                val proj = curProject() ?: return@chip
                host.edit { ProjectEdit.duplicate(it, curIndex(proj)) }
            },
            chip("−0.2s") {
                val proj = curProject() ?: return@chip
                host.edit { ProjectEdit.changeLength(it, curIndex(proj), -.2) }
            },
            chip("+0.2s") {
                val proj = curProject() ?: return@chip
                host.edit { ProjectEdit.changeLength(it, curIndex(proj), .2) }
            },
            chip("Speed") {
                val proj = curProject() ?: return@chip
                val idx = curIndex(proj)
                val current = runCatching {
                    JSONObject(proj.source).optJSONArray("scenes")?.optJSONObject(proj.scenes[idx].sourceIndex)
                        ?.optDouble("playbackSpeed", 1.0) ?: 1.0
                }.getOrDefault(1.0)
                val rates = listOf(.5, .75, 1.0, 1.25, 1.5, 2.0, 3.0)
                val labels = rates.map { "${it}×${if (kotlin.math.abs(it-current) < .001) "  · current" else ""}" }.toTypedArray()
                AlertDialog.Builder(activity).setTitle("Scene playback speed")
                    .setSingleChoiceItems(labels, rates.indexOfFirst { kotlin.math.abs(it-current) < .001 }.coerceAtLeast(2)) { dialog, which ->
                        host.edit { ProjectEdit.setSpeed(it, idx, rates[which]) }
                        dialog.dismiss()
                    }.setNegativeButton("Cancel", null).show()
            },
            chip("Time Remap") {
                val proj = curProject() ?: return@chip
                val idx = curIndex(proj)
                val current = proj.scenes[idx].timeRemap
                val curves = listOf(
                    "linear" to "Linear",
                    "easeIn" to "Ease In · gradual start",
                    "easeOut" to "Ease Out · gradual finish",
                    "easeInOut" to "Ease In/Out · smooth",
                    "punchFinish" to "Punch Finish · slow then snap",
                    "slowBuild" to "Slow Build · quick entrance",
                )
                val body = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (8 * dp).toInt())
                }
                fun field(labelText: String, value: String, hintText: String): EditText {
                    body.addView(TextView(activity).apply {
                        text = labelText
                        textSize = 11f
                        setTextColor(paper)
                        setPadding(0, (7 * dp).toInt(), 0, (3 * dp).toInt())
                    })
                    return EditText(activity).apply {
                        setSingleLine()
                        setText(value)
                        hint = hintText
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                        setTextColor(paper)
                        body.addView(this)
                    }
                }
                body.addView(TextView(activity).apply {
                    text = "Retimes the animation inside this scene. Its timeline position, duration and audio stay unchanged."
                    textSize = 11f
                    setTextColor(muted)
                })
                body.addView(TextView(activity).apply {
                    text = "Time-remap curve"
                    textSize = 11f
                    setTextColor(paper)
                    setPadding(0, (8 * dp).toInt(), 0, (3 * dp).toInt())
                })
                val curveSpinner = Spinner(activity).apply {
                    adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, curves.map { it.second })
                    setSelection(curves.indexOfFirst { it.first == (current?.curve ?: "linear") }.coerceAtLeast(0))
                }
                body.addView(curveSpinner)
                val speedEdit = field("Animation speed multiplier (0.25×–4×)", "%.2f".format(current?.speed ?: 1.0), "1.00")
                val holdStartEdit = field("Hold first frame (%) · 0–45", "%.0f".format((current?.holdStart ?: 0.0) * 100.0), "0")
                val holdEndEdit = field("Hold final frame (%) · 0–45", "%.0f".format((current?.holdEnd ?: 0.0) * 100.0), "0")
                val dialog = AlertDialog.Builder(activity)
                    .setTitle("Scene time remapping")
                    .setView(ScrollView(activity).apply { addView(body) })
                    .setPositiveButton("Apply", null)
                    .setNeutralButton("Reset", null)
                    .setNegativeButton("Cancel", null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val speed = speedEdit.text.toString().toDoubleOrNull()
                        val hs = holdStartEdit.text.toString().toDoubleOrNull()
                        val he = holdEndEdit.text.toString().toDoubleOrNull()
                        if (speed == null || hs == null || he == null || !speed.isFinite() || !hs.isFinite() || !he.isFinite()) {
                            speedEdit.error = if (speed == null || !speed.isFinite()) "Enter a valid speed" else null
                            holdStartEdit.error = if (hs == null || !hs.isFinite()) "Enter a valid percentage" else null
                            holdEndEdit.error = if (he == null || !he.isFinite()) "Enter a valid percentage" else null
                            return@setOnClickListener
                        }
                        host.edit { root ->
                            ProjectEdit.setTimeRemap(root, idx, curves[curveSpinner.selectedItemPosition].first,
                                speed, hs / 100.0, he / 100.0)
                        }
                        dialog.dismiss()
                    }
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        host.edit { ProjectEdit.clearTimeRemap(it, idx) }
                        dialog.dismiss()
                    }
                }
                dialog.show()
            },
            chip("Rename") {
                val proj = curProject() ?: return@chip
                rename(proj, curIndex(proj))
            },
            chip("Delete") {
                val proj = curProject() ?: return@chip
                if (proj.scenes.size <= 1) return@chip
                val idx = curIndex(proj)
                AlertDialog.Builder(activity)
                    .setTitle("Delete scene ${idx + 1} (${proj.scenes[idx].name})?")
                    .setPositiveButton("Delete") { _, _ -> host.edit { ProjectEdit.delete(it, idx) } }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
        ))
        if (tools.isNotEmpty()) row(box, tools)

        label(box, "Timeline scenes  ·  ${p.scenes.size} scenes  ·  ${"%.1f".format(p.total)}s")
        p.slices.forEachIndexed { i, slice ->
            val selected = i == index
            val cardRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = card(if (selected) gold else line, 12f)
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener { host.showScene(i) }
            }
            val textCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            textCol.addView(TextView(activity).apply {
                text = "${(i + 1).toString().padStart(2, '0')} · ${slice.scene.name}"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (selected) gold else paper)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val kindTag = if (slice.scene.kind == "draw") "CUSTOM DRAW · ${slice.scene.layers.size} LAYERS" else slice.scene.kind.uppercase()
            textCol.addView(TextView(activity).apply {
                val remap = slice.scene.timeRemap
                val remapTag = remap?.let { " · REMAP ${"%.2f".format(it.speed)}× ${it.curve}" }.orEmpty()
                text = "$kindTag · ${"%.1f".format(slice.duration)}s  (${"%.1f".format(slice.start)}–${"%.1f".format(slice.end)}s)$remapTag"
                textSize = 9.5f
                setTextColor(muted)
                maxLines = 1
            })
            cardRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            cardRow.addView(TextView(activity).apply {
                text = slice.scene.transition.uppercase()
                textSize = 9f
                setTextColor(if (selected) lime else muted)
            })
            box.addView(cardRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (5 * dp).toInt()
            })
        }
    }

    /** Lumen Visual tab: Aspect Ratio, Theme, and 12-kind Metaphor Library. */
    private fun visualPanel(box: LinearLayout, p: Project, index: Int) {
        label(box, "Aspect Ratio")
        row(box, listOf("9:16", "16:9", "1:1", "4:5").map { a -> chip(a, p.aspect == a) { host.setAspect(a) } } +
            chip("Custom") { host.customSize() })

        label(box, "Theme")
        val themes = listOf("obsidian-gold" to "Obsidian Gold", "midnight-ice" to "Midnight Ice", "noir-coral" to "Noir Coral",
            "charcoal-mint" to "Charcoal Mint", "paper-band" to "Paper Band")
        row(box, themes.map { (id, name) -> chip(name, p.themeId == id) { host.edit { it.put("themeId", id) } } })

        val curKind = p.scenes[index].kind
        label(box, "Visual Template · Scene ${index + 1} (Lumen Metaphors)")
        TemplateRenderer.allKinds.chunked(3).forEach { chunk ->
            row(box, chunk.map { (kindId, title) ->
                chip(title, curKind == kindId) {
                    host.edit { root ->
                        ProjectEdit.scenes(root).getOrNull(index)?.put("kind", kindId)
                    }
                }
            })
        }
    }

    /** Lumen Text tab: project name, two-line hook title, footer, caption & keywords. */
    private fun textPanel(box: LinearLayout, p: Project, index: Int) {
        val scene = p.scenes[index]
        val projName = field(box, "Project name", p.name)
        val line1 = field(box, "Hook title line 1", p.title1)
        val line2 = field(box, "Hook title line 2", p.title2)
        val footer = field(box, "Brand footer watermark", p.footerLabel)
        val caption = field(box, "Scene ${index + 1} narration", scene.narration)
        val keywords = field(box, "Highlight keywords (comma-separated)", scene.keywords.joinToString(", "))
        row(box, listOf(chip("Apply Text", true) {
            host.edit { root ->
                root.put("name", projName.text.toString().trim().ifEmpty { p.name })
                    .put("titleLine1", line1.text.toString())
                    .put("titleLine2", line2.text.toString())
                    .put("footerLabel", footer.text.toString())
                ProjectEdit.scenes(root).getOrNull(index)?.let { o ->
                    ProjectEdit.setNarration(o, caption.text.toString().trim())
                    val words = JSONArray()
                    keywords.text.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { words.put(it) }
                    o.put("keywords", words)
                }
            }
        }))
    }

    private fun stylePanel(box: LinearLayout, p: Project, index: Int) {
        label(box, "Transition · Scene ${index + 1}")
        row(box, listOf("cut", "fade", "slide", "zoom", "rise", "push", "spin").map { t ->
            chip(t, p.scenes[index].transition == t) {
                host.edit { ProjectEdit.scenes(it).getOrNull(index)?.put("transition", t) }
            }
        })

        label(box, "Layer Toggles")
        toggleRow(box, listOf(
            Triple("Title", "title", p.style.title),
            Triple("Captions", "captions", p.style.captions),
            Triple("Karaoke", "karaoke", p.style.karaoke),
        ))
        toggleRow(box, listOf(
            Triple("Footer", "footer", p.style.footer),
            Triple("Grid", "grid", p.style.grid),
            Triple("Particles", "particles", p.style.particles),
        ))

        val s = p.style
        slider(box, "Motion energy", "energy", s.energy)
        slider(box, "Glow intensity", "glowIntensity", s.glow)
        slider(box, "Particles", "particleDensity", s.particleDensity)
        slider(box, "Film grain", "grain", s.grain)
        slider(box, "Vignette", "vignette", s.vignette)
        row(box, listOf(chip("Reset Style") { host.edit { it.put("style", JSONObject()) } }))
    }

    /** Lumen Story workspace: edit spoken narration scene by scene. */
    private fun storyPanel(box: LinearLayout, p: Project, index: Int) {
        label(box, "Story Editor · Narration scene by scene")
        p.scenes.forEachIndexed { i, sc ->
            val cardView = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = card(if (i == index) gold else line, 12f)
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            }
            val top = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(activity).apply {
                text = "${(i + 1).toString().padStart(2, '0')} · ${sc.name} (${sc.kind})"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (i == index) gold else paper)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(chip("Preview") { host.showScene(i) }, LinearLayout.LayoutParams(-2, (28 * dp).toInt()))
            cardView.addView(top)

            val edit = EditText(activity).apply {
                setText(sc.narration)
                hint = "Type spoken sentence for this visual…"
                textSize = 12f
                setTextColor(paper)
                setHintTextColor(muted)
                background = card(line, 8f)
                setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            }
            cardView.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (5 * dp).toInt() })
            row(cardView, listOf(chip("Save Line", i == index) {
                host.edit { root ->
                    ProjectEdit.scenes(root).getOrNull(i)?.let { ProjectEdit.setNarration(it, edit.text.toString().trim()) }
                }
            }))
            box.addView(cardView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (7 * dp).toInt() })
        }
    }

    private fun rename(p: Project, index: Int) {
        val safeIdx = index.coerceIn(0, p.scenes.lastIndex)
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
        }
        val name = field(form, "Scene name", p.scenes[safeIdx].name)
        val kicker = field(form, "Kicker", p.scenes[safeIdx].kicker)
        AlertDialog.Builder(activity).setTitle("Scene ${safeIdx + 1}").setView(form)
            .setPositiveButton("Apply") { _, _ ->
                host.edit {
                    ProjectEdit.scenes(it).getOrNull(safeIdx)?.put("name", name.text.toString())?.put("kicker", kicker.text.toString())
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun toggleRow(box: LinearLayout, items: List<Triple<String, String, Boolean>>) {
        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { (title, key, value) ->
            line.addView(CheckBox(activity).apply {
                text = title
                textSize = 11f
                setTextColor(paper)
                buttonTintList = ColorStateList.valueOf(lime)
                isChecked = value
                setOnCheckedChangeListener { _, checked ->
                    host.edit { child(child(it, "style"), "toggles").put(key, checked) }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(line)
    }

    private fun child(parent: JSONObject, name: String) =
        parent.optJSONObject(name) ?: JSONObject().also { parent.put(name, it) }

    private fun slider(box: LinearLayout, title: String, key: String, value: Double) {
        val lbl = TextView(activity).apply {
            text = "$title · ${(value * 100).toInt()}%"
            textSize = 10f
            setTextColor(muted)
            setPadding(0, (5 * dp).toInt(), 0, 0)
        }
        box.addView(lbl)
        box.addView(SeekBar(activity).apply {
            max = 100
            progress = (value * 100).toInt()
            progressTintList = ColorStateList.valueOf(gold)
            thumbTintList = ColorStateList.valueOf(paper)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) {
                    lbl.text = "$title · $v%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    val next = progress / 100.0
                    host.edit { child(it, "style").put(key, next) }
                }
            })
        })
    }

    private fun draw(box: LinearLayout, p: Project, index: Int) {
        val scene = p.scenes[index]
        if (scene.kind != "draw") {
            label(box, "Scene ${index + 1} uses the \"${scene.kind}\" metaphor template.")
            row(box, listOf(chip("Switch to Custom Draw", true) {
                host.edit { ProjectEdit.scenes(it).getOrNull(index)?.put("kind", "draw") }
            }))
            return
        }
        label(box, if (freehand) "Draw with finger on preview" else "Drag preview to move selected layer")
        row(box, listOf("rect", "circle", "line", "polygon", "text").map { type ->
            chip("+ $type") {
                freehand = false
                layer = scene.layers.size
                host.edit { addLayer(it, index, ProjectEdit.newLayer(type)) }
            }
        } + chip("Freehand", freehand) {
            freehand = !freehand
            host.showScene(index)
        })
        if (scene.layers.isEmpty()) return
        layer = layer.coerceIn(0, scene.layers.lastIndex)
        row(box, scene.layers.mapIndexed { i, l ->
            chip("${i + 1} ${l.type}", i == layer) { layer = i; freehand = false; host.showScene(index) }
        })
        val chosen = layer
        fun change(action: (JSONObject) -> Unit) = host.edit {
            ProjectEdit.scenes(it).getOrNull(index)?.let { scObj ->
                ProjectEdit.layers(scObj).getOrNull(chosen)?.let(action)
            }
        }
        row(box, listOf(
            chip("Smaller") { change { ProjectEdit.resizeLayer(it, 1 / 1.15) } },
            chip("Bigger") { change { ProjectEdit.resizeLayer(it, 1.15) } },
            chip("Duplicate") {
                host.edit { root ->
                    val o = ProjectEdit.scenes(root).getOrNull(index) ?: return@edit
                    ProjectEdit.layers(o).getOrNull(chosen)?.let { source ->
                        val copy = JSONObject(source.toString())
                        copy.put("id", null)
                        ProjectEdit.moveLayer(copy, .04, .04)
                        addLayer(root, index, copy)
                    }
                }
            },
            chip("Delete") {
                host.edit { root ->
                    val o = ProjectEdit.scenes(root).getOrNull(index) ?: return@edit
                    val remaining = ProjectEdit.layers(o).filterIndexed { i, _ -> i != chosen }
                    ProjectEdit.setLayers(o, remaining)
                    layer = (chosen - 1).coerceAtLeast(0)
                }
            },
        ))
        if (scene.layers.getOrNull(chosen)?.type == "text") {
            val words = field(box, "Layer text", scene.layers[chosen].text)
            row(box, listOf(chip("Apply text", true) { change { it.put("text", words.text.toString()) } }))
        }
        label(box, "Colour")
        val colours = listOf("Gold" to "#f6c453", "Lime" to "#c8f26b", "Blue" to "#7fb2ff", "Coral" to "#ff6b5e", "White" to "#f7f4ec")
        row(box, colours.map { (name, hex) ->
            chip(name) { change { if (it.optString("type") == "text") it.put("color", hex) else it.put("stroke", hex) } }
        })
        label(box, "Animation")
        row(box, ProjectEdit.presets.map { name -> chip(name) { change { ProjectEdit.animate(it, name) } } })
    }

    fun addLayer(root: JSONObject, index: Int, value: JSONObject) {
        val o = ProjectEdit.scenes(root).getOrNull(index) ?: return
        ProjectEdit.setLayers(o, ProjectEdit.layers(o) + value)
    }

    companion object {
        const val SCENES = 0
        const val VISUAL = 1
        const val TEXT = 2
        const val STYLE = 3
        const val AUDIO = 4
        const val STORY = 5
        const val DRAW = 6
    }
}
