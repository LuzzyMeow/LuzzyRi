package me.rerere.rikkahub.data.ai.dedup

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal data class RpDedupPairMetrics(
    val lexical: Float,
    val phrase: Float,
    val sentenceStructure: Float,
    val actionChain: Float,
    val paragraphStructure: Float,
    val longestFragment: Int,
    val consecutiveSentenceRun: Int,
    val consecutiveSentenceChars: Int,
    val longestCopiedSentence: Int,
    val exactParagraphStructure: Boolean,
    val structureRepeatCount: Int,
    val actionProgress: Boolean,
    val repeatedActionChain: List<String>,
    val repeatedParagraphSignature: String?,
    val completedInfoRepeat: Boolean,
    val completedInfoDetail: String?,
    val repeatedSentenceSnippet: String?,
) {
    fun componentScores(): RpDedupPairComponents = RpDedupPairComponents(
        lexical = lexical,
        phrase = phrase,
        sentenceStructure = sentenceStructure,
        actionChain = actionChain,
        paragraphStructure = paragraphStructure,
    )
}

internal data class RpDedupPairComponents(
    val lexical: Float,
    val phrase: Float,
    val sentenceStructure: Float,
    val actionChain: Float,
    val paragraphStructure: Float,
)

internal object RpDedupScoring {
    fun scorePair(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): RpDedupPairMetrics {
        val lexical = lexicalSimilarity(candidate, history)
        val phrase = phraseScore(candidate, history)
        val sentenceStructure = sentenceStructureScore(candidate, history)
        val action = actionChainScore(candidate, history)
        val paragraph = paragraphStructureScore(candidate, history)
        val (run, runChars, copiedLength, longestSentence, snippet) = sentenceCopyMetrics(candidate, history)
        val longestFragment = longestCommonFragment(candidate.comparison, history.comparison)
        val exactParagraphStructure = exactParagraphRepeat(candidate, history)
        val completed = completedInfoRepeat(candidate, history)
        val patternMatches = alignedPatternMatches(candidate, history)
        return RpDedupPairMetrics(
            lexical = lexical,
            phrase = phrase,
            sentenceStructure = sentenceStructure,
            actionChain = action.actionScore,
            paragraphStructure = paragraph,
            longestFragment = longestFragment,
            consecutiveSentenceRun = run,
            consecutiveSentenceChars = runChars,
            longestCopiedSentence = longestSentence,
            exactParagraphStructure = exactParagraphStructure,
            structureRepeatCount = patternMatches,
            actionProgress = action.progress,
            repeatedActionChain = action.repeatedChain,
            repeatedParagraphSignature = if (exactParagraphStructure) {
                candidate.paragraphFunctions.firstOrNull()
            } else {
                null
            },
            completedInfoRepeat = completed != null,
            completedInfoDetail = completed,
            repeatedSentenceSnippet = snippet,
        )
    }

