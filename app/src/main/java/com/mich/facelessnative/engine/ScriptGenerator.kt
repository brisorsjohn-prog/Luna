package com.mich.facelessnative.engine

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Port of Lumen Studio's Script-to-Video generator, keyword selector, metaphor classifier,
 * AI schema prompt, and starter example projects.
 */
object ScriptGenerator {

    private val stopWords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "your", "you", "are", "was", "were",
        "have", "has", "had", "not", "but", "what", "when", "where", "which", "who", "will", "would",
        "into", "about", "there", "their", "them", "they", "been", "being", "some", "more", "most",
        "just", "only", "very", "than", "then", "also", "like", "make", "made", "know", "take", "over",
    )

    fun splitSentences(raw: String): List<String> {
        val cleaned = raw.replace("\r", " ").replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    fun pickKeywords(sentence: String, limit: Int = 2): List<String> {
        val words = sentence.split(Regex("\\s+"))
            .map { it.replace(Regex("[^A-Za-z0-9'-]"), "").trim() }
            .filter { it.length >= 4 && it.lowercase() !in stopWords }
        if (words.isEmpty()) return emptyList()
        return words.sortedByDescending { it.length }.distinctBy { it.lowercase() }.take(limit)
    }

    fun classifyKind(sentence: String, index: Int): String {
        val s = sentence.lowercase()
        return when {
            Regex("choose|choice|option|either|decide|branch|vs|versus|path a").containsMatchIn(s) -> "decision-branch"
            Regex("noise|distract|cut|filter|ignore|clutter|remove").containsMatchIn(s) -> "noise-cut"
            Regex("crowd|audience|people|everyone|listen|viral|reach|group").containsMatchIn(s) -> "audience-grid"
            Regex("loop|repeat|ramble|circle|stuck|overthink|spin").containsMatchIn(s) -> "rambler-loop"
            Regex("focus|single|one thing|point|collapse|converge|center").containsMatchIn(s) -> "scatter-to-point"
            Regex("step|first|second|third|process|system|framework|order").containsMatchIn(s) -> "path-diagram"
            Regex("compare|before|after|steady|wave|chaos|calm").containsMatchIn(s) -> "waveform-compare"
            Regex("pause|breathe|wait|silence|slow|rest|still").containsMatchIn(s) -> "pause-breathe"
            Regex("clear|clarity|signal|transform|morph|turn into|sharp").containsMatchIn(s) -> "signal-morph"
            Regex("fill|bucket|leak|phone|energy|hold|drain|contain").containsMatchIn(s) -> "particle-metaphor"
            Regex("journey|start|goal|grow|reach|build|future|roadmap").containsMatchIn(s) -> "journey"
            else -> listOf(
                "journey", "signal-morph", "audience-grid", "scatter-to-point",
                "decision-branch", "path-diagram", "noise-cut", "pause-breathe",
            )[index % 8]
        }
    }

    fun buildProjectFromScript(
        title: String,
        script: String,
        aspectRatio: String = "9:16",
        themeId: String = "obsidian-gold",
        visualsOnly: Boolean = false,
    ): JSONObject {
        val sentences = splitSentences(script)
        val scenesArr = JSONArray()
        sentences.forEachIndexed { i, sent ->
            val words = sent.split(Regex("\\s+")).filter { it.isNotBlank() }
            val kind = classifyKind(sent, i)
            val kw = pickKeywords(sent, 2)
            val dur = if (visualsOnly) 3.0 else (words.size / 2.5).coerceIn(2.4, 9.0)
            val name = kw.firstOrNull()?.replaceFirstChar { it.uppercase() } ?: "Scene ${i + 1}"
            val labels = JSONArray().apply {
                when (kind) {
                    "journey" -> { put("Start"); put(kw.firstOrNull() ?: "Goal") }
                    "decision-branch" -> { put("Decision"); put("Focus"); put("Noise") }
                    "signal-morph" -> { put("Noise"); put(kw.firstOrNull() ?: "Clarity") }
                    "path-diagram" -> { put("Step 1"); put("Step 2"); put("Step 3"); put("Result") }
                    "rambler-loop" -> { put("Detour"); put("The Point") }
                    "waveform-compare" -> { put("Before"); put("After") }
                    "pause-breathe" -> { put("Pause"); put("Breathe"); put("Notice"); put("Speak") }
                    else -> { put(kw.firstOrNull() ?: name) }
                }
            }
            val trans = listOf("cut", "fade", "slide", "zoom")[i % 4]
            scenesArr.put(JSONObject().apply {
                put("id", "sc-${i + 1}")
                put("kind", kind)
                put("name", name)
                put("kicker", "BEAT ${i + 1}")
                put("narration", sent)
                put("keywords", JSONArray(kw))
                put("durationSec", dur)
                put("transition", trans)
                put("energy", 0.62)
                put("labels", labels)
                put("seed", abs(sent.hashCode() % 997) + 1)
                put("draw", JSONArray())
            })
        }
        val words2 = title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val mid = (words2.size + 1) / 2
        val line1 = if (words2.isEmpty()) "Your Story" else words2.take(mid).joinToString(" ")
        val line2 = if (words2.size <= 1) "Starts Here." else words2.drop(mid).joinToString(" ")
        return JSONObject().apply {
            put("format", "lumen-project")
            put("version", 1)
            put("name", title.trim().ifEmpty { "New Animation" })
            put("aspectRatio", aspectRatio)
            put("themeId", themeId)
            put("titleLine1", line1)
            put("titleLine2", line2)
            put("footerLabel", "LUMEN STUDIO")
            put("style", JSONObject().apply {
                put("energy", 0.62)
                put("particleDensity", 0.5)
                put("glowIntensity", 0.72)
                put("grain", 0.3)
                put("vignette", 0.55)
                put("toggles", JSONObject().apply {
                    put("grid", true); put("particles", true); put("captions", true)
                    put("footer", true); put("title", true); put("karaoke", true)
                })
            })
            put("scenes", scenesArr)
        }
    }

    fun newBlankProject(name: String, aspectRatio: String = "9:16", themeId: String = "obsidian-gold"): JSONObject {
        val scenesArr = JSONArray().put(JSONObject().apply {
            put("id", "sc-1")
            put("kind", "draw")
            put("name", "Opening scene")
            put("kicker", "01")
            put("narration", "")
            put("keywords", JSONArray())
            put("durationSec", 3.5)
            put("transition", "fade")
            put("seed", 7)
            put("draw", JSONArray().put(JSONObject().apply {
                put("type", "circle"); put("x", 0.5); put("y", 0.48); put("r", 0.16)
                put("stroke", "#f6c453"); put("strokeWidth", 0.012); put("glow", 0.8)
            }))
        })
        return JSONObject().apply {
            put("format", "lumen-project")
            put("version", 1)
            put("name", name.trim().ifEmpty { "Untitled Project" })
            put("aspectRatio", aspectRatio)
            put("themeId", themeId)
            put("titleLine1", name.trim().ifEmpty { "Untitled" })
            put("titleLine2", "Animation")
            put("footerLabel", "LUMEN STUDIO")
            put("style", JSONObject().apply {
                put("energy", 0.62); put("particleDensity", 0.5); put("glowIntensity", 0.72)
                put("grain", 0.3); put("vignette", 0.55)
                put("toggles", JSONObject().apply {
                    put("grid", true); put("particles", true); put("captions", true)
                    put("footer", true); put("title", true); put("karaoke", true)
                })
            })
            put("scenes", scenesArr)
        }
    }

    fun exampleMetaphorProject(): JSONObject = buildProjectFromScript(
        title = "Signal Over Noise",
        script = "Most people speak before they decide what matters. When you cut the noise, your message transforms into a clear signal. One focused idea beats ten scattered thoughts. Pause, breathe, and let the right word land.",
        aspectRatio = "9:16",
        themeId = "obsidian-gold",
    )

    fun aiSchemaPrompt(): String = """
Generate a valid JSON project for Lumen Studio (format: "lumen-project", version: 1).
Use ONLY visuals (no baked sync timestamps needed — we sync manually to audio inside Lumen Studio).
Available scene "kind" values:
- "draw" (custom vector layers: circle, rect, line, polyline, polygon, text, emitter, heart, ngon, ring, arc, bubble)
- "journey", "audience-grid", "decision-branch", "signal-morph", "scatter-to-point",
  "path-diagram", "rambler-loop", "noise-cut", "particle-metaphor", "waveform-compare", "pause-breathe"
Available "themeId": "obsidian-gold", "midnight-ice", "noir-coral", "charcoal-mint", "paper-band".
Return ONLY raw JSON:
{
  "format": "lumen-project",
  "version": 1,
  "name": "Project Title",
  "aspectRatio": "9:16",
  "themeId": "obsidian-gold",
  "titleLine1": "Hook line one",
  "titleLine2": "Hook line two.",
  "footerLabel": "LUMEN STUDIO",
  "scenes": [
    {
      "id": "sc-1",
      "kind": "signal-morph",
      "name": "Clarity",
      "kicker": "01",
      "narration": "Optional narration line matching this visual.",
      "keywords": ["clarity"],
      "transition": "fade",
      "labels": ["Noise", "Signal"],
      "draw": []
    }
  ]
}
""".trimIndent()
}
