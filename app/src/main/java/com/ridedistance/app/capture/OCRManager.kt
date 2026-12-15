package com.ridedistance.app.capture

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.ridedistance.app.data.model.OcrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

object OCRManager {
    private val pickupLabels = listOf(
        "pickup", "pick up", "pick-up", "from", "source", "origin",
        "پک اپ", "پکاپ", "آغاز", "مقام"
    )
    private val dropoffLabels = listOf(
        "dropoff", "drop off", "drop-off", "destination", "towards", "drop", "to", "end",
        "ڈراپ", "ڈراپ آف", "منزل", "اختتام"
    )
    private val placeHints = listOf(
        "gulberg", "dha ", "defence", "model town", "johar town", "wapda town",
        "faisal town", "samanabad", "township", "bahria", "askari", "cavalry",
        "cantt", "mall road", "liberty", "jail road", "ferozepur", "multan road",
        "society", "housing", "phase", "block", "sector", "boulevard",
        "road", "street", "lane", "market", "colony", "chowk", "square", "park",
        "lahore", "karachi", "islamabad", "rawalpindi", "faisalabad", "multan",
        "peshawar", "quetta", "hyderabad", "sialkot", "gujranwala"
    )
    private val ambiguousShortLabels = setOf("from", "to", "drop", "end")
    private val labelWords = setOf(
        "pickup", "pick up", "pick-up", "from", "source", "origin",
        "dropoff", "drop off", "drop-off", "destination", "towards", "drop", "to", "end",
        "address", "location", "point",
        "پک اپ", "پکاپ", "آغاز", "مقام", "ڈراپ", "ڈراپ آف", "منزل", "اختتام"
    )
    private val inlineRouteRegex = Regex(
        "^\\s*(?:from|pick[\\s-]*up)\\s*[:\\-]?\\s*(.+?)\\s+(?:to|towards|→)\\s+(.+?)\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val uiNoiseRegex = Regex(
        "^(?:rs\\.?|pkr)\\s*\\d+.*|^\\d+(?:\\.\\d+)?\\s*(?:km|m|min|mins|minute|minutes|★|\\*).*|^(?:accept|decline|reject|cancel|skip|offer|cash|wallet|bike|moto|ride)\\b.*$",
        RegexOption.IGNORE_CASE
    )

    suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val visionImage = InputImage.fromBitmap(bitmap, 0)
            val recognized = recognizer.process(visionImage).await()
            val lines = recognized.textBlocks
                .flatMap { it.lines }
                .sortedWith(
                    compareBy<com.google.mlkit.vision.text.Text.Line>(
                        { it.boundingBox?.top ?: Int.MAX_VALUE },
                        { it.boundingBox?.left ?: Int.MAX_VALUE }
                    )
                )
                .map { it.text.replace('\u00A0', ' ').trim() }
                .filter { it.isNotEmpty() }