    fun lexicalSimilarity(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Float {
        val a = HashMap<String, Float>()
        val b = HashMap<String, Float>()
        candidate.sentences.forEach { sentence ->
            RpDedupTextAnalysis.lexicalCounts(sentence).forEach { (key, value) ->
                a.merge(key, value, Float::plus)
            }
        }
        history.sentences.forEach { sentence ->
            RpDedupTextAnalysis.lexicalCounts(sentence).forEach { (key, value) ->
                b.merge(key, value, Float::plus)
            }
        }
        if (a.isEmpty() || b.isEmpty()) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for ((key, value) in a) {
            normA += value * value
            val other = b[key] ?: continue
            dot += value * other
        }
        for (value in b.values) normB += value * value
        if (normA <= 0f || normB <= 0f) return 0f
        return (dot / sqrt(normA * normB)).coerceIn(0f, 1f)
    }

    private fun phraseScore(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Float {
        val a = candidate.comparison
        val b = history.comparison
        if (a.isBlank() || b.isBlank()) return 0f
        val longest = longestCommonFragment(a, b)
        val fragmentRatio = longest.toFloat() / max(1, a.length)
        val dice = ngramDice(a, b, n = 4)
        val (_, _, copiedLength, _, _) = sentenceCopyMetrics(candidate, history)
        val copyRatio = copiedLength.toFloat() / max(1, a.length)
        return (0.55f * fragmentRatio + 0.30f * dice + 0.15f * copyRatio).coerceIn(0f, 1f)
    }

    private fun sentenceStructureScore(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Float {
        val funcA = candidate.sentenceFunctions
        val funcB = history.sentenceFunctions
        if (funcA.isEmpty() || funcB.isEmpty()) return 0f
        val funcLcs = funcA.longestCommonSubsequenceLength(funcB)
        val funcDice = 2f * funcLcs / (funcA.size + funcB.size)
        val patA = candidate.sentencePatterns
        val patB = history.sentencePatterns
        val patLcs = patA.longestCommonSubsequenceLength(patB)
        val patDice = 2f * patLcs / (patA.size + patB.size)
        val patternMulti = multisetDice(patA, patB)
        return (0.50f * funcDice + 0.25f * patDice + 0.25f * patternMulti).coerceIn(0f, 1f)
    }

    private data class ActionScore(
        val actionScore: Float,
        val progress: Boolean,
        val repeatedChain: List<String>,
    )

    private fun actionChainScore(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): ActionScore {
        val a = candidate.actionChain
        val b = history.actionChain
        if (a.isEmpty() || b.isEmpty()) return ActionScore(0f, false, emptyList())
        val lcs = a.longestCommonSubsequenceLength(b)
        if (lcs == 0) return ActionScore(0f, false, emptyList())
        val lcsDice = 2f * lcs / (a.size + b.size)
        val bigramDice = if (a.size >= 2 && b.size >= 2) {
            val ab = a.zipWithNext { x, y -> "$x>$y" }
            val bb = b.zipWithNext { x, y -> "$x>$y" }
            multisetDice(ab, bb)
        } else {
            lcsDice
        }
        val progress = containsSubsequence(a, b) && a.size > b.size
        var score = (0.70f * lcsDice + 0.30f * bigramDice).coerceIn(0f, 1f)
        if (progress) score *= 0.45f
        val repeated = if (lcs == a.size && a == b) a else bestCommonSubsequence(a, b)
        return ActionScore(score, progress, repeated)
    }

    private fun paragraphStructureScore(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Float {
        val a = candidate.paragraphFunctions
        val b = history.paragraphFunctions
        if (a.isEmpty() || b.isEmpty()) return 0f
        val lcs = a.longestCommonSubsequenceLength(b)
        val lcsDice = 2f * lcs / (a.size + b.size)
        val countRatio = min(a.size, b.size).toFloat() / max(a.size, b.size)
        val multiDice = multisetDice(a, b)
        return (0.55f * lcsDice + 0.25f * countRatio + 0.20f * multiDice).coerceIn(0f, 1f)
    }

    private fun exactParagraphRepeat(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Boolean {
        val candidateParagraphs = candidate.paragraphFunctions
        val historyParagraphs = history.paragraphFunctions
        if (candidateParagraphs.isEmpty() || historyParagraphs.isEmpty()) return false
        val functionSegments = candidateParagraphs.sumOf { it.split('>').size }
        if (functionSegments < 4 && candidate.paragraphs.size < 2) return false
        if (candidate.paragraphs.size < 2 && candidate.narrativeUnits < 60) return false
        return containsContiguous(candidateParagraphs, historyParagraphs)
    }

    private data class SentenceCopyMetrics(
        val consecutiveRun: Int,
        val consecutiveRunChars: Int,
        val copiedLength: Int,
        val longestSentence: Int,
        val snippet: String?,
    )

    private fun sentenceCopyMetrics(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): SentenceCopyMetrics {
        val a = candidate.sentences.filter { it.comparison.length >= 4 }
        val b = history.sentences.filter { it.comparison.length >= 4 }
        if (a.isEmpty() || b.isEmpty()) return SentenceCopyMetrics(0, 0, 0, 0, null)
        var bestRun = 0
        var bestRunChars = 0
        var longestSentence = 0
        var copiedLength = 0
        var bestSnippet: String? = null
        for (sentence in a) {
            if (b.any { it.comparison == sentence.comparison }) {
                copiedLength += sentence.comparison.length
                if (sentence.comparison.length > longestSentence) {
                    longestSentence = sentence.comparison.length
                    bestSnippet = sentence.raw
                }
            }
        }
        for (i in a.indices) {
            for (j in b.indices) {
                var run = 0
                while (i + run < a.size && j + run < b.size &&
                    a[i + run].comparison == b[j + run].comparison
                ) {
                    run += 1
                }
                if (run > 0) {
                    val runChars = (0 until run).sumOf { offset -> a[i + offset].comparison.length }
                    if (run > bestRun || (run == bestRun && runChars > bestRunChars)) {
                        bestRun = run
                        bestRunChars = runChars
                    }
                }
            }
        }
        return SentenceCopyMetrics(bestRun, bestRunChars, copiedLength, longestSentence, bestSnippet)
    }

    private fun alignedPatternMatches(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): Int {
        val a = candidate.sentenceFunctions
        val b = history.sentenceFunctions
        if (a.isEmpty() || b.isEmpty()) return 0
        val matched = BooleanArray(b.size)
        var count = 0
        for (item in a) {
            val index = b.indices.firstOrNull { !matched[it] && b[it] == item } ?: continue
            matched[index] = true
            count += 1
        }
        return count
    }

    private fun completedInfoRepeat(
        candidate: RpAnalyzedText,
        history: RpAnalyzedText,
    ): String? {
        val historyCompletionSentences = history.sentences.filter {
            RpDedupTextAnalysis.hasCompletionMarker(it.raw)
        }
        if (historyCompletionSentences.isEmpty()) return null
        val historyActions = history.actionChain.toSet()
        for (sentence in candidate.sentences) {
            if (sentence.kind == RpTextRegionKind.DIALOGUE) continue
            val explanatory = RpDedupTextAnalysis.hasExplanationCue(sentence.raw)
            val hasNewAction = sentence.actionVerbs.any { it !in historyActions }
            if (hasNewAction) continue
            for (previous in historyCompletionSentences) {
                val overlap = contentBigramOverlap(sentence.comparison, previous.comparison)
                val sameSentence = sentence.comparison == previous.comparison && sentence.comparison.length >= 6
                if ((explanatory && overlap >= 0.34f) || (overlap >= 0.72f && sameSentence)) {
                    return sentence.raw.take(80)
                }
            }
        }
        return null
    }

    private fun contentBigramOverlap(a: String, b: String): Float {
        if (a.length < 2 || b.length < 2) return 0f
        val aSet = a.windowed(2).toSet()
        val bSet = b.windowed(2).toSet()
        if (aSet.isEmpty() || bSet.isEmpty()) return 0f
        val intersection = aSet.count { it in bSet }
        return intersection.toFloat() / min(aSet.size, bSet.size)
    }

    fun longestCommonFragment(
        a: String,
        b: String,
    ): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val first = if (a.length > 8000) a.take(8000) else a
        val second = if (b.length > 8000) b.takeLast(8000) else b
        if (first == second) return first.length
        val k = 6
        if (min(first.length, second.length) < k) {
            return if (first.contains(second) || second.contains(first)) min(first.length, second.length) else 0
        }
        val index = HashMap<String, MutableList<Int>>()
        for (i in 0..second.length - k) {
            index.getOrPut(second.substring(i, i + k)) { ArrayList(1) } += i
        }
        var best = 0
        var i = 0
        while (i <= first.length - k) {
            val positions = index[first.substring(i, i + k)]
            if (positions.isNullOrEmpty()) {
                i += 1
                continue
            }
            for (position in positions) {
                var length = k
                while (i + length < first.length && position + length < second.length &&
                    first[i + length] == second[position + length]
                ) {
                    length += 1
                }
                if (length > best) best = length
            }
            i += 1
        }
        return best
    }

    fun ngramDice(
        a: String,
        b: String,
        n: Int,
    ): Float {
        if (n <= 0 || a.length < n || b.length < n) return 0f
        val aGrams = a.windowed(n).toSet()
        val bGrams = b.windowed(n).toSet()
        if (aGrams.isEmpty() || bGrams.isEmpty()) return 0f
        val intersection = aGrams.count { it in bGrams }
        return (2f * intersection / (aGrams.size + bGrams.size)).coerceIn(0f, 1f)
    }

    fun multisetDice(
        a: List<String>,
        b: List<String>,
    ): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val countsA = a.groupingBy { it }.eachCount()
        val countsB = b.groupingBy { it }.eachCount()
        var intersection = 0
        for ((key, value) in countsA) {
            intersection += min(value, countsB[key] ?: 0)
        }
        return (2f * intersection / (a.size + b.size)).coerceIn(0f, 1f)
    }

    private fun containsContiguous(
        needle: List<String>,
        haystack: List<String>,
    ): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        for (start in 0..haystack.size - needle.size) {
            var matched = true
            for (offset in needle.indices) {
                if (needle[offset] != haystack[start + offset]) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    private fun containsSubsequence(
        full: List<String>,
        part: List<String>,
    ): Boolean {
        if (part.isEmpty() || part.size > full.size) return false
        var index = 0
        for (item in full) {
            if (item == part[index]) {
                index += 1
                if (index == part.size) return true
            }
        }
        return false
    }

    private fun bestCommonSubsequence(
        a: List<String>,
        b: List<String>,
    ): List<String> {
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) {
            for (j in b.indices.reversed()) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else max(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val result = mutableListOf<String>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> {
                    result += a[i]
                    i += 1
                    j += 1
                }

                dp[i + 1][j] >= dp[i][j + 1] -> i += 1
                else -> j += 1
            }
        }
        return result
    }
}
