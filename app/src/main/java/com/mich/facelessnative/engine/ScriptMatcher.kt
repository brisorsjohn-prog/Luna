package com.mich.facelessnative.engine

import kotlin.math.ln

/**
 * Offline script-to-visual matching engine.
 * Compares narration sentences against JSON scene metadata (name, kicker, narration, keywords, text layers)
 * and produces ranked, explainable suggestions. Suggestions always require user approval.
 */
object ScriptMatcher {
    private val stopWords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "your", "have", "will", "into",
        "when", "what", "where", "which", "while", "were", "been", "being", "about", "after",
        "before", "over", "under", "again", "then", "than", "there", "their", "they", "them",
        "just", "only", "very", "also", "some", "more", "most", "such", "like", "here", "does",
        "didn", "don", "won", "can", "could", "would", "should", "was", "are", "is", "it", "in",
        "on", "at", "to", "of", "by", "as", "an", "or", "if", "no", "not", "but", "so", "up", "out",
    )

    private val nonWord = Regex("[^a-z0-9]+")

    fun normalizeTerms(text: String): List<String> =
        text.lowercase()
            .split(nonWord)
            .filter { it.length >= 3 && it !in stopWords }
            .map(::stem)

    /** Lightweight suffix normalization so "memories" / "memory" and "running" / "run" relate cleanly. */
    private fun stem(word: String): String = when {
        word.length > 5 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 4 && word.endsWith("es") -> word.dropLast(2)
        word.length > 4 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun sceneTerms(scene: Scene): Pair<Set<String>, Set<String>> {
        val primary = buildList {
            add(scene.name)
            add(scene.kicker)
            addAll(scene.keywords)
            scene.layers.forEach { if (it.text.isNotBlank()) add(it.text) }
        }.flatMap(::normalizeTerms).toSet()
        val secondary = normalizeTerms(scene.narration).toSet()
        return primary to secondary
    }

    /** Generates one best suggestion per sentence with score in [0.0, 1.0] and matched keywords. */
    fun suggest(sentences: List<SentenceSegment>, scenes: List<Scene>): List<MatchSuggestion> {
        if (sentences.isEmpty() || scenes.isEmpty()) return emptyList()
        val sceneFeatures = scenes.map(::sceneTerms)

        // Document frequency across scenes for TF-IDF weighting of rare meaningful words.
        val df = HashMap<String, Int>()
        sceneFeatures.forEach { (p, s) ->
            (p + s).forEach { term -> df[term] = (df[term] ?: 0) + 1 }
        }
        val totalDocs = scenes.size.toDouble()
        fun idf(term: String) = ln(1.0 + totalDocs / (1.0 + (df[term] ?: 0)))

        return sentences.mapIndexed { sIdx, seg ->
            val sentRaw = seg.text.lowercase().split(nonWord).filter { it.length >= 3 && it !in stopWords }
            val sentTerms = sentRaw.map(::stem)
            val sentPos = if (sentences.size <= 1) 0.0 else sIdx.toDouble() / (sentences.size - 1)

            var bestIdx = 0
            var bestScore = -1.0
            var bestMatched: List<String> = emptyList()

            scenes.forEachIndexed { scIdx, _ ->
                val (primary, secondary) = sceneFeatures[scIdx]
                var rawScore = 0.0
                val matched = LinkedHashSet<String>()
                sentTerms.forEachIndexed { i, term ->
                    val display = sentRaw[i]
                    if (term in primary) {
                        rawScore += 2.2 * idf(term)
                        matched.add(display)
                    } else if (term in secondary) {
                        rawScore += 1.3 * idf(term)
                        matched.add(display)
                    }
                }
                val denom = maxOf(1.0, sentTerms.sumOf { idf(it) } * 1.4)
                val semantic = (rawScore / denom).coerceIn(0.0, 1.0)
                // Gentle documentary-order tie-breaker when no strong keyword dominates.
                val scPos = if (scenes.size <= 1) 0.0 else scIdx.toDouble() / (scenes.size - 1)
                val orderBonus = (1.0 - kotlin.math.abs(sentPos - scPos)).coerceIn(0.0, 1.0) * 0.22
                val combined = (semantic * 0.82 + orderBonus).coerceIn(0.0, 1.0)
                if (combined > bestScore) {
                    bestScore = combined
                    bestIdx = scIdx
                    bestMatched = matched.take(4)
                }
            }

            MatchSuggestion(
                sentenceIndex = seg.index,
                sentenceText = seg.text,
                sentenceStart = seg.start,
                sentenceEnd = seg.end,
                suggestedSceneIndex = bestIdx,
                suggestedSceneName = scenes[bestIdx].name,
                score = bestScore.coerceIn(0.0, 1.0),
                matchedTerms = bestMatched,
                approved = bestScore >= 0.18,
            )
        }
    }
}