            parseRecognizedLines(lines)
        } finally {
            recognizer.close()
        }
    }

    internal fun parseRecognizedLines(rawLines: List<String>): OcrResult {
        val lines = rawLines
            .map { it.replace('\u00A0', ' ').trim() }
            .filter { it.isNotEmpty() }

        val taggedPickup = mutableListOf<ScoredCandidate>()
        val taggedDropoff = mutableListOf<ScoredCandidate>()
        val generic = mutableListOf<ScoredCandidate>()

        lines.forEachIndexed { index, line ->
            // "From Liberty Market to DHA Phase 5" on one line. Handle this
            // explicitly instead of relaxing the short "to" label rule.
            val inlinePair = inlineRouteRegex.find(line)
            if (inlinePair != null) {
                val fromValue = stripConnector(inlinePair.groupValues[1].trim().trim(':', '-', '=', ','))
                val toValue = stripConnector(inlinePair.groupValues[2].trim().trim(':', '-', '=', ','))
                if (isMeaningfulValue(fromValue)) {
                    taggedPickup.add(ScoredCandidate(fromValue, score(fromValue)))
                }
                if (isMeaningfulValue(toValue)) {
                    taggedDropoff.add(ScoredCandidate(toValue, score(toValue)))
                }
                return@forEachIndexed
            }

            val lower = line.lowercase(Locale.US)
            val pickupMatch = findLabel(lower, pickupLabels)
            val dropoffMatch = findLabel(lower, dropoffLabels)

            val pickupValue = if (pickupMatch != null) {
                valueAfterLabel(line, pickupMatch, dropoffMatch, lines, index)
            } else {
                null
            }
            val dropoffValue = if (dropoffMatch != null) {
                valueAfterLabel(line, dropoffMatch, pickupMatch, lines, index)
            } else {
                null
            }

            if (pickupValue != null) {
                taggedPickup.add(ScoredCandidate(pickupValue, score(pickupValue)))
            }
            if (dropoffValue != null) {
                taggedDropoff.add(ScoredCandidate(dropoffValue, score(dropoffValue)))
            }
            if (pickupMatch == null && dropoffMatch == null && !uiNoiseRegex.matches(line)) {
                val candidateScore = score(line)
                if (candidateScore >= 2 && line.length >= 5) {
                    generic.add(ScoredCandidate(line, candidateScore))
                }
            }
        }

        val allCandidates = (taggedPickup + taggedDropoff + generic)
            .filter { it.text.length in 5..160 }
            .distinctBy { normalize(it.text) }
            .sortedByDescending { it.score }
            .take(10)
            .map { it.text }

        val bestPickup = taggedPickup.sortedByDescending { it.score }.firstOrNull()?.text
        val bestDropoff = taggedDropoff.sortedByDescending { it.score }.firstOrNull()?.text
        val note = when {
            bestPickup == null && bestDropoff == null ->
                "Location not detected. Please select manually."
            bestPickup == null -> "Pickup not detected. Confirm the text below or select manually."
            bestDropoff == null -> "Drop-off not detected. Confirm the text below or select manually."
            else -> "Check the detected addresses before calculating."
        }

        return OcrResult(
            allText = lines.distinctBy { normalize(it) }.take(60),
            candidates = allCandidates,
            pickupGuess = bestPickup,
            dropoffGuess = bestDropoff,
            confidenceNote = note
        )
    }

    private fun valueAfterLabel(
        originalLine: String,
        match: LabelMatch,
        otherMatch: LabelMatch?,
        lines: List<String>,
        index: Int
    ): String? {
        val cutAt = if (otherMatch != null && otherMatch.start > match.end) otherMatch.start else originalLine.length
        val after = originalLine.substring(match.end, cutAt)
            .trim()
            .trimStart(':', '-', '=', ',', '→')
            .trim()
        val cleanedAfter = stripConnector(after)
        if (isMeaningfulValue(cleanedAfter)) return cleanedAfter

        val nextRaw = lines.getOrNull(index + 1)?.trim() ?: return null
        val next = stripConnector(nextRaw)
        if (!isMeaningfulValue(next)) return null
        val nextLower = nextRaw.lowercase(Locale.US)
        if (findLabel(nextLower, pickupLabels) != null || findLabel(nextLower, dropoffLabels) != null) {
            return null
        }
        return next
    }

    private fun stripConnector(value: String): String =
        value.replaceFirst(
            Regex("^(from|to|at|towards|point|location)\\b[\\s:,\\-]*", RegexOption.IGNORE_CASE),
            ""
        ).trim()

    private fun findLabel(lower: String, labels: List<String>): LabelMatch? {
        var best: LabelMatch? = null
        // Prefer the longest label at the earliest position, so "drop-off"
        // wins over "drop" and "pick up" wins over "pick".
        for (label in labels.sortedByDescending { it.length }) {
            var from = 0
            while (true) {
                val start = lower.indexOf(label, from)
                if (start < 0) break
                val end = start + label.length
                if (isWordBounded(lower, start, end) && isUsablePosition(lower, label, start, end)) {
                    val current = best
                    if (current == null || start < current.start ||
                        (start == current.start && label.length > current.label.length)
                    ) {
                        best = LabelMatch(label, start, end)
                    }
                    break
                }
                from = start + 1
            }
        }
        return best
    }

    private fun isWordBounded(text: String, start: Int, end: Int): Boolean {
        val before = text.getOrNull(start - 1)
        val after = text.getOrNull(end)
        return (before == null || !before.isLetterOrDigit()) &&
            (after == null || !after.isLetterOrDigit())
    }

    private fun isUsablePosition(lower: String, label: String, start: Int, end: Int): Boolean {
        if (label !in ambiguousShortLabels) return true
        // "to" and "from" are only labels when they start the line or are
        // followed by punctuation. This prevents "Town", "Garden" and
        // ordinary sentences from being treated as ride labels.
        if (start == 0) return true
        return when (lower.getOrNull(end)) {
            ':', '-', '=', '→', '»' -> true
            else -> false
        }
    }

    private fun isMeaningfulValue(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.length < 4) return false
        if (trimmed.none { it.isLetter() }) return false
        val normalized = normalize(trimmed)
        if (normalized in labelWords) return false
        return true
    }

    private fun score(text: String): Int {
        val lower = text.lowercase(Locale.US)
        var points = 0
        if (placeHints.any { lower.contains(it) }) points += 2
        if (lower.contains(Regex("\\b\\d{1,4}[a-z]?\\b"))) points += 1
        if (lower.contains(Regex("\\b(block|phase|sector|lane|road|street|society|town|city|chowk)\\b"))) points += 1
        if (text.length in 8..120) points += 1
        return points
    }

    private fun normalize(text: String) = text.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

    private data class ScoredCandidate(val text: String, val score: Int)
    private data class LabelMatch(val label: String, val start: Int, val end: Int)
}
