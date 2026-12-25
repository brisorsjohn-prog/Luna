package com.mich.facelessnative

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.MediaMetadataRetriever
import android.content.pm.PackageManager
import android.Manifest
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.mich.facelessnative.audio.AutoSync
import com.mich.facelessnative.audio.ForcedAligner
import com.mich.facelessnative.audio.Narration
import com.mich.facelessnative.audio.NarrationImporter
import com.mich.facelessnative.audio.NarrationStore
import com.mich.facelessnative.audio.Transcriber
import com.mich.facelessnative.engine.AudioMasterTimeline
import com.mich.facelessnative.engine.Fonts
import com.mich.facelessnative.engine.Frame
import com.mich.facelessnative.engine.Project
import com.mich.facelessnative.engine.ProjectEdit
import com.mich.facelessnative.engine.Renderer
import com.mich.facelessnative.engine.ScriptGenerator
import com.mich.facelessnative.engine.ScriptMatcher
import com.mich.facelessnative.engine.SnapMode
import com.mich.facelessnative.engine.SyncMath
import com.mich.facelessnative.engine.VisualCue
import com.mich.facelessnative.export.Mp4Exporter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/** Draws the project on the GPU and uses narration audio as the master playback clock. */
class PreviewView(context: Context, fonts: Fonts) : View(context) {
    private val renderer = Renderer(fonts, fastPreview = true)
    var project: Project? = null
        set(value) {
            val keepTime = value != null && field != null
            field = value
            if (!keepTime) time = 0.0
            else if (value != null) time = time.coerceIn(0.0, value.total)
            invalidate()
        }
    var time = 0.0
    var player: MediaPlayer? = null
    var playing = false
        set(value) {
            field = value
            last = SystemClock.uptimeMillis()
            player?.let { p ->
                runCatching {
                    if (!value) {
                        if (p.isPlaying) p.pause()
                    } else if (time * 1000 < p.duration) {
                        seekAudio()
                        p.start()
                    }
                }
            }
            invalidate()
        }

    fun seekAudio() {
        player?.let { p ->
            runCatching {
                val ms = (time * 1000).toLong().coerceIn(0L, maxOf(0L, p.duration.toLong()))
                p.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
            }
        }
    }

    var onTick: () -> Unit = {}
    private var last = 0L

    /** Set while the Draw tab is open. Receives the finger path as fractions of the visual stage. */
    var onStroke: ((List<Pair<Double, Double>>) -> Unit)? = null
    private val trail = ArrayList<Pair<Float, Float>>()
    private val trailPaint = android.graphics.Paint().apply { color = Color.rgb(200, 242, 107); strokeWidth = 5f }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val handler = onStroke ?: return super.onTouchEvent(event)
        val p = project ?: return false
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                playing = false
                trail.clear()
                trail.add(event.x to event.y)
            }
            android.view.MotionEvent.ACTION_MOVE -> trail.add(event.x to event.y)
            android.view.MotionEvent.ACTION_UP -> {
                trail.add(event.x to event.y)
                val (stageW, stageH) = Frame.size(p.aspect, 720)
                val scale = min(width / stageW.toFloat(), height / stageH.toFloat())
                val left = (width - stageW * scale) / 2
                val top = (height - stageH * scale) / 2
                val st = com.mich.facelessnative.engine.Layout(stageW.toDouble(), stageH.toDouble(), p.aspect, p.designAspect).stage
                val points = trail.map { (x, y) -> ((x - left) / scale - st.x) / st.w to ((y - top) / scale - st.y) / st.h }
                trail.clear()
                handler(points)
            }
            android.view.MotionEvent.ACTION_CANCEL -> trail.clear()
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val p = project ?: run {
            canvas.drawColor(Color.rgb(12, 14, 19))
            return
        }
        if (playing) {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - last).coerceIn(0L, 100L)) / 1000.0
            val audio = player
            time = if (audio != null && runCatching { audio.isPlaying }.getOrDefault(false)) {
                val audioPos = audio.currentPosition / 1000.0
                val predicted = time + dt
                // Smooth small jitter between vsync and MediaPlayer clock; snap on large drift.
                val drift = audioPos - predicted
                min(p.total, if (kotlin.math.abs(drift) > 0.08) audioPos else predicted + drift * 0.25)
            } else {
                min(p.total, time + dt)
            }
            last = now
            if (time >= p.total) playing = false
            onTick()
        }
        val (stageW, stageH) = Frame.size(p.aspect, 720)
        val scale = min(width / stageW.toFloat(), height / stageH.toFloat())
        canvas.save()
        canvas.translate((width - stageW * scale) / 2, (height - stageH * scale) / 2)
        canvas.scale(scale, scale)
        canvas.clipRect(0f, 0f, stageW.toFloat(), stageH.toFloat())
        renderer.render(canvas, stageW, stageH, p, time)
        canvas.restore()
        for (i in 1 until trail.size) {
            canvas.drawLine(trail[i - 1].first, trail[i - 1].second, trail[i].first, trail[i].second, trailPaint)
        }
        if (playing) postInvalidateOnAnimation()
    }
}

class MainActivity : Activity() {
    private lateinit var fonts: Fonts
    private lateinit var preview: PreviewView
    private lateinit var titleLabel: TextView
    private lateinit var status: TextView
    private lateinit var timeLabel: TextView
    private lateinit var playButton: Button
    private lateinit var prevSceneButton: Button
    private lateinit var nextSceneButton: Button
    private lateinit var snapButton: Button
    private lateinit var expandButton: Button
    private lateinit var undoButton: Button
    private lateinit var headerExportButton: Button
    private lateinit var quality: Spinner
    private lateinit var rate: Spinner
    private lateinit var fitBox: CheckBox
    private lateinit var stretchBox: CheckBox
    private lateinit var timelineView: TimelineEditorView
    private lateinit var toolScroll: android.widget.ScrollView
    private lateinit var seekBar: SeekBar
    private lateinit var aspectBadge: TextView
    private lateinit var sheetBody: LinearLayout
    private val tabButtons = ArrayList<Button>()
    private val tabIndicators = ArrayList<View>()
    private var activeTab = StudioPanels.SCENES
    private lateinit var panel: LinearLayout
    private lateinit var panels: StudioPanels
    private var sheetOpen = true
    private var userScrubbing = false
    private var selectedAspect = "9:16"
    private val aspectOptions = arrayOf("9:16", "16:9", "1:1", "4:5")
    private var syncOffsetSec = 0.0
    private var cachedMasterMeta: JSONObject? = null
    private var masterMetaDirty = true

    // Lumen Studio multi-project library & navigation
    private lateinit var projectLibrary: ProjectLibrary
    private lateinit var rootContainer: FrameLayout
    private lateinit var editorRoot: LinearLayout
    private var projectsScreen: ProjectsScreen? = null
    private var projectsView: View? = null
    private var currentProjectId: String? = null
    private var audioMuted = false
    private var activeNavMode = 0 // 0=Motion, 1=Story, 2=Draw
    private val navButtons = ArrayList<Button>()
    private lateinit var muteButton: Button
    private var importVisualsOnly = false

    // Buttons across tabs whose enabled/text states we manage.
    private lateinit var audioButton: Button
    private lateinit var saveButton: Button
    private lateinit var textButton: Button
    private lateinit var alignButton: Button
    private lateinit var transcriptButton: Button
    private lateinit var autoSyncButton: Button
    private lateinit var assistedSyncButton: Button
    private lateinit var matchButton: Button
    private lateinit var tapButton: Button
    private lateinit var tuneButton: Button
    private lateinit var removeSyncButton: Button
    private lateinit var splitButton: Button
    private lateinit var addCueButton: Button
    private lateinit var manageCuesButton: Button
    private lateinit var markersButton: Button

    // Core Audio-First state.
    private var imported: Project? = null
    private var narration: Narration? = null
    @Volatile private var cachedFingerprint: Pair<Narration, String>? = null
    private var silences: Pair<Narration, List<Pair<Double, Double>>>? = null
    private var aligned: Pair<Narration, List<DoubleArray>>? = null
    private var marks: Marks? = null
    private var syncedProject: Project? = null
    private var editedProject: Project? = null
    private var master: AudioMasterTimeline? = null
    private var transcriptText: String? = null
    private var selectedScene = 0
    private var voiceRecorder: MediaRecorder? = null
    private var voiceRecordingFile: File? = null
    private var previewMixTemps: List<File> = emptyList()
    @Volatile private var previewMixGeneration = 0

    private val undoStack = ArrayDeque<Project>()

    // Single background I/O thread so hashing & JSON persistence never block the UI thread (prevents ANRs).
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var tapScreen: TapSyncScreen? = null
    private var pendingJson: String? = null
    private var busy = false
    private var exporting = false
    private var transcribing = false
    private val cancel = AtomicBoolean(false)
    private val stopText = AtomicBoolean(false)
    private var lastClockText = ""
    private var lastPlayingState = false

    private class Marks(val byLine: Boolean, val times: List<Double>)

    private var dp = 1f

    // Lumen Studio design tokens (copied from lumen-full-project-v10).
    private val ink950 = Color.rgb(7, 9, 10)       // #07090a
    private val ink900 = Color.rgb(11, 14, 17)     // #0b0e11
    private val headerBg = Color.rgb(11, 14, 18)   // #0b0e12
    private val sheetBg = Color.rgb(12, 15, 18)    // #0c0f12
    private val ink700 = Color.rgb(23, 28, 33)     // #171c21
    private val paper = Color.rgb(244, 241, 233)   // #f4f1e9
    private val muted = Color.rgb(141, 149, 158)   // #8d959e
    private val lime = Color.rgb(200, 242, 107)    // #c8f26b
    private val gold = Color.rgb(246, 196, 83)     // #f6c453
    private val goldBright = Color.rgb(255, 212, 113) // #ffd471
    private val coral = Color.rgb(255, 107, 94)    // #ff6b5e
    private val line = Color.argb(23, 255, 255, 255)
    private val lineSoft = Color.argb(15, 255, 255, 255)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        fonts = Fonts(
            Typeface.SANS_SERIF, Typeface.SERIF,
            Typeface.createFromAsset(assets, "JetBrainsMono-Regular.ttf"),
            Typeface.createFromAsset(assets, "JetBrainsMono-Bold.ttf"),
            Typeface.createFromAsset(assets, "Poppins-Bold.ttf"),
            Typeface.createFromAsset(assets, "Poppins-Medium.ttf"),
        )

