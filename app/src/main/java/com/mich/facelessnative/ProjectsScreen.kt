package com.mich.facelessnative

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mich.facelessnative.engine.Fonts
import com.mich.facelessnative.engine.Frame

/**
 * Full-screen Projects Home Screen modeled on Screenshot 1:
 * Shown on launch instead of opening directly into a past project.
 * Includes search bar, "+ Start New Animation" dashed card, "+ New", JSON import, and project cards.
 */
class ProjectsScreen(
    private val activity: Activity,
    private val library: ProjectLibrary,
    private val fonts: Fonts,
    private val onOpenProject: (SavedProjectEntry) -> Unit,
    private val onCreateNew: () -> Unit,
    private val onImportJson: () -> Unit,
    private val onCloseToEditor: (() -> Unit)? = null,
) {
    private val dp get() = activity.resources.displayMetrics.density
    private val bgDark = Color.rgb(11, 14, 18)
    private val cardDark = Color.rgb(20, 24, 30)
    private val cardBorder = Color.rgb(42, 48, 58)
    private val blueAccent = Color.rgb(47, 142, 255)
    private val textLight = Color.rgb(244, 246, 250)
    private val textMuted = Color.rgb(142, 152, 168)

    private var allEntries: List<SavedProjectEntry> = emptyList()
    private var query = ""
    private var listContainer: LinearLayout? = null

    private fun roundedBg(fill: Int, stroke: Int = Color.TRANSPARENT, strokePx: Int = 0, radiusDp: Float = 12f) =
        GradientDrawable().apply {
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, stroke)
            cornerRadius = radiusDp * dp
        }

    private fun dashedCardBg(radiusDp: Float = 16f): android.graphics.drawable.Drawable {
        val r = radiusDp * dp
        val shape = RoundRectShape(floatArrayOf(r, r, r, r, r, r, r, r), null, null)
        return ShapeDrawable(shape).apply {
            paint.color = Color.rgb(58, 66, 78)
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 1.5f * dp
            paint.pathEffect = DashPathEffect(floatArrayOf(8f * dp, 6f * dp), 0f)
        }
    }

    fun buildView(): View {
        allEntries = library.list()
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgDark)
        }

        // Top Header Bar (matches screenshot 1)
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
        }
        // Badge "LS"
        header.addView(TextView(activity).apply {
            text = "LS"
            textSize = 12f
            typeface = fonts.get("poppins", 700)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(blueAccent, radiusDp = 9f)
        }, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()).apply { rightMargin = (10 * dp).toInt() })

        header.addView(TextView(activity).apply {
            text = "LUMEN STUDIO"
            textSize = 14f
            letterSpacing = 0.06f
            typeface = fonts.get("poppins", 700)
            setTextColor(textLight)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Import / Upload icon button
        header.addView(TextView(activity).apply {
            text = "↑"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textLight)
            gravity = Gravity.CENTER
            background = roundedBg(Color.rgb(28, 33, 41), cardBorder, dp.toInt().coerceAtLeast(1), 10f)
            setOnClickListener { onImportJson() }
        }, LinearLayout.LayoutParams((36 * dp).toInt(), (34 * dp).toInt()).apply { rightMargin = (8 * dp).toInt() })

        // "+ New" blue pill button
        header.addView(TextView(activity).apply {
            text = "+ New"
            textSize = 12.5f
            typeface = fonts.get("poppins", 700)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
            background = roundedBg(blueAccent, radiusDp = 10f)
            setOnClickListener { onCreateNew() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * dp).toInt()).apply { rightMargin = (8 * dp).toInt() })

        if (onCloseToEditor != null) {
            header.addView(TextView(activity).apply {
                text = "✕"
                textSize = 14f
                setTextColor(textMuted)
                gravity = Gravity.CENTER
                setOnClickListener { onCloseToEditor.invoke() }
            }, LinearLayout.LayoutParams((28 * dp).toInt(), (34 * dp).toInt()))
        }
        root.addView(header)
        root.addView(View(activity).apply { setBackgroundColor(Color.argb(22, 255, 255, 255)) }, LinearLayout.LayoutParams(-1, 1))

        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (28 * dp).toInt())
        }

        // Heading
        content.addView(TextView(activity).apply {
            text = "Projects"
            textSize = 22f
            typeface = fonts.get("poppins", 700)
            setTextColor(textLight)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        // Search Bar
        val searchBox = EditText(activity).apply {
            hint = "Search animations..."
            setHintTextColor(textMuted)
            setTextColor(textLight)
            textSize = 13.5f
            isSingleLine = true
            background = roundedBg(Color.rgb(22, 26, 33), cardBorder, dp.toInt().coerceAtLeast(1), 12f)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s?.toString()?.trim().orEmpty()
                    renderCards()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        content.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (16 * dp).toInt() })

        // Dashed "+ Start New Animation" card (exact hero element from screenshot 1)
        val newCardFrame = FrameLayout(activity).apply {
            background = roundedBg(Color.rgb(17, 20, 26), radiusDp = 16f)
            foreground = dashedCardBg(16f)
            setOnClickListener { onCreateNew() }
        }
        val newCardInner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (44 * dp).toInt(), (16 * dp).toInt(), (44 * dp).toInt())
        }
        newCardInner.addView(TextView(activity).apply {
            text = "+"
            textSize = 24f
            setTextColor(textMuted)
            gravity = Gravity.CENTER
            background = roundedBg(Color.rgb(34, 39, 48), radiusDp = 12f)
        }, LinearLayout.LayoutParams((46 * dp).toInt(), (46 * dp).toInt()).apply { bottomMargin = (12 * dp).toInt() })
        newCardInner.addView(TextView(activity).apply {
            text = "Start New Animation"
            textSize = 14f
            typeface = fonts.get("poppins", 500)
            setTextColor(textMuted)
        })
        newCardFrame.addView(newCardInner, FrameLayout.LayoutParams(-1, -2))
        content.addView(newCardFrame, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (18 * dp).toInt() })

        listContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listContainer, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        renderCards()
        return root
    }

    fun refresh() {
        allEntries = library.list()
        renderCards()
    }

    private fun renderCards() {
        val box = listContainer ?: return
        box.removeAllViews()
        val filtered = if (query.isBlank()) allEntries else allEntries.filter {
            it.name.contains(query, ignoreCase = true) || it.themeId.contains(query, ignoreCase = true)
        }
        if (filtered.isEmpty() && allEntries.isNotEmpty()) {
            box.addView(TextView(activity).apply {
                text = "No matching projects for \"$query\""
                textSize = 12.5f
                setTextColor(textMuted)
                gravity = Gravity.CENTER
                setPadding(0, (24 * dp).toInt(), 0, (24 * dp).toInt())
            })
            return
        }
        filtered.forEach { entry ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(cardDark, cardBorder, dp.toInt().coerceAtLeast(1), 16f)
                clipToOutline = true
                setOnClickListener { onOpenProject(entry) }
            }
            val img = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(12, 16, 22))
                library.thumbnailFor(entry, fonts, 540, 290)?.let { setImageBitmap(it) }
            }
            card.addView(img, LinearLayout.LayoutParams(-1, (160 * dp).toInt()))

            val footer = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (11 * dp).toInt(), (10 * dp).toInt(), (11 * dp).toInt())
                setBackgroundColor(Color.rgb(18, 22, 28))
            }
            val meta = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            meta.addView(TextView(activity).apply {
                text = entry.name
                textSize = 13.5f
                typeface = fonts.get("poppins", 700)
                setTextColor(textLight)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val (w, h) = Frame.size(entry.aspect, 540)
            val durStr = "%d:%04.1f".format((entry.durationSec / 60).toInt(), entry.durationSec % 60)
            meta.addView(TextView(activity).apply {
                text = "$w×$h  ·  ${entry.sceneCount} SCENES  ·  $durStr"
                textSize = 10f
                typeface = fonts.mono
                setTextColor(textMuted)
                maxLines = 1
            })
            footer.addView(meta, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = (8 * dp).toInt() })

            // Duplicate button
            footer.addView(TextView(activity).apply {
                text = "⧉"
                textSize = 15f
                setTextColor(textMuted)
                gravity = Gravity.CENTER
                setOnClickListener {
                    library.duplicate(entry)
                    refresh()
                }
            }, LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()))

            // Delete button
            footer.addView(TextView(activity).apply {
                text = "🗑"
                textSize = 14f
                setTextColor(Color.rgb(255, 118, 108))
                gravity = Gravity.CENTER
                setOnClickListener {
                    AlertDialog.Builder(activity)
                        .setTitle("Delete \"${entry.name}\"?")
                        .setMessage("This removes the project from your local library.")
                        .setPositiveButton("Delete") { _, _ ->
                            library.delete(entry)
                            refresh()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }, LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()))

            card.addView(footer)
            box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (14 * dp).toInt() })
        }
    }
}