        val hPad = (10 * dp).toInt()
        projectLibrary = ProjectLibrary(applicationContext)
        projectLibrary.ensureStarterIfEmpty()
        rootContainer = FrameLayout(this).apply { setBackgroundColor(ink950) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ink950)
        }
        editorRoot = root

        // 1. Lumen Studio Header (Folder → Projects + Name ▾ + Aspect + Options ... + Export).
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(headerBg)
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }
        header.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_folder)
            contentDescription = "Projects library"
            setPadding((5 * dp).toInt(), (5 * dp).toInt(), (5 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener { showProjectsScreen(allowClose = imported != null) }
        }, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()))

        val titleWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
            setOnClickListener { showProjectsScreen(allowClose = imported != null) }
        }
        titleLabel = TextView(this).apply {
            text = "Lumen Studio"
            textSize = 13.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(paper)
            typeface = fonts.get("poppins", 500)
        }
        titleWrap.addView(titleLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleWrap.addView(TextView(this).apply {
            text = " ▾"
            textSize = 10f
            setTextColor(muted)
        })
        header.addView(titleWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = (4 * dp).toInt()
        })

        aspectBadge = TextView(this).apply {
            text = selectedAspect
            textSize = 10f
            typeface = fonts.monoBold
            setTextColor(lime)
            background = pillBg(ink700, Color.argb(90, 200, 242, 107), radiusDp = 8f)
            setPadding((7 * dp).toInt(), (4 * dp).toInt(), (7 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener { cycleAspectRatio() }
            setOnLongClickListener { askCustomSize(); true }
        }
        header.addView(aspectBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (4 * dp).toInt()
        })

        undoButton = compactBtn("↶") { undoEdit() }
        header.addView(undoButton, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (4 * dp).toInt()
        })
        val optionsBtn = compactBtn("⋯") { showStudioOptionsMenu() }
        header.addView(optionsBtn, LinearLayout.LayoutParams((30 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (4 * dp).toInt()
        })
        headerExportButton = compactBtn("↓", gold = true) {
            if (exporting) cancel.set(true) else openExportDialog()
        }.apply {
            background = pillBg(gold, goldBright, radiusDp = 99f)
            setTextColor(ink950)
            textSize = 13.5f
        }
        header.addView(headerExportButton, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()))
        root.addView(header)
        root.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, 1))

        // 2. Clean Adaptive Preview Stage (no overlapping corner badges).
        val stageContainer = FrameLayout(this).apply {
            background = atmosphereBg()
            setPadding(hPad, (5 * dp).toInt(), hPad, (5 * dp).toInt())
        }
        preview = PreviewView(this, fonts).apply {
            background = pillBg(Color.rgb(0, 0, 0), line, radiusDp = 12f)
            clipToOutline = true
        }
        stageContainer.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(stageContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 3. Compact Transport Control Bar.
        val transportCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(ink900, line, radiusDp = 12f)
            setPadding((6 * dp).toInt(), (3 * dp).toInt(), (6 * dp).toInt(), (3 * dp).toInt())
        }
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        prevSceneButton = compactBtn("|◀") { jumpScene(-1) }
        transport.addView(prevSceneButton, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (3 * dp).toInt()
        })
        playButton = compactBtn("▶", gold = true) { togglePlay() }.apply {
            background = pillBg(gold, goldBright, radiusDp = 9f)
            setTextColor(ink950)
        }
        transport.addView(playButton, LinearLayout.LayoutParams((36 * dp).toInt(), (30 * dp).toInt()).apply {
            rightMargin = (3 * dp).toInt()
        })
        nextSceneButton = compactBtn("▶|") { jumpScene(1) }
        transport.addView(nextSceneButton, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (4 * dp).toInt()
        })
        seekBar = SeekBar(this).apply {
            max = 1000
            progress = 0
            progressTintList = ColorStateList.valueOf(lime)
            progressBackgroundTintList = ColorStateList.valueOf(Color.argb(38, 255, 255, 255))
            thumbTintList = ColorStateList.valueOf(paper)
            setPadding((6 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    userScrubbing = true
                    if (preview.playing) preview.playing = false
                }
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val p = preview.project ?: return
                    val total = maxOf(p.total, narration?.duration ?: 0.0)
                    if (total > 0.0) seekTo(total * (progress / 1000.0), fromTimeline = false, scrubbing = true)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userScrubbing = false
                    if (activeTab == StudioPanels.SCENES) renderPanel()
                }
            })
        }
        transport.addView(seekBar, LinearLayout.LayoutParams(0, (28 * dp).toInt(), 1f))
        muteButton = compactBtn("🔊") { toggleMute() }
        transport.addView(muteButton, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (2 * dp).toInt()
        })
        transport.addView(compactBtn("+") {
            val cur = activeProject() ?: return@compactBtn
            panelHost.edit { ProjectEdit.addAfter(it, selectedScene.coerceIn(0, cur.scenes.lastIndex)) }
        }, LinearLayout.LayoutParams((26 * dp).toInt(), (28 * dp).toInt()).apply {
            rightMargin = (4 * dp).toInt()
        })
        timeLabel = TextView(this).apply {
            text = "0:00.0 / 0:00.0"
            textSize = 9.5f
            maxLines = 1
            typeface = fonts.mono
            setTextColor(muted)
        }
        transport.addView(timeLabel)
        transportCard.addView(transport)
        root.addView(transportCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = hPad
            rightMargin = hPad
            bottomMargin = (4 * dp).toInt()
        })

        // 4. Retained Editable Multitrack Timeline (UNTOUCHED internals — compact mobile slot).
        timelineView = TimelineEditorView(this).apply {
            background = pillBg(ink900, line, radiusDp = 10f)
            onSeek = { seekTo(it, fromTimeline = true, scrubbing = true) }
            onSelectScene = { idx ->
                selectedScene = idx
                updateStatusHint()
                if (activeTab == StudioPanels.SCENES) renderPanel()
                enable()
            }
            onSceneBoundsChanged = { idx, s, e -> applySceneDragTrim(idx, s, e) }
            onCueTapped = { cue -> editCue(cue) }
            onWordTapped = { wi ->
                val w = master?.words?.getOrNull(wi)
                if (w != null) setStatus("Word #${wi + 1}: \"${w.text}\" [${w.source.tag}] ${"%.2f".format(w.start)}–${"%.2f".format(w.end)}s")
            }
        }
        root.addView(timelineView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = hPad
            rightMargin = hPad
            bottomMargin = (4 * dp).toInt()
        })

        // Instantiate all tool controls once and swap cleanly into the focused tabs.
        audioButton = toolChip("Add Audio", gold = true) { pickNarration() }
        saveButton = toolChip("Save JSON", gold = true) { saveJson() }
        fitBox = CheckBox(this).apply {
            text = "Fit audio"
            textSize = 11f
            setTextColor(paper)
            buttonTintList = ColorStateList.valueOf(lime)
            isChecked = true
            setPadding((2 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            setOnCheckedChangeListener { _, _ -> applyTimeline() }
        }
        stretchBox = CheckBox(this).apply {
            text = "Stretch"
            textSize = 11f
            setTextColor(paper)
            buttonTintList = ColorStateList.valueOf(lime)
            setPadding((2 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            setOnCheckedChangeListener { _, _ -> rebuildFromMarks() }
        }

        textButton = toolChip("Transcribe") { if (transcribing) stopText.set(true) else askTranscribe() }
        alignButton = toolChip("Align Words (Local)", gold = true) { alignWords() }
        transcriptButton = toolChip("Word Editor") { openWordTranscript() }

        autoSyncButton = toolChip("Auto Sync") { autoSync() }
        assistedSyncButton = toolChip("Sync Visuals", gold = true) { openAssistedSync() }
        matchButton = toolChip("Match Visuals", gold = true) { openScriptMatcher() }
        tapButton = toolChip("Tap to Sync") { chooseTapMode() }
        tuneButton = toolChip("Fine-Tune") { fineTune() }
        removeSyncButton = toolChip("Reset Sync") { removeSync() }

        splitButton = toolChip("Split Scene", gold = true) { splitAtPlayhead() }
        addCueButton = toolChip("+ Cue") { addCueAtPlayhead() }
        manageCuesButton = toolChip("Cues") { openCueList() }
        markersButton = toolChip("Markers") { openMarkers() }
        snapButton = toolChip("Snap: Word") { cycleSnap() }
        expandButton = toolChip("Full Timeline") { openExpandedTimeline() }

        quality = Spinner(this).apply {
            adapter = darkSpinnerAdapter(arrayOf("720p", "1080p", "540p"))
            background = pillBg(ink700, line, radiusDp = 8f)
        }
        rate = Spinner(this).apply {
            adapter = darkSpinnerAdapter(arrayOf("30 fps", "24 fps", "60 fps"))
            background = pillBg(ink700, line, radiusDp = 8f)
        }

        // 5. Compact Bottom Sheet (clean handle, 4 focused tabs, scrollable panel, 1-line status bar).
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRoundedBg(sheetBg, line, radiusDp = 16f)
            setPadding(0, (4 * dp).toInt(), 0, (2 * dp).toInt())
        }

        val handlePill = View(this).apply {
            background = pillBg(Color.argb(60, 255, 255, 255), Color.TRANSPARENT, radiusDp = 99f)
        }
        val handleWrap = FrameLayout(this).apply {
            addView(handlePill, FrameLayout.LayoutParams((32 * dp).toInt(), (3 * dp).toInt(), Gravity.CENTER))
            setOnClickListener { toggleSheet() }
        }
        sheet.addView(handleWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (10 * dp).toInt()))

        // 5 Lumen Tabs: Scenes | Visual | Text | Style | Audio
        val tabNames = arrayOf("Scenes", "Visual", "Text", "Style", "Audio")
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
        }
        tabNames.forEachIndexed { idx, name ->
            val tabCell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener {
                    if (!sheetOpen) toggleSheet()
                    switchTab(idx)
                }
            }
            val b = Button(this).apply {
                text = name
                isAllCaps = false
                textSize = 11f
                typeface = fonts.get("poppins", 500)
                background = null
                stateListAnimator = null
                minHeight = (30 * dp).toInt()
                minimumHeight = (30 * dp).toInt()
                minWidth = 0
                minimumWidth = 0
                setPadding((3 * dp).toInt(), (1 * dp).toInt(), (3 * dp).toInt(), (1 * dp).toInt())
                setOnClickListener {
                    if (!sheetOpen) toggleSheet()
                    switchTab(idx)
                }
            }
            val indicator = View(this).apply {
                background = pillBg(gold, Color.TRANSPARENT, radiusDp = 99f)
            }
            tabButtons.add(b)
            tabIndicators.add(indicator)
            tabCell.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (30 * dp).toInt()))
            tabCell.addView(indicator, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (2.2f * dp).toInt()))
            tabBar.addView(tabCell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        sheet.addView(tabBar)
        sheet.addView(View(this).apply { setBackgroundColor(lineSoft) }, LinearLayout.LayoutParams(-1, 1))

        sheetBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        panels = StudioPanels(this, panelHost)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
        }
        toolScroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(sheetBg)
            addView(panel)
        }
        sheetBody.addView(toolScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (150 * dp).toInt()))
        sheet.addView(sheetBody)

        // Single-line status bar.
        status = TextView(this).apply {
            textSize = 9.5f
            typeface = fonts.mono
            setTextColor(muted)
            text = "Import Visuals JSON + Audio · Swipe compact timeline to scrub · Pinch to zoom."
            setBackgroundColor(ink900)
            setPadding((10 * dp).toInt(), (3 * dp).toInt(), (10 * dp).toInt(), (3 * dp).toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sheet.addView(status)

        // Bottom Navigation Switcher (matching Screenshot 2): Motion | Story | Draw
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(headerBg)
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
        }
        val navItems = listOf("✦ Motion", "📖 Story", "✎ Draw")
        navItems.forEachIndexed { navIdx, label ->
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                typeface = fonts.get("poppins", 500)
                stateListAnimator = null
                minHeight = (34 * dp).toInt()
                minimumHeight = (34 * dp).toInt()
                setOnClickListener { switchNavMode(navIdx) }
            }
            navButtons.add(btn)
            navBar.addView(btn, LinearLayout.LayoutParams(0, (34 * dp).toInt(), 1f).apply {
                if (navIdx > 0) leftMargin = (6 * dp).toInt()
            })
        }
        sheet.addView(View(this).apply { setBackgroundColor(lineSoft) }, LinearLayout.LayoutParams(-1, 1))
        sheet.addView(navBar)
        root.addView(sheet)

        preview.onTick = { refreshClock() }
        rootContainer.addView(editorRoot, FrameLayout.LayoutParams(-1, -1))
        setContentView(rootContainer)
        switchNavMode(0)
        switchTab(StudioPanels.SCENES)

        // Restore audio silently in background, and launch on Projects Home Screen (Screenshot 1)!
        restoreNarrationOnlyAsync()
        showProjectsScreen(allowClose = false)
    }

    private fun toggleMute() {
        audioMuted = !audioMuted
        muteButton.text = if (audioMuted) "🔇" else "🔊"
        preview.player?.let { p ->
            runCatching {
                val vol = if (audioMuted) 0f else 1f
                p.setVolume(vol, vol)
            }
        }
        setStatus(if (audioMuted) "Preview audio muted." else "Preview audio unmuted.")
    }

    private fun switchNavMode(mode: Int) {
        activeNavMode = mode
        navButtons.forEachIndexed { i, b ->
            val active = i == mode
            b.setTextColor(if (active) gold else muted)
            b.background = if (active) pillBg(Color.rgb(34, 29, 20), Color.argb(110, 246, 196, 83), 10f) else null
        }
        when (mode) {
            0 -> {
                if (!sheetOpen) toggleSheet()
                switchTab(if (activeTab in 0..4) activeTab else StudioPanels.SCENES)
            }
            1 -> {
                if (!sheetOpen) toggleSheet()
                switchTab(StudioPanels.STORY)
            }
            2 -> {
                if (!sheetOpen) toggleSheet()
                switchTab(StudioPanels.DRAW)
            }
        }
    }

    private fun showProjectsScreen(allowClose: Boolean) {
        preview.playing = false
        projectsView?.let { rootContainer.removeView(it) }
        val screen = ProjectsScreen(
            activity = this,
            library = projectLibrary,
            fonts = fonts,
            onOpenProject = { entry -> openSavedProject(entry) },
            onCreateNew = { openNewProjectWizard() },
            onImportJson = { promptImportJsonMode() },
            onCloseToEditor = if (allowClose) { { hideProjectsScreen() } } else null,
        )
        projectsScreen = screen
        projectsView = screen.buildView()
        rootContainer.addView(projectsView, FrameLayout.LayoutParams(-1, -1))
    }

    private fun hideProjectsScreen() {
        projectsView?.let { rootContainer.removeView(it) }
        projectsView = null
        projectsScreen = null
    }

    private fun openSavedProject(entry: SavedProjectEntry) {
        runCatching {
            val proj = Project.fromJson(entry.rawJson)
            currentProjectId = entry.id
            imported = proj
            syncOffsetSec = proj.syncOffsetSec
            if (Frame.parse(proj.aspect) != null) applyAspectRatio(proj.aspect, notify = false)
            syncedProject = null
            editedProject = null
            marks = null
            master = null
            masterMetaDirty = true
            undoStack.clear()
            selectedScene = 0
            hideProjectsScreen()
            applyTimeline()
            setStatus("Opened \"${proj.name}\" · ${proj.scenes.size} scenes")
        }.onFailure {
            setStatus("Could not open project: ${it.message}", isError = true)
        }
    }

    private fun openNewProjectWizard() {
        val options = arrayOf(
            "Blank Custom Draw Project",
            "Create from Script (Auto-Metaphors)",
            "Import Visuals JSON (Sync to Audio)",
            "Start with Example Project (Signal Over Noise)",
        )
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("Start New Animation")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            val nameInput = EditText(this).apply { hint = "Animation title"; setText("New Animation") }
                            AlertDialog.Builder(this)
                                .setTitle("New Blank Project")
                                .setView(nameInput)
                                .setPositiveButton("Create") { _, _ ->
                                    val json = ScriptGenerator.newBlankProject(nameInput.text.toString()).toString(2)
                                    val saved = projectLibrary.saveNew(json)
                                    openSavedProject(saved)
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                        1 -> openScriptGeneratorDialog()
                        2 -> {
                            importVisualsOnly = true
                            openProject()
                        }
                        3 -> {
                            val saved = projectLibrary.saveNew(ScriptGenerator.exampleMetaphorProject().toString(2))
                            openSavedProject(saved)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun openScriptGeneratorDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (6 * dp).toInt())
        }
        val titleEdit = EditText(this).apply { hint = "Project title"; setText("My Explainer") }
        val scriptEdit = EditText(this).apply {
            hint = "Paste your spoken script. Each sentence becomes a glowing-dot metaphor scene."
            minLines = 5
            maxLines = 10
        }
        val visualsOnlyCheck = CheckBox(this).apply {
            text = "Visuals only (ignore auto timers — sync manually to audio)"
            isChecked = true
        }
        box.addView(titleEdit)
        box.addView(scriptEdit)
        box.addView(visualsOnlyCheck)
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("Script → Visuals")
                .setView(android.widget.ScrollView(this).apply { addView(box) })
                .setPositiveButton("Generate") { _, _ ->
                    val rawScript = scriptEdit.text.toString().trim()
                    if (rawScript.isEmpty()) return@setPositiveButton
                    val json = ScriptGenerator.buildProjectFromScript(
                        title = titleEdit.text.toString(),
                        script = rawScript,
                        aspectRatio = selectedAspect,
                        visualsOnly = visualsOnlyCheck.isChecked,
                    ).toString(2)
                    val saved = projectLibrary.saveNew(json)
                    openSavedProject(saved)
                    if (visualsOnlyCheck.isChecked) {
                        setStatus("Generated visuals only. Load narration audio in Audio tab to sync.")
                    }
                }
                .setNeutralButton("Copy AI Prompt") { _, _ -> copyAiPrompt() }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun copyAiPrompt() {
        runCatching {
            val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cb.setPrimaryClip(android.content.ClipData.newPlainText("Lumen AI Prompt", ScriptGenerator.aiSchemaPrompt()))
            setStatus("Copied Lumen AI visual schema prompt to clipboard.")
        }
    }

    private fun promptImportJsonMode() {
        val options = arrayOf(
            "Visuals Only (recommended — sync to narration audio)",
            "Full Project (keep preset timers)",
        )
        runCatching {
            AlertDialog.Builder(this)
                .setTitle("Import JSON")
                .setItems(options) { _, which ->
                    importVisualsOnly = (which == 0)
                    openProject()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun showStudioOptionsMenu() {
        runCatching {
            val items = arrayOf(
                "Projects Library",
                "Import Visuals Only (JSON)",
                "Import Full Project (JSON)",
                "Script → Visuals",
                "Copy AI Schema Prompt",
                "Save Synced JSON",
                "Export MP4",
                "Word Editor",
                "Sync Visuals to Narration",
            )
            AlertDialog.Builder(this)
                .setTitle("Options")
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> showProjectsScreen(allowClose = imported != null)
                        1 -> { importVisualsOnly = true; openProject() }
                        2 -> { importVisualsOnly = false; openProject() }
                        3 -> openScriptGeneratorDialog()
                        4 -> copyAiPrompt()
                        5 -> saveJson()
                        6 -> openExportDialog()
                        7 -> openWordTranscript()
                        8 -> openAssistedSync()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }.onFailure {
            setStatus("Options error: ${it.message}", isError = true)
        }
    }

    private fun toggleSheet() {
        sheetOpen = !sheetOpen
        sheetBody.visibility = if (sheetOpen) View.VISIBLE else View.GONE
    }

    private fun setStatus(msg: String, isError: Boolean = false) {
        status.setTextColor(if (isError) coral else muted)
        status.text = msg
    }

    private fun switchTab(idx: Int) {
        activeTab = idx
        tabButtons.forEachIndexed { i, b ->
            val sel = i == idx
            b.setTextColor(if (sel) gold else muted)
            tabIndicators.getOrNull(i)?.visibility = if (sel) View.VISIBLE else View.INVISIBLE
        }
        // Keep the compact editable timeline visible on Scenes & Audio tabs!
        val showTimeline = idx == StudioPanels.SCENES || idx == StudioPanels.AUDIO
        timelineView.visibility = if (showTimeline) View.VISIBLE else View.GONE
        val share = if (showTimeline) .19f else .30f
        toolScroll.layoutParams = toolScroll.layoutParams.apply {
            height = (resources.displayMetrics.heightPixels * share).toInt()
        }
        preview.onStroke = if (idx == StudioPanels.DRAW) ::onStroke else null
        toolScroll.scrollTo(0, 0)
        renderPanel()
        enable()
    }

    private fun renderPanel() {
        val tools: List<View> = when (activeTab) {
            StudioPanels.AUDIO -> listOf(audioButton, fitBox, stretchBox, saveButton,
                alignButton, textButton, transcriptButton, assistedSyncButton,
                matchButton, autoSyncButton, tapButton, tuneButton, removeSyncButton)
            StudioPanels.SCENES -> listOf(splitButton, addCueButton, manageCuesButton, markersButton, snapButton, expandButton, saveButton)
            else -> emptyList()
        }
        panels.show(panel, activeTab, tools)
    }

    private val panelHost = object : StudioPanels.Host {
        override fun project() = activeProject()
        override var scene: Int
            get() = selectedScene
            set(value) { selectedScene = value }

        override fun showScene(index: Int) {
            val p = activeProject() ?: return
            val slice = p.slices.getOrNull(index) ?: return
            selectedScene = index
            seekTo(slice.start + slice.duration * .7)
            applyTimeline()
        }

        override fun edit(change: (JSONObject) -> Unit) {
            val cur = activeProject() ?: return
            if (busy || exporting) return setStatus("Wait for the current task to finish.")
            val result = runCatching {
                val root = ProjectEdit.canonical(cur)
                change(root)
                adopt(root.toString(2))
            }.getOrElse {
                setStatus("Edit could not be applied: ${it.message ?: it.javaClass.simpleName}", isError = true)
                false
            }
            if (result) {
                if (undoStack.size >= 25) undoStack.removeFirst()
                undoStack.addLast(cur)
                enable()
            }
        }

        override fun chip(label: String, gold: Boolean, action: () -> Unit) = toolChip(label, gold, action)
        override fun customSize() = askCustomSize { renderPanel() }
        override fun setAspect(aspect: String) {
            applyAspectRatio(aspect)
            renderPanel()
        }
        override fun syncSummary(): String {
            val p = activeProject() ?: return "No project JSON loaded"
            val audio = narration ?: return "${p.scenes.size} scenes · ${clock(p.total)} · Add audio to sync"
            val quiet = silences?.takeIf { it.first === audio }?.second.orEmpty()
            val pauses = quiet.filter { it.first > 0 }.map { (it.first + it.second) / 2 }
            return AutoSync.diagnose(p.slices.map { it.end }, audio.duration, pauses).summary
        }
        override fun syncHealthy(): Boolean {
            val p = activeProject() ?: return false
            val audio = narration ?: return false
            val quiet = silences?.takeIf { it.first === audio }?.second.orEmpty()
            val pauses = quiet.filter { it.first > 0 }.map { (it.first + it.second) / 2 }
            return AutoSync.diagnose(p.slices.map { it.end }, audio.duration, pauses).isHealthy
        }
        override fun syncOffsetMs(): Int = (syncOffsetSec * 1000.0).toInt()
        override fun setSyncOffsetMs(ms: Int) {
            syncOffsetSec = (ms.coerceIn(-500, 500)) / 1000.0
            val p = activeProject()
            if (p != null) preview.project = p
            setStatus("Audio ↔ Visual offset: ${if (ms >= 0) "+" else ""}${ms}ms")
        }
        override fun fixSync() = openAssistedSync()
        override fun importProject() = promptImportJsonMode()
        override fun importAudio() = pickNarration()
        override fun importAudioClip() = pick("audio/*", 4)
        override fun recordVoiceover() = showVoiceoverRecorder()
        override fun audioChanged() = refreshMultitrackPreview()
        override fun currentTime() = preview.time
        override fun openScriptGenerator() = openScriptGeneratorDialog()
    }

    /** One-tap sync repair: detects natural pauses, aligns scene cuts to speech pauses, and fits to narration audio. */
    private fun runFixSync() {
        val base = imported ?: run {
            setStatus("Import a project JSON first.", isError = true)
            return
        }
        val audio = narration ?: run {
            setStatus("Add narration audio first.", isError = true)
            return
        }
        withSilences(audio, "Fixing audio ↔ visual sync…") { quiet ->
            val pauses = quiet.filter { it.first > 0 }.map { (it.first + it.second) / 2 }
            val weights = base.scenes.map { s -> SyncMath.tokens(s.narration).size.coerceAtLeast(1) }
            val cuts = AutoSync.cuts(weights, audio.duration, pauses)
            val snapped = cuts.drop(1).dropLast(1).count { it in pauses }
            pushUndo()
            editedProject = null
            fitBox.isChecked = true
            useMarks(Marks(false, cuts.dropLast(1)))
            setStatus("Sync fixed · $snapped/${maxOf(0, cuts.size - 2)} cuts snapped to pauses · ${clock(audio.duration)}")
        }
    }

    /** Makes edited JSON the current project, keeping cues and markers, and saves it. */
    private fun adopt(json: String): Boolean {
        val p = runCatching { Project.fromJson(json) }.getOrElse {
            setStatus("Edit failed: ${it.message}", isError = true)
            return false
        }
        val old = master
        imported = p
        editedProject = p
        syncedProject = null
        marks = null
        master = null
        masterMetaDirty = true
        selectedScene = selectedScene.coerceIn(0, maxOf(0, p.scenes.lastIndex))
        val audio = narration
        val length = audio?.duration ?: maxOf(1.0, p.total)
        val quiet = audio?.let { silences?.takeIf { s -> s.first === it }?.second }.orEmpty()
        val sound = audio?.let(::fingerprintCached) ?: sha(p.source.toByteArray())
        master = AudioMasterTimeline.fromProject(p, sound, length, quiet, null, null, existing = old).also { m ->
            if (old == null) p.visualCues.forEach { m.addOrUpdateCue(it) }
        }
        masterMetaDirty = true
        val at = preview.time
        ioExecutor.execute {
            persistProjectRaw(json)
            currentProjectId?.let { id -> runCatching { projectLibrary.update(id, json) } }
        }
        persistMaster()
        applyTimeline()
        seekTo(minOf(at, p.total))
        setStatus("Saved.")
        return true
    }

    /** A finger path on the preview while the Draw tab is open. */
    private fun onStroke(points: List<Pair<Double, Double>>) {
        val scene = activeProject()?.scenes?.getOrNull(selectedScene) ?: return
        if (scene.kind != "draw" || points.size < 2) return
        if (panels.freehand) {
            panels.layer = scene.layers.size
            val step = maxOf(1, points.size / 60)
            val path = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
            panelHost.edit { panels.addLayer(it, selectedScene, ProjectEdit.freehand(path)) }
        } else {
            val dx = points.last().first - points.first().first
            val dy = points.last().second - points.first().second
            if (kotlin.math.abs(dx) + kotlin.math.abs(dy) < .01) return
            panelHost.edit { root ->
                ProjectEdit.layers(ProjectEdit.scenes(root)[selectedScene]).getOrNull(panels.layer)
                    ?.let { ProjectEdit.moveLayer(it, dx, dy) }
            }
        }
    }

    private fun darkSpinnerAdapter(items: Array<String>) = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent) as TextView
            v.setTextColor(paper)
            v.textSize = 11f
            v.typeface = fonts.mono
            v.setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            return v
        }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getDropDownView(position, convertView, parent) as TextView
            v.setTextColor(paper)
            v.setBackgroundColor(Color.rgb(14, 17, 20))
            v.textSize = 12f
            v.setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            return v
        }
    }

    private fun atmosphereBg(): LayerDrawable {
        val base = GradientDrawable().apply { setColor(Color.rgb(8, 10, 12)) }
        val warmGlow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.14f, 0.0f)
            gradientRadius = 380f * dp
            colors = intArrayOf(Color.argb(30, 246, 196, 83), Color.TRANSPARENT)
        }
        val iceGlow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.95f, 0.55f)
            gradientRadius = 340f * dp
            colors = intArrayOf(Color.argb(22, 127, 178, 255), Color.TRANSPARENT)
        }
        val limeGlow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.45f, 1.0f)
            gradientRadius = 280f * dp
            colors = intArrayOf(Color.argb(16, 200, 242, 107), Color.TRANSPARENT)
        }
        return LayerDrawable(arrayOf(base, warmGlow, iceGlow, limeGlow))
    }

    private fun topRoundedBg(fill: Int, stroke: Int, radiusDp: Float) = GradientDrawable().apply {
        val r = radiusDp * dp
        setColor(fill)
        setStroke(dp.toInt().coerceAtLeast(1), stroke)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun pillBg(fill: Int, stroke: Int, radiusDp: Float = 10f) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp.toInt().coerceAtLeast(1), stroke)
        cornerRadius = radiusDp * dp
    }

    private fun compactBtn(label: String, gold: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 11f
        typeface = fonts.get("poppins", 500)
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding((9 * dp).toInt(), 0, (9 * dp).toInt(), 0)
        setTextColor(if (gold) ink950 else paper)
        background = pillBg(
            if (gold) this@MainActivity.gold else ink700,
            if (gold) goldBright else line,
            radiusDp = 9f,
        )
        setOnClickListener { action() }
    }

    private fun toolChip(label: String, gold: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 11f
        typeface = fonts.get("poppins", 500)
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding((11 * dp).toInt(), 0, (11 * dp).toInt(), 0)
        setTextColor(if (gold) ink950 else paper)
        background = pillBg(
            if (gold) this@MainActivity.gold else ink700,
            if (gold) goldBright else line,
            radiusDp = 10f,
        )
        setOnClickListener { action() }
    }

    private fun enable() {
        val p = preview.project
        val ready = p != null
        val hasAudio = narration != null
        val hasBoth = imported != null && hasAudio
        val free = !exporting && !busy

        playButton.isEnabled = ready && free
        prevSceneButton.isEnabled = ready && free && (p?.scenes?.size ?: 0) > 1
        nextSceneButton.isEnabled = ready && free && (p?.scenes?.size ?: 0) > 1
        snapButton.text = "Snap: ${master?.snapMode?.label ?: SnapMode.WORD.label}"
        snapButton.isEnabled = free
        expandButton.isEnabled = ready && free
        undoButton.isEnabled = free && undoStack.isNotEmpty()
        headerExportButton.isEnabled = ready && !busy
        headerExportButton.text = if (exporting) "Stop" else "Export"

        audioButton.isEnabled = free
        saveButton.isEnabled = free && ready
        fitBox.isEnabled = free && syncedProject == null && editedProject == null
        stretchBox.isEnabled = free && ready

        textButton.isEnabled = transcribing || (free && hasAudio)
        textButton.text = if (transcribing) "Cancel ASR" else "Transcribe"
        alignButton.isEnabled = free && hasBoth
        transcriptButton.isEnabled = free && (master?.words?.isNotEmpty() == true || transcriptText != null)

        autoSyncButton.isEnabled = free && hasBoth
        assistedSyncButton.isEnabled = free && hasBoth && (master?.sentences?.isNotEmpty() == true)
        matchButton.isEnabled = free && hasBoth && (master?.sentences?.isNotEmpty() == true)
        tapButton.isEnabled = free && hasBoth && preview.player != null
        tuneButton.isEnabled = free && marks != null && hasBoth
        removeSyncButton.isEnabled = free && (syncedProject != null || editedProject != null)

        splitButton.isEnabled = free && ready
        addCueButton.isEnabled = free && ready
        manageCuesButton.isEnabled = free && ready
        markersButton.isEnabled = free && ready

        quality.isEnabled = free
        rate.isEnabled = free
        seekBar.isEnabled = ready && free
    }

    private fun refreshClock() {
        val p = preview.project ?: return
        val total = maxOf(p.total, narration?.duration ?: 0.0)
        val txt = "${clock(preview.time)} / ${clock(total)}"
        if (txt != lastClockText) {
            lastClockText = txt
            timeLabel.text = txt
        }
        if (!userScrubbing && total > 0.0) {
            seekBar.progress = ((preview.time / total) * 1000.0).toInt().coerceIn(0, 1000)
        }
        timelineView.setPlayhead(preview.time)
        if (preview.playing != lastPlayingState) {
            lastPlayingState = preview.playing
            playButton.text = if (preview.playing) "❚❚" else "▶"
        }
    }

    private fun clock(t: Double) = "%d:%04.1f".format((t / 60).toInt(), t % 60)

    private fun seekTo(seconds: Double, fromTimeline: Boolean = false, scrubbing: Boolean = false) {
        val p = preview.project ?: return
        val clamped = seconds.coerceIn(0.0, maxOf(p.total, narration?.duration ?: 0.0))
        if (preview.playing) preview.playing = false
        preview.time = clamped
        preview.seekAudio()
        preview.invalidate()
        val hitScene = p.slices.firstOrNull { clamped >= it.start && clamped < it.end }?.index
            ?: p.slices.lastOrNull()?.index
        if (hitScene != null && hitScene != selectedScene) {
            selectedScene = hitScene
            timelineView.setSelectedScene(hitScene)
            updateStatusHint()
            if (!scrubbing && activeTab == StudioPanels.SCENES) renderPanel()
            enable()
        }
        if (!fromTimeline) timelineView.scrollToTime(clamped, animate = !scrubbing)
        val total = maxOf(p.total, narration?.duration ?: 0.0)
        if (!userScrubbing && total > 0.0) {
            seekBar.progress = ((clamped / total) * 1000.0).toInt().coerceIn(0, 1000)
        }
        val txt = "${clock(clamped)} / ${clock(total)}"
        if (txt != lastClockText) {
            lastClockText = txt
            timeLabel.text = txt
        }
        if (lastPlayingState) {
            lastPlayingState = false
            playButton.text = "▶"
        }
    }

    private fun jumpScene(delta: Int) {
        val p = preview.project ?: return
        val slices = p.slices
        if (slices.isEmpty()) return
        val curIdx = slices.indexOfFirst { preview.time >= it.start && preview.time < it.end - 0.02 }
            .takeIf { it >= 0 } ?: selectedScene.coerceIn(0, slices.lastIndex)
        val targetIdx = (curIdx + delta).coerceIn(0, slices.lastIndex)
        selectedScene = targetIdx
        timelineView.setSelectedScene(targetIdx)
        seekTo(slices[targetIdx].start, fromTimeline = false)
        renderPanel()
        setStatus("Scene ${targetIdx + 1}/${slices.size}: ${slices[targetIdx].scene.name}")
        enable()
    }

    private fun togglePlay() {
        val p = preview.project ?: return
        if (!preview.playing && preview.time >= p.total - 0.05) {
            preview.time = 0.0
            timelineView.scrollToTime(0.0, animate = false)
        }
        preview.playing = !preview.playing
        refreshClock()
    }

    private fun cycleSnap() {
        val m = ensureMaster() ?: return
        m.snapMode = m.snapMode.next()
        persistMaster()
        enable()
        setStatus("Snap mode: ${m.snapMode.label}")
    }

    private fun applyAspectRatio(nextAspect: String, notify: Boolean = true) {
        selectedAspect = nextAspect
        aspectBadge.text = nextAspect
        val p = activeProject()
        if (p != null) {
            preview.project = p
        }
        if (notify) setStatus("Aspect ratio set to $nextAspect.")
    }

    private fun cycleAspectRatio() {
        val next = aspectOptions[(aspectOptions.indexOf(selectedAspect) + 1) % aspectOptions.size]
        applyAspectRatio(next)
    }

    private fun askCustomSize(done: () -> Unit = {}) {
        fun field(label: String, value: Int) = EditText(this).apply {
            hint = label
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(value.toString())
        }
        val (w, h) = Frame.size(selectedAspect, 1080)
        val width = field("Width", w)
        val height = field("Height", h)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(width)
            addView(height)
        }
        AlertDialog.Builder(this).setTitle("Custom size (width, height)").setView(box)
            .setPositiveButton("Apply") { _, _ ->
                val next = "${width.text.toString().trim()}:${height.text.toString().trim()}"
                if (Frame.parse(next) == null) setStatus("Use a shape between 2:5 and 5:2.")
                else {
                    applyAspectRatio(next)
                    done()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pushUndo() {
        val cur = activeProject() ?: return
        if (undoStack.size >= 25) undoStack.removeFirst()
        undoStack.addLast(cur)
    }

    private fun undoEdit() {
        if (undoStack.isEmpty()) return
        adopt(ProjectEdit.canonical(undoStack.removeLast()).toString(2))
        setStatus("Undid last edit.")
    }

    private fun activeProject(): Project? {
        val base = imported ?: return null
        val audio = narration
        val core = editedProject ?: syncedProject ?: if (audio != null && fitBox.isChecked) base.fittedTo(audio.duration) else base
        val withMeta = if (master != null) {
            val m = master!!
            if (masterMetaDirty || cachedMasterMeta == null) {
                cachedMasterMeta = m.toJson()
                masterMetaDirty = false
            }
            core.withWordTimes(m.words.map { it.start to it.end }).withCues(m.cues.toList()).withAudioFirstMeta(cachedMasterMeta)
        } else core
        val withAspect = if (withMeta.aspect != selectedAspect) withMeta.withAspect(selectedAspect) else withMeta
        return if (kotlin.math.abs(withAspect.syncOffsetSec - syncOffsetSec) > 1e-5) withAspect.withSyncOffset(syncOffsetSec) else withAspect
    }

    private fun ensureMaster(): AudioMasterTimeline? {
        master?.let { return it }
        val p = activeProject() ?: return null
        val audio = narration
        val shaStr = audio?.let(::fingerprintCached) ?: sha(p.source.toByteArray())
        val dur = audio?.duration ?: maxOf(1.0, p.total)
        val quiet = audio?.let { silences?.takeIf { s -> s.first === it }?.second }.orEmpty()
        val al = audio?.let { aligned?.takeIf { a -> a.first === it }?.second }
        return AudioMasterTimeline.fromProject(p, shaStr, dur, quiet, al, transcriptText).also { m ->
            p.visualCues.forEach { m.addOrUpdateCue(it) }
            master = m
            masterMetaDirty = true
        }
    }

    private fun applyTimeline() {
        val p = activeProject()
        preview.playing = false
        preview.project = p
        titleLabel.text = p?.name?.takeIf { it.isNotBlank() } ?: "Frame Studio"
        aspectBadge.text = selectedAspect
        val audio = narration
        val dur = maxOf(audio?.duration ?: 0.0, p?.total ?: 1.0)
        if (p != null && master == null) ensureMaster()
        timelineView.bind(p, master, audio?.peaks ?: FloatArray(0), dur, selectedScene.coerceIn(0, maxOf(0, (p?.scenes?.size ?: 1) - 1)))
        updateStatusHint()
        refreshClock()
        renderPanel()
        enable()
    }

    private fun updateStatusHint() {
        val p = preview.project ?: run {
            setStatus(
                if (narration != null) "Narration loaded (${clock(narration!!.duration)}). Open a project JSON."
                else "Import a FrameStudio JSON project and narration audio to begin."
            )
            return
        }
        val m = master
        val cueInfo = if (m != null && m.cues.isNotEmpty()) " · ${m.cues.size} cues" else ""
        val alInfo = if (m != null && m.alignedCount() > 0) " · ${m.alignedCount()}/${m.words.size} CTC" else ""
        val sel = p.scenes.getOrNull(selectedScene)?.name?.let { " · #${selectedScene + 1} $it" }.orEmpty()
        setStatus("${p.scenes.size} scenes · ${clock(p.total)}$alInfo$cueInfo$sel")
    }

    // ---- Manual Timeline Operations ----

    private fun applySceneDragTrim(sceneIndex: Int, newStart: Double, newEnd: Double) {
        val cur = activeProject() ?: return
        val dur = narration?.duration ?: cur.total
        pushUndo()
        editedProject = cur.updateSliceBounds(sceneIndex, newStart, newEnd, dur)
        applyTimeline()
        persistMaster()
        setStatus("Adjusted scene ${sceneIndex + 1} (${"%.1f".format(newStart)}–${"%.1f".format(newEnd)}s).")
    }

    private fun splitAtPlayhead() {
        val cur = activeProject() ?: return
        val sl = cur.slices.firstOrNull { preview.time >= it.start && preview.time <= it.end } ?: cur.slices.getOrNull(selectedScene) ?: return
        val cut = if (preview.time > sl.start + 0.25 && preview.time < sl.end - 0.25) preview.time else (sl.start + sl.end) / 2.0
        pushUndo()
        editedProject = cur.splitSceneAt(sl.index, cut)
        selectedScene = (sl.index + 1).coerceAtMost((editedProject?.scenes?.size ?: 1) - 1)
        applyTimeline()
        persistMaster()
        setStatus("Split scene at ${clock(cut)} (visual JSON layers preserved).")
    }

    // ---- Visual Cue Engine ----

    private fun addCueAtPlayhead() {
        val m = ensureMaster() ?: return
        showVisualCueEditor(this, m, preview.time, existing = null, onSave = { cue ->
            m.addOrUpdateCue(cue)
            applyTimeline()
            persistMaster()
            seekTo(cue.time)
            setStatus("Added ${cue.kind.label} cue at ${clock(cue.time)}.")
        })
    }

    private fun editCue(cue: VisualCue) {
        val m = ensureMaster() ?: return
        showVisualCueEditor(this, m, preview.time, existing = cue, onSave = { updated ->
            m.addOrUpdateCue(updated)
            applyTimeline()
            persistMaster()
            seekTo(updated.time)
            setStatus("Updated ${updated.kind.label} cue.")
        }, onDelete = { del ->
            m.removeCue(del.id)
            applyTimeline()
            persistMaster()
            setStatus("Removed visual cue.")
        })
    }

    private fun openCueList() {
        val m = ensureMaster() ?: return
        showCueListDialog(this, m,
            onJump = { t -> seekTo(t) },
            onAdd = { addCueAtPlayhead() },
            onEdit = { c -> editCue(c) },
        )
    }

    private fun openMarkers() {
        val m = ensureMaster() ?: return
        showMarkersDialog(this, m, preview.time,
            onJump = { t -> seekTo(t) },
            onChanged = { applyTimeline(); persistMaster() },
        )
    }

    private fun openExpandedTimeline() {
        val p = activeProject() ?: return
        val audio = narration
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(9, 10, 13))
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(TextView(this).apply {
            text = "TIMELINE EDITOR"
            textSize = 12f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(214, 174, 91))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val bigTimeline = TimelineEditorView(this).apply {
            pxPerSec = maxOf(120f, timelineView.pxPerSec)
            bind(p, master, audio?.peaks ?: FloatArray(0), maxOf(audio?.duration ?: 0.0, p.total), selectedScene)
            scrollToTime(preview.time, animate = false)
            onSeek = { seekTo(it, fromTimeline = true) }
            onSelectScene = { selectedScene = it }
            onSceneBoundsChanged = { idx, s, e ->
                applySceneDragTrim(idx, s, e)
                bindRefresh(this, audio)
            }
            onCueTapped = { editCue(it) }
        }
        bar.addView(compactBtn("−") { bigTimeline.pxPerSec -= 35f }, LinearLayout.LayoutParams((34 * dp).toInt(), (32 * dp).toInt()).apply { rightMargin = (3 * dp).toInt() })
        bar.addView(compactBtn("+") { bigTimeline.pxPerSec += 35f }, LinearLayout.LayoutParams((34 * dp).toInt(), (32 * dp).toInt()).apply { rightMargin = (4 * dp).toInt() })
        bar.addView(compactBtn("Split") {
            splitAtPlayhead()
            bindRefresh(bigTimeline, audio)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * dp).toInt()).apply { rightMargin = (4 * dp).toInt() })
        bar.addView(compactBtn("+ Cue", gold = true) { addCueAtPlayhead() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * dp).toInt()).apply { rightMargin = (4 * dp).toInt() })
        bar.addView(compactBtn("Close") { dialog.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * dp).toInt()))
        root.addView(bar)
        root.addView(bigTimeline, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = (10 * dp).toInt() })
        dialog.setContentView(root)
        dialog.show()
    }

    private fun bindRefresh(tv: TimelineEditorView, audio: Narration?) {
        val p = activeProject() ?: return
        tv.bind(p, master, audio?.peaks ?: FloatArray(0), maxOf(audio?.duration ?: 0.0, p.total), selectedScene)
    }

    // ---- Sync Modes ----

    private fun autoSync() {
        val base = imported ?: return
        val audio = narration ?: return
        withSilences(audio, "Finding natural pauses…") { quiet ->
            val pauses = quiet.filter { it.first > 0 }.map { (it.first + it.second) / 2 }
            val weights = base.scenes.map { s -> SyncMath.tokens(s.narration).size.coerceAtLeast(1) }
            val cuts = AutoSync.cuts(weights, audio.duration, pauses)
            val snapped = cuts.drop(1).dropLast(1).count { it in pauses }
            val list = base.scenes.mapIndexed { i, s -> "${s.name}: ${clock(cuts[i])} – ${clock(cuts[i + 1])}" }
            AlertDialog.Builder(this)
                .setTitle("Auto Sync · $snapped/${cuts.size - 2} on pauses")
                .setItems(list.toTypedArray(), null)
                .setPositiveButton("Apply") { _, _ ->
                    pushUndo()
                    editedProject = null
                    useMarks(Marks(false, cuts.dropLast(1)))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun openAssistedSync() {
        val base = imported ?: return
        val audio = narration ?: return
        val m = ensureMaster() ?: return
        withSilences(audio, "Preparing sentences…") { quiet ->
            showAssistedSyncDialog(this, m.sentences, base.scenes, preview.player) { assignments ->
                pushUndo()
                editedProject = base.applySentenceAssignments(assignments, base.scenes, audio.duration, quiet, stretchBox.isChecked)
                assignments.forEach { (seg, scIdx) -> m.assignScene(seg.index, scIdx) }
                applyTimeline()
                persistMaster()
                setStatus("Applied Assisted Sync across ${assignments.size} sentences.")
            }
        }
    }

    private fun openScriptMatcher() {
        val base = imported ?: return
        val audio = narration ?: return
        val m = ensureMaster() ?: return
        val suggestions = ScriptMatcher.suggest(m.sentences, base.scenes)
        withSilences(audio, "Matching visuals to narration…") { quiet ->
            showScriptMatcherDialog(this, suggestions, base.scenes) { approved ->
                pushUndo()
                val pairs = approved.mapNotNull { (sug, scIdx) ->
                    m.sentences.firstOrNull { it.index == sug.sentenceIndex }?.let { it to scIdx }
                }
                editedProject = base.applySentenceAssignments(pairs, base.scenes, audio.duration, quiet, stretchBox.isChecked)
                applyTimeline()
                persistMaster()
                setStatus("Applied ${pairs.size} approved visual matches.")
            }
        }
    }

    private fun openWordTranscript() {
        val m = ensureMaster() ?: return editTranscriptRaw()
        showWordTranscriptEditor(
            activity = this,
            master = m,
            player = preview.player,
            rawTranscriptFallback = transcriptText,
            onSeek = { seekTo(it) },
            onEditRawText = { editTranscriptRaw() },
            onChanged = {
                masterMetaDirty = true
                applyTimeline()
                persistMaster()
                setStatus("Word timing updated — anchored visual cues followed narration.")
            },
        )
    }

    private fun chooseTapMode() {
        AlertDialog.Builder(this).setTitle("Tap to sync")
            .setItems(arrayOf("Every caption line (most accurate)", "Only scene changes (fewer taps)")) { _, which -> startTapping(which == 0) }
            .show()
    }

    private fun startTapping(byLine: Boolean) {
        val base = imported ?: return
        val audio = narration ?: return
        withSilences(audio, "Analysing narration pauses…") { quiet ->
            val player = preview.player ?: return@withSilences
            val units = SyncMath.units(base.scenes, byLine)
            fun open(kept: List<Double>) {
                preview.playing = false
                tapScreen = TapSyncScreen(this, units, player, audio.duration, quiet, kept) {
                    pushUndo()
                    editedProject = null
                    useMarks(Marks(byLine, it))
                }.also { it.show() }
            }
            val before = marks?.takeIf { syncedProject != null && it.byLine == byLine }?.times?.filter { it < preview.time - 0.1 }.orEmpty()
            if (before.size < 2) open(emptyList())
            else AlertDialog.Builder(this).setTitle("Where to start?")
                .setItems(arrayOf("Continue from playhead", "Start over")) { _, which -> open(if (which == 0) before else emptyList()) }
                .show()
        }
    }

    private fun fineTune() {
        val base = imported ?: return
        val audio = narration ?: return
        val value = marks ?: return
        preview.playing = false
        showFineTune(this, SyncMath.units(base.scenes, value.byLine), value.times, audio.duration, preview.player) {
            pushUndo()
            editedProject = null
            useMarks(Marks(value.byLine, it))
        }
    }

    private fun removeSync() {
        val base = imported
        val audio = narration
        if (base != null && audio != null) {
            val baseSha = sha(base.source.toByteArray()).take(32)
            val audioSha = fingerprintCached(audio).take(32)
            ioExecutor.execute {
                runCatching { File(filesDir, "sync/$baseSha-$audioSha.json").delete() }
                runCatching { File(filesDir, "master/$baseSha-$audioSha.json").delete() }
            }
        }
        marks = null
        syncedProject = null
        editedProject = null
        master = null
        undoStack.clear()
        applyTimeline()
        setStatus("Sync reset. Original JSON visuals remain untouched.")
    }

    // ---- Audio Analysis, Moonshine ASR, & NeMo CTC Forced Alignment ----

    private fun withSilences(audio: Narration, message: String, next: (List<Pair<Double, Double>>) -> Unit) {
        silences?.takeIf { it.first === audio }?.let { return next(it.second) }
        busy = true
        preview.playing = false
        setStatus(message)
        enable()
        Thread {
            val result = runCatching { AutoSync.silences(audio.pcm, audio.rate, audio.channels) }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                enable()
                result.onSuccess { silences = audio to it; next(it) }
                    .onFailure { setStatus("Could not analyse audio: ${it.message}", isError = true) }
            }
        }.start()
    }

    private fun useMarks(value: Marks) {
        val base = imported ?: return
        val audio = narration ?: return
        if (value.times.size != SyncMath.units(base.scenes, value.byLine).size) return
        marks = value
        rebuildFromMarks()
    }

    private fun rebuildFromMarks() {
        val base = imported ?: return
        val audio = narration ?: return
        val value = marks ?: return
        val quiet = silences?.takeIf { it.first === audio }?.second ?: return
        val units = SyncMath.units(base.scenes, value.byLine)
        if (value.times.size != units.size) return
        rememberMarks(base, audio, value)
        val words = aligned?.takeIf { it.first === audio }?.second
        syncedProject = SyncMath.apply(base, units, value.times, audio.duration, quiet, stretchBox.isChecked, words)
        master = AudioMasterTimeline.fromProject(syncedProject!!, fingerprintCached(audio), audio.duration, quiet, words, transcriptText, existing = master)
        applyTimeline()
        persistMaster()
    }

    private fun askTranscribe() {
        if (Transcriber(applicationContext).installed) return transcribe()
        AlertDialog.Builder(this)
            .setTitle("Download offline ASR model?")
            .setMessage("Moonshine Tiny EN (INT8), ~108 MB, downloaded once. Transcription then works completely offline.")
            .setPositiveButton("Download") { _, _ -> transcribe() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun transcribe() {
        val audio = narration ?: return
        busy = true
        transcribing = true
        stopText.set(false)
        preview.playing = false
        setStatus("Preparing offline transcription…")
        enable()
        val app = applicationContext
        Thread {
            val result = runCatching {
                val engine = Transcriber(app)
                val show = { text: String -> runOnUiThread { setStatus(text) } }
                if (!engine.installed) engine.download({ stopText.get() }) { show(it) }
                show("Transcribing narration…")
                engine.transcribe(audio, { stopText.get() }) { show("Transcribing… $it%") }
            }
            runOnUiThread {
                busy = false
                transcribing = false
                if (isDestroyed) return@runOnUiThread
                enable()
                result.onFailure { setStatus(if (stopText.get()) "Transcription cancelled." else "Transcription failed: ${it.message}", isError = !stopText.get()) }
                result.onSuccess { text ->
                    transcriptText = text
                    saveTranscript(text, narration)
                    setStatus("Transcript ready · ${SyncMath.tokens(text).size} words.")
                    enable()
                    editTranscriptRaw()
                }
            }
        }.start()
    }

    private fun alignWords() {
        val base = imported ?: run { setStatus("Import a project JSON first."); return }
        val audio = narration ?: run { setStatus("Import narration audio first."); return }
        val scriptWords = base.scenes.flatMap { SyncMath.tokens(it.narration) }.ifEmpty {
            SyncMath.tokens(transcriptText.orEmpty())
        }
        if (scriptWords.isEmpty()) {
            setStatus("Add scene narration or run Transcribe first.")
            return
        }
        val app = applicationContext
        busy = true
        preview.playing = false
        setStatus("Preparing CTC forced alignment…")
        enable()
        Thread {
            val result = runCatching {
                val models = File(app.filesDir, "models").apply { mkdirs() }
                val show = { text: String -> runOnUiThread { setStatus(text) } }
                val script = scriptWords.joinToString(" ")
                val audioHash = computeAndCacheFingerprint(audio)
                val cache = File(app.filesDir, "alignments/${audioHash.take(32)}-${sha(script.toByteArray()).take(32)}.txt")
                ForcedAligner.loadCache(cache, scriptWords.size) ?: run {
                    if (!ForcedAligner.installed(models)) ForcedAligner.download(models) { show(it) }
                    show("Running CTC forced alignment…")
                    val samples = ForcedAligner.toMono16k(audio.pcm, audio.rate, audio.channels)
                    val times = ForcedAligner(models).align(samples, scriptWords)
                    ForcedAligner.saveCache(cache, times)
                    times
                }
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                enable()
                result.onFailure { setStatus("Word alignment failed: ${it.message}", isError = true) }
                result.onSuccess { times ->
                    aligned = audio to times.toList()
                    val hits = times.count { it[0].isFinite() }
                    withSilences(audio, "Building master timeline…") { quiet ->
                        val p = syncedProject ?: editedProject ?: base.fittedTo(audio.duration)
                        master = AudioMasterTimeline.fromProject(p, fingerprintCached(audio), audio.duration, quiet, times.toList(), transcriptText, existing = master)
                        if (marks != null) rebuildFromMarks() else {
                            applyTimeline()
                            persistMaster()
                        }
                        setStatus("Forced alignment complete · $hits of ${times.size} words timed.")
                    }
                }
            }
        }.start()
    }

    // ---- Persistence (Async to avoid UI freezes / ANRs) ----

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun computeFingerprintBlocking(audio: Narration): String {
        val md = MessageDigest.getInstance("SHA-256")
        audio.source.inputStream().buffered().use { input ->
            val b = ByteArray(65536)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun computeAndCacheFingerprint(audio: Narration): String {
        cachedFingerprint?.takeIf { it.first === audio }?.let { return it.second }
        return computeFingerprintBlocking(audio).also { cachedFingerprint = audio to it }
    }

    /** Fast non-blocking lookup for UI-thread callers; schedules hashing if not cached yet. */
    private fun fingerprintCached(audio: Narration): String {
        cachedFingerprint?.takeIf { it.first === audio }?.let { return it.second }
        return "${audio.source.name}-${audio.source.length()}"
    }

    private fun syncFile(base: Project, audioSha: String) =
        File(filesDir, "sync/${sha(base.source.toByteArray()).take(32)}-${audioSha.take(32)}.json")

    private fun masterFile(base: Project, audioSha: String) =
        File(filesDir, "master/${sha(base.source.toByteArray()).take(32)}-${audioSha.take(32)}.json")

    private fun latestProjectFile() = File(filesDir, "project/latest.json")

    private fun persistProjectRaw(raw: String) = runCatching {
        latestProjectFile().apply { parentFile!!.mkdirs() }.writeText(raw)
    }

    private fun persistMaster() {
        val base = imported ?: return
        val audio = narration ?: return
        val jsonText = master?.toJson()?.toString() ?: return
        val baseSha = sha(base.source.toByteArray()).take(32)
        ioExecutor.execute {
            runCatching {
                val audioSha = computeAndCacheFingerprint(audio).take(32)
                File(filesDir, "master/$baseSha-$audioSha.json").apply { parentFile!!.mkdirs() }.writeText(jsonText)
            }
        }
    }

    private fun rememberMarks(base: Project, audio: Narration, value: Marks) {
        val baseSha = sha(base.source.toByteArray()).take(32)
        val times = JSONArray().apply { value.times.forEach { put(it) } }
        val payload = JSONObject().put("byLine", value.byLine).put("times", times).put("stretch", stretchBox.isChecked).toString()
        ioExecutor.execute {
            runCatching {
                val audioSha = computeAndCacheFingerprint(audio).take(32)
                File(filesDir, "sync/$baseSha-$audioSha.json").apply { parentFile!!.mkdirs() }.writeText(payload)
            }
        }
    }

    /** Restores saved narration audio in the background while leaving the Projects screen open. */
    private fun restoreNarrationOnlyAsync() {
        ioExecutor.execute {
            val loadedAudio = NarrationStore.restore(applicationContext) ?: return@execute
            val audioHash = runCatching { computeAndCacheFingerprint(loadedAudio) }.getOrNull()
            val loadedTranscript = audioHash?.let { loadTranscript(it) }
            val loadedPlayer = runCatching {
                MediaPlayer().apply { setDataSource(loadedAudio.source.absolutePath); prepare() }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed) {
                    runCatching { loadedPlayer?.release() }
                    return@runOnUiThread
                }
                narration = loadedAudio
                transcriptText = loadedTranscript
                preview.player = loadedPlayer
                if (audioMuted) runCatching { loadedPlayer?.setVolume(0f, 0f) }
            }
        }
    }

    private fun restoreWorkspaceAsync() {
        setStatus("Loading workspace…")
        ioExecutor.execute {
            val loadedAudio = NarrationStore.restore(applicationContext)
            val audioHash = loadedAudio?.let { runCatching { computeAndCacheFingerprint(it) }.getOrNull() }
            val loadedTranscript = if (loadedAudio != null && audioHash != null) loadTranscript(audioHash) else null
            val loadedPlayer = loadedAudio?.let { a ->
                runCatching { MediaPlayer().apply { setDataSource(a.source.absolutePath); prepare() } }.getOrNull()
            }
            val projFile = latestProjectFile()
            val loadedProject = if (projFile.isFile) runCatching { Project.fromJson(projFile.readText()) }.getOrNull() else null
            val loadedMaster = if (loadedProject != null && audioHash != null) {
                val mf = masterFile(loadedProject, audioHash)
                if (mf.isFile) runCatching { AudioMasterTimeline.fromJson(JSONObject(mf.readText())) }.getOrNull() else null
            } else null
            val savedSync = if (loadedProject != null && audioHash != null) {
                val sf = syncFile(loadedProject, audioHash)
                if (sf.isFile) runCatching {
                    val o = JSONObject(sf.readText())
                    val a = o.getJSONArray("times")
                    Marks(o.getBoolean("byLine"), (0 until a.length()).map { a.getDouble(it) }) to o.optBoolean("stretch")
                }.getOrNull() else null
            } else null

            runOnUiThread {
                if (isDestroyed) {
                    loadedPlayer?.release()
                    return@runOnUiThread
                }
                narration = loadedAudio
                transcriptText = loadedTranscript
                preview.player = loadedPlayer
                imported = loadedProject
                if (loadedProject != null && Frame.parse(loadedProject.aspect) != null) {
                    applyAspectRatio(loadedProject.aspect, notify = false)
                }
                master = loadedMaster
                if (savedSync != null && loadedAudio != null) {
                    stretchBox.isChecked = savedSync.second
                    withSilences(loadedAudio, "Restoring sync…") { useMarks(savedSync.first) }
                } else {
                    applyTimeline()
                }
            }
        }
    }

    private fun saveTranscript(text: String, audio: Narration?) {
        if (audio == null) return
        ioExecutor.execute {
            runCatching {
                val hash = computeAndCacheFingerprint(audio)
                val dir = File(filesDir, "transcripts").apply { mkdirs() }
                File(dir, "latest.json").writeText(JSONObject().put("audioSha256", hash).put("text", text).toString())
            }
        }
    }

    private fun loadTranscript(audioHash: String): String? = runCatching {
        val f = File(filesDir, "transcripts/latest.json")
        if (!f.isFile) return null
        val o = JSONObject(f.readText())
        if (o.optString("audioSha256") == audioHash) o.optString("text") else null
    }.getOrNull()

    private fun editTranscriptRaw() {
        val editor = EditText(this).apply {
            setText(transcriptText.orEmpty())
            minLines = 8
            maxLines = 16
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this).setTitle("Raw narration transcript").setView(editor)
            .setPositiveButton("Save") { _, _ ->
                transcriptText = editor.text.toString()
                saveTranscript(transcriptText.orEmpty(), narration)
                setStatus("Transcript saved locally.")
                enable()
            }
            .setNeutralButton("Copy") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Transcript", editor.text))
            }
            .setNegativeButton("Close", null).show()
    }

    // ---- File Import / Save / Export ----

    private fun openProject() = pick("*/*", 1)

    /** Rebuilds the audition mix without changing the source narration or visual timeline. */
    private fun refreshMultitrackPreview() {
        val generation = ++previewMixGeneration
        val base = narration
        val clips = com.mich.facelessnative.audio.AudioClipStore.all(applicationContext)
        val duration = activeProject()?.total ?: maxOf(base?.duration ?: 0.0, clips.maxOfOrNull { it.end } ?: 0.0)
        Thread {
            val mixed = runCatching {
                if (clips.isEmpty()) null else com.mich.facelessnative.audio.MultitrackMixer.render(applicationContext, base, clips, duration)
            }.getOrNull()
            val file = mixed?.narration?.source ?: base?.source
            val player = file?.let { f -> runCatching { MediaPlayer().apply { setDataSource(f.absolutePath); prepare() } }.getOrNull() }
            runOnUiThread {
                if (generation != previewMixGeneration || isFinishing) {
                    player?.release(); mixed?.temporaryFiles?.forEach { it.delete() }; return@runOnUiThread
                }
                val wasPlaying = preview.playing
                val at = preview.time
                preview.playing = false
                preview.player?.release()
                preview.player = player
                previewMixTemps.forEach { runCatching { it.delete() } }
                previewMixTemps = mixed?.temporaryFiles ?: emptyList()
                preview.time = at.coerceAtLeast(0.0)
                if (wasPlaying && player != null && at < player.duration/1000.0) preview.playing = true
                setStatus(if (clips.isEmpty()) "Narration preview ready." else "Multitrack preview updated · ${clips.size} independent audio clips.")
            }
        }.start()
    }

    private fun showVoiceoverRecorder() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 41)
            setStatus("Allow microphone access, then tap Record voiceover again.")
            return
        }
        val box = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(22,18,22,8) }
        val info = TextView(this).apply { text="Record a new voiceover as an independent clip. It will not replace narration or move visual scenes."; setTextColor(Color.WHITE); textSize=13f }
        box.addView(info)
        var dialog: AlertDialog? = null
        dialog = AlertDialog.Builder(this).setTitle("Voiceover recorder").setView(box)
            .setPositiveButton("● Start recording",null).setNegativeButton("Close",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (voiceRecorder == null) {
                    val file=File(filesDir,"audio-clips/voice-${System.currentTimeMillis()}.m4a")
                    file.parentFile?.mkdirs()
                    @Suppress("DEPRECATION") val recorder=MediaRecorder()
                    try {
                        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        recorder.setAudioEncodingBitRate(128000); recorder.setAudioSamplingRate(44100)
                        recorder.setOutputFile(file.absolutePath); recorder.prepare(); recorder.start()
                        voiceRecorder=recorder; voiceRecordingFile=file
                        info.text="Recording… tap Stop and add when finished."
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text="■ Stop and add"
                    } catch(e:Throwable) {
                        runCatching { recorder.release() }; file.delete()
                        setStatus("Could not start microphone recording: ${e.message}",isError=true)
                    }
                } else {
                    val file=voiceRecordingFile
                    runCatching { voiceRecorder?.stop() }
                    runCatching { voiceRecorder?.release() }
                    voiceRecorder=null; voiceRecordingFile=null
                    if(file!=null && file.isFile && file.length()>1024) {
                        val duration=runCatching {
                            MediaMetadataRetriever().let { r -> r.setDataSource(file.absolutePath); ((r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDouble() ?: 0.0)/1000.0).also { r.release() } }
                        }.getOrDefault(0.0)
                        com.mich.facelessnative.audio.AudioClipStore.add(this,
                            com.mich.facelessnative.audio.AudioClip(java.util.UUID.randomUUID().toString(),file.name,file.absolutePath,"Voice",preview.time,0.0,duration.coerceAtLeast(.05)))
                        setStatus("Voiceover added as an independent clip.")
                        refreshMultitrackPreview()
                        renderPanel()
                    } else setStatus("Recording was empty or could not be saved.",isError=true)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun pickNarration() = pick("audio/*", 2)

    @Suppress("DEPRECATION")
    private fun saveJson() {
        val p = activeProject() ?: return
        preview.playing = false
        pendingJson = p.syncedJson()
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, p.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "project" } + " synced.json")
        }, 3)
    }

    @Suppress("DEPRECATION")
    private fun pick(mime: String, request: Int) {
        preview.playing = false
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
        }, request)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == 4) {
            val file=File(filesDir,"audio-clips/import-${System.currentTimeMillis()}.audio")
            file.parentFile?.mkdirs()
            val copied=runCatching { contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } } }
            if(copied.isFailure) { file.delete(); setStatus("Could not import audio clip.",isError=true); return }
            val duration=runCatching {
                val r=MediaMetadataRetriever(); r.setDataSource(file.absolutePath)
                val ms=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                r.release(); ms/1000.0
            }.getOrDefault(0.0)
            if(duration<=0.0) { file.delete(); setStatus("Unsupported or unreadable audio file.",isError=true); return }
            val clip=com.mich.facelessnative.audio.AudioClip(java.util.UUID.randomUUID().toString(),file.name,file.absolutePath,"Music",preview.time,0.0,duration)
            com.mich.facelessnative.audio.AudioClipStore.add(this,clip)
            setStatus("Audio imported as an independent Music clip. Change its track in clip settings.")
            refreshMultitrackPreview()
            renderPanel(); return
        }
        if (requestCode == 3) {
            val json = pendingJson ?: return
            pendingJson = null
            setStatus("Saving synced JSON…")
            ioExecutor.execute {
                val res = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) } }
                runOnUiThread {
                    if (res.isSuccess) setStatus("Saved synced project JSON with audioFirstSync.")
                    else setStatus("Could not save: ${res.exceptionOrNull()?.message}", isError = true)
                }
            }
            return
        }
        busy = true
        enable()
        setStatus("Opening…")
        if (requestCode == 1) Thread {
            val visualsOnly = importVisualsOnly
            val result = runCatching {
                val raw = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val parsed = Project.fromJson(raw, visualsOnly = visualsOnly)
                val savedEntry = projectLibrary.saveNew(raw)
                persistProjectRaw(raw)
                Triple(parsed, savedEntry, visualsOnly)
            }
            runOnUiThread {
                busy = false
                result.onSuccess { (proj, savedEntry, wasVisualsOnly) ->
                    currentProjectId = savedEntry.id
                    imported = proj
                    syncOffsetSec = proj.syncOffsetSec
                    if (Frame.parse(proj.aspect) != null) {
                        applyAspectRatio(proj.aspect, notify = false)
                    }
                    syncedProject = null
                    editedProject = null
                    marks = null
                    master = null
                    masterMetaDirty = true
                    undoStack.clear()
                    selectedScene = 0
                    hideProjectsScreen()
                    applyTimeline()
                    if (wasVisualsOnly) {
                        switchTab(StudioPanels.AUDIO)
                        setStatus("Imported ${proj.scenes.size} visuals (timers stripped). Add audio & tap Sync Visuals!")
                    } else {
                        setStatus("Imported \"${proj.name}\" · ${proj.scenes.size} scenes.")
                    }
                }.onFailure { setStatus("Could not open JSON: ${it.message}", isError = true); enable() }
            }
        }.start()
        else {
            val previous = narration
            preview.player?.release()
            preview.player = null
            Thread {
                val result = runCatching {
                    NarrationImporter.load(applicationContext, uri, onProgress = { percent ->
                        runOnUiThread { setStatus("Decoding narration… $percent%") }
                    })
                }
                val audio = result.getOrNull() ?: previous
                val hash = audio?.let { runCatching { computeAndCacheFingerprint(it) }.getOrNull() }
                val loadedTranscript = hash?.let { loadTranscript(it) }
                val preparedPlayer = audio?.let { a ->
                    runCatching { MediaPlayer().apply { setDataSource(a.source.absolutePath); prepare() } }.getOrNull()
                }
                runOnUiThread {
                    busy = false
                    narration = audio
                    transcriptText = loadedTranscript
                    silences = null
                    aligned = null
                    master = null
                    syncedProject = null
                    editedProject = null
                    marks = null
                    preview.player = preparedPlayer
                    refreshMultitrackPreview()
                    applyTimeline()
                    result.onFailure { setStatus("Could not read audio: ${it.message}", isError = true) }
                }
            }.start()
        }
    }

    private fun openExportDialog() {
        val base = activeProject() ?: run {
            setStatus("Open a project JSON before exporting.", isError = true)
            return
        }
        if (exporting) {
            cancel.set(true)
            return
        }
        preview.playing = false

        var chosenAspect = selectedAspect
        var chosenSide = when (quality.selectedItemPosition) {
            1 -> 1080
            2 -> 540
            else -> 720
        }
        var chosenFps = when (rate.selectedItemPosition) {
            1 -> 24
            2 -> 60
            else -> 30
        }

        val dialog = Dialog(this)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(sheetBg, line, radiusDp = 22f)
            setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
        }

        val eyebrow = TextView(this).apply {
            textSize = 10f
            typeface = fonts.mono
            letterSpacing = 0.08f
            setTextColor(muted)
        }

        fun updateEyebrow() {
            val (w, h) = Frame.size(chosenAspect, chosenSide)
            eyebrow.text = "${w}×${h} · $chosenFps fps · ${"%.1f".format(base.total)}s"
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "Export Reel"
            textSize = 18f
            typeface = fonts.get("poppins", 700)
            setTextColor(paper)
        })
        titleCol.addView(eyebrow)
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(compactBtn("✕") { dialog.dismiss() }, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()))
        card.addView(headerRow)

        fun sectionLabel(textStr: String) = TextView(this).apply {
            text = textStr.uppercase()
            textSize = 9.5f
            letterSpacing = 0.14f
            typeface = fonts.monoBold
            setTextColor(muted)
            setPadding(0, (14 * dp).toInt(), 0, (6 * dp).toInt())
        }

        fun <T> segmentedRow(options: List<Pair<T, String>>, initial: T, onPick: (T) -> Unit): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = pillBg(ink900, lineSoft, radiusDp = 12f)
                setPadding((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt())
            }
            val btns = ArrayList<Pair<T, Button>>()
            fun paint(selected: T) {
                btns.forEach { (v, b) ->
                    val on = v == selected
                    b.setTextColor(if (on) ink950 else paper)
                    b.background = pillBg(if (on) gold else Color.TRANSPARENT, Color.TRANSPARENT, radiusDp = 9f)
                }
            }
            options.forEachIndexed { idx, (value, lbl) ->
                val b = Button(this).apply {
                    text = lbl
                    isAllCaps = false
                    textSize = 11.5f
                    typeface = fonts.get("poppins", 500)
                    stateListAnimator = null
                    minHeight = 0
                    minimumHeight = 0
                    setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), 0)
                    setOnClickListener {
                        paint(value)
                        onPick(value)
                    }
                }
                btns.add(value to b)
                row.addView(b, LinearLayout.LayoutParams(0, (36 * dp).toInt(), 1f).apply {
                    if (idx > 0) leftMargin = (3 * dp).toInt()
                })
            }
            paint(initial)
            return row
        }

        card.addView(sectionLabel("Aspect Ratio"))
        card.addView(segmentedRow(
            listOf("9:16" to "9:16", "16:9" to "16:9", "1:1" to "1:1", "4:5" to "4:5"),
            chosenAspect,
        ) { next ->
            chosenAspect = next
            applyAspectRatio(next, notify = false)
            updateEyebrow()
        })
        card.addView(compactBtn("Custom size…") {
            askCustomSize {
                chosenAspect = selectedAspect
                updateEyebrow()
            }
        })

        card.addView(sectionLabel("Resolution"))
        card.addView(segmentedRow(
            listOf(540 to "540p", 720 to "720p", 1080 to "1080p"),
            chosenSide,
        ) { next ->
            chosenSide = next
            quality.setSelection(when (next) { 1080 -> 1; 540 -> 2; else -> 0 }, false)
            updateEyebrow()
        })

        card.addView(sectionLabel("Frame Rate"))
        card.addView(segmentedRow(
            listOf(24 to "24 fps", 30 to "30 fps", 60 to "60 fps"),
            chosenFps,
        ) { next ->
            chosenFps = next
            rate.setSelection(when (next) { 24 -> 1; 60 -> 2; else -> 0 }, false)
            updateEyebrow()
        })

        card.addView(TextView(this).apply {
            text = if (narration != null) "Narration audio (${clock(narration!!.duration)}) will be mixed into the MP4."
            else "No narration audio loaded — this export will be silent."
            textSize = 11.5f
            setTextColor(muted)
            setPadding(0, (12 * dp).toInt(), 0, (14 * dp).toInt())
        })

        val exportNow = Button(this).apply {
            text = "Export MP4"
            isAllCaps = false
            textSize = 13.5f
            typeface = fonts.get("poppins", 700)
            stateListAnimator = null
            setTextColor(ink950)
            background = pillBg(gold, goldBright, radiusDp = 12f)
            setOnClickListener {
                dialog.dismiss()
                export(aspectOverride = chosenAspect, shortSideOverride = chosenSide, fpsOverride = chosenFps)
            }
        }
        card.addView(exportNow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (44 * dp).toInt()))

        updateEyebrow()
        dialog.setContentView(card)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun export(aspectOverride: String? = null, shortSideOverride: Int? = null, fpsOverride: Int? = null) {
        val base = activeProject() ?: return
        val aspect = aspectOverride ?: selectedAspect
        val p = if (base.aspect != aspect) base.withAspect(aspect) else base
        val side = shortSideOverride ?: when (quality.selectedItemPosition) {
            1 -> 1080
            2 -> 540
            else -> 720
        }
        val fps = fpsOverride ?: when (rate.selectedItemPosition) { 1 -> 24; 2 -> 60; else -> 30 }
        val audio = narration
        preview.playing = false
        cancel.set(false)
        exporting = true
        enable()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setStatus("Starting ${p.aspect} ${side}p · ${fps} fps MP4 export…")
        Thread {
            var mixedAudio: com.mich.facelessnative.audio.MultitrackMixer.Result? = null
            val result = runCatching {
                val independent = com.mich.facelessnative.audio.AudioClipStore.all(applicationContext)
                if (independent.isNotEmpty()) {
                    runOnUiThread { setStatus("Mixing narration, voiceovers, music and sound effects…") }
                    mixedAudio = com.mich.facelessnative.audio.MultitrackMixer.render(
                        applicationContext, audio, independent, p.total
                    ) { cancel.get() }
                }
                Mp4Exporter(applicationContext, fonts).export(
                    project = p,
                    narration = mixedAudio?.narration ?: audio,
                    shortSide = side,
                    fps = fps,
                    cancelled = cancel,
                    onProgress = { frame, total, speed ->
                        runOnUiThread { setStatus("Exporting frame $frame / $total · ${speed.toInt()} fps") }
                    },
                    onStatus = { msg ->
                        runOnUiThread { setStatus(msg) }
                    },
                )
            }
            mixedAudio?.temporaryFiles?.forEach { runCatching { it.delete() } }
            runOnUiThread {
                exporting = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                result.onSuccess {
                    setStatus(
                        "Saved ${p.aspect} ${side}p to Movies/Faceless Studio (${it.seconds.toInt()}s · ${(it.frames / maxOf(0.1, it.seconds)).toInt()} fps)" +
                            if (it.written != it.frames) "\nWarning: encoder kept ${it.written} of ${it.frames} frames." else ""
                    )
                }.onFailure {
                    setStatus(if (cancel.get()) "Export cancelled." else "Export failed: ${it.message}", isError = !cancel.get())
                }
                enable()
            }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        tapScreen?.interrupt()
        preview.playing = false
        refreshClock()
    }

    override fun onDestroy() {
        stopText.set(true)
        tapScreen?.close()
        preview.player?.release()
        preview.player = null
        previewMixGeneration++
        previewMixTemps.forEach { runCatching { it.delete() } }
        previewMixTemps = emptyList()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }
}
