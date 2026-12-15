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
    // The bundled ML Kit model is Latin-script only, so labels are
    // English/Roman-Urdu. Urdu-script screens cannot be read by this
    // recognizer and fall back to manual selection; do not add Urdu-script
    // labels here, they can never match.
    private val pickupLabels = listOf(
        "pickup", "pick up", "pick-up", "from", "source", "origin"
    )
    private val dropoffLabels = listOf(
        "dropoff", "drop off", "drop-off", "destination", "towards", "drop", "to", "end"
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
        "address", "location", "point"
    )
    private val inlineRouteRegex = Regex(
        "^\\s*(?:from|pick[\\s-]*up)\\s*[:\\-]?\\s*(.+?)\\s+(?:to|towards|→)\\s+(.+?)\\s*$",
        RegexOption.IGNORE_CASE
    )
    // Arrow-only route line with no labels: "Liberty Market -> DHA Phase 5".
    private val arrowRouteRegex = Regex("^\\s*(.+?)\\s*(?:->|→|=>)\\s*(.+?)\\s*$")
    // Labels that are also ordinary English words: only a label when
    // followed by punctuation, so "End of road ahead" / "Drop your pin"
    // never fire. ("from"/"to" at line start are route conventions and
    // stay usable without punctuation; see isUsablePosition.)
    private val punctuationRequiredLabels = setOf("drop", "end")
    // Fare / ETA / distance-duration lines are never place names:
    // "PKR 450", "Rs. 300", "5 km away", "ETA 4 min", "Total fare 450".
    private val fareEtaRegexes = listOf(
        Regex(
            "\\b(?:pkr|rs\\.?)\\s*\\d|\\d+\\s*(?:pkr|rs\\.?)\\b|\\b(?:fare|eta)\\b",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            "\\b\\d+(?:\\.\\d+)?\\s*(?:km|kilomet(?:er|re)s?|mins?|minutes?|hrs?|hours?)\\b",
            RegexOption.IGNORE_CASE
        ),
        Regex("\\b(?:arriving|reaching)\\s+in\\b", RegexOption.IGNORE_CASE)
    )

    /**
     * Takes ownership of [bitmap]: the caller must not recycle or reuse it.
     * The bitmap is recycled and the recognizer closed from the ML Kit
     * task's completion listener, so cleanup is gated on the task actually
     * finishing — never on coroutine cancellation, which can fire while
     * ML Kit is still reading the bitmap (use-after-recycle).
     */
    suspend fun recognize(bitmap: Bitmap): OcrResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val task = try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
        } catch (e: Exception) {
            // No task was created, so nothing else will clean up.
            try {
                recognizer.close()
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
            throw e
        }
        task.addOnCompleteListener {
            try {
                recognizer.close()
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
        // If this coroutine is cancelled, await() throws but the listener
        // above still runs when ML Kit finishes, so cleanup stays safe.
        val recognized = task.await()
        // Reading order top-to-bottom (then left-to-right), not ML Kit
        // block order, so "next line" heuristics see the visual layout.
        // No distinct(): a repeated line can be a real second address,
        // and candidate de-duplication happens later by normalized text.
        val lines = recognized.textBlocks
            .flatMap { block -> block.lines }
            .sortedWith(
                compareBy(
                    { it.boundingBox?.top ?: Int.MAX_VALUE },
                    { it.boundingBox?.left ?: Int.MAX_VALUE }
                )
            )
            .map { it.text.replace('\u00A0', ' ').trim() }
            .filter { it.isNotEmpty() }
        parseLines(lines)
    }

    /**
     * Pure text parser shared by OCR capture and accessibility
     * auto-detect: given visible lines in reading order, guess the
     * pickup / drop-off addresses. Labelled pairs ("Pickup: ...",
     * "From ... to ...", arrow lines) are preferred; when no labels
     * exist, the first two place-like lines in reading order are the
     * fallback guess and [OcrResult.labelledPair] is false so callers
     * that act without user confirmation can demand extra evidence
     * (e.g. a fare on screen) before trusting the pair.
     */
    fun parseLines(rawLines: List<String>): OcrResult {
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

            // Arrow-only route line: "Liberty Market -> DHA Phase 5".
            // Both sides must look like places (not a bare label such
            // as "Pickup -> ...", which the label path below handles,
            // and not fare/ETA text) before splitting on the arrow.
            val arrowPair = arrowRouteRegex.find(line)
            if (arrowPair != null) {
                val left = stripConnector(
                    arrowPair.groupValues[1].trim().trim(':', '-', '=', ',')
                )
                val right = stripConnector(
                    arrowPair.groupValues[2].trim().trim(':', '-', '=', ',')
                )
                if (isMeaningfulValue(left) && isMeaningfulValue(right) &&
                    !right.contains("->") && !right.contains('→') &&
                    score(left) + score(right) >= 3
                ) {
                    taggedPickup.add(ScoredCandidate(left, score(left)))
                    taggedDropoff.add(ScoredCandidate(right, score(right)))
                    return@forEachIndexed
                }
                // Not a plausible route line: fall through to labels.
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
            if (pickupMatch == null && dropoffMatch == null) {
                val candidateScore = score(line)
                if (candidateScore >= 2 && line.length >= 5 && !isFareOrEtaLike(line)) {
                    generic.add(ScoredCandidate(line, candidateScore, index))
                }
            }
        }

        val allCandidates = (taggedPickup + taggedDropoff + generic)
            .filter { it.text.length in 5..160 }
            .distinctBy { normalize(it.text) }
            .sortedByDescending { it.score }
            .take(10)
            .map { it.text }

        // The same text must never be both pickup and drop-off: pick
        // the highest-scoring pair whose normalized texts differ, so
        // the chosen pickup is excluded from drop-off candidates and
        // vice versa (whichever side has the better alternative wins).
        val sortedPickup = taggedPickup.sortedByDescending { it.score }
        val sortedDropoff = taggedDropoff.sortedByDescending { it.score }
        var bestPickup: String? = null
        var bestDropoff: String? = null
        var bestPairScore = Int.MIN_VALUE
        for (pickup in sortedPickup) {
            for (dropoff in sortedDropoff) {
                if (normalize(pickup.text) == normalize(dropoff.text)) continue
                val pairScore = pickup.score + dropoff.score
                if (pairScore > bestPairScore) {
                    bestPairScore = pairScore
                    bestPickup = pickup.text
                    bestDropoff = dropoff.text
                }
            }
        }
        var labelledPair = bestPickup != null && bestDropoff != null
        if (bestPickup == null && bestDropoff == null) {
            // No differing labelled pair exists (one side empty, or both
            // sides only contain the same text): keep at most one side.
            bestPickup = sortedPickup.firstOrNull()?.text
            if (bestPickup == null) {
                bestDropoff = sortedDropoff.firstOrNull()?.text
            }
        }
        if (bestPickup == null || bestDropoff == null) {
            // Unlabelled fallback (ride screens often show two bare
            // addresses with icons instead of "Pickup:"/"Drop-off:"
            // labels): the first two distinct place-like lines in
            // reading order are pickup then drop-off. Only fills a
            // completely missing pair — a single labelled side is kept
            // as-is rather than guessing its partner. labelledPair
            // stays false so auto-detect can require extra evidence.
            if (bestPickup == null && bestDropoff == null) {
                val ordered = generic
                    .filter { it.text.length in 5..160 }
                    .distinctBy { normalize(it.text) }
                    .sortedBy { it.order }
                if (ordered.size >= 2) {
                    bestPickup = ordered[0].text
                    bestDropoff = ordered[1].text
                }
            }
        }
        if (bestPickup == null || bestDropoff == null) labelledPair = false
        val note = when {
            bestPickup == null && bestDropoff == null ->
                "Location not detected. Please select manually."
            bestPickup == null -> "Pickup not detected. Confirm the text below or select manually."
            bestDropoff == null -> "Drop-off not detected. Confirm the text below or select manually."
            else -> "Check the detected addresses before calculating."
        }

        return OcrResult(
            allText = lines.take(60),
            candidates = allCandidates,
            pickupGuess = bestPickup,
            dropoffGuess = bestDropoff,
            confidenceNote = note,
            labelledPair = labelledPair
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
            .trimStart(':', '-', '=', ',', '→', '>', '»')
            .trim()
        val cleanedAfter = stripConnector(after)
        if (isMeaningfulValue(cleanedAfter)) return cleanedAfter

        val nextRaw = lines.getOrNull(index + 1)?.trim() ?: return null
        val next = stripConnector(nextRaw)
        if (!isMeaningfulValue(next)) return null
        // A bare label line gives no evidence the following line is its
        // value, so require the next line to look like a place on its
        // own (place hint / number / length) and never accept fare or
        // ETA lines ("PKR 450", "5 km", "ETA 4 min") as an address.
        if (isFareOrEtaLike(next) || score(next) < 2) return null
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
        // A label is only a label at the start of the line or when
        // followed by punctuation (colon/dash/...). This stops ordinary
        // sentences over-firing, e.g. "Your destination is 5 km away"
        // (destination mid-line, followed by a space) is not a label.
        val followedByPunctuation = when (lower.drop(end).trimStart().firstOrNull()) {
            ':', '-', '=', '→', '»' -> true
            else -> false
        }
        if (followedByPunctuation) return true
        // "drop"/"end" are ordinary words ("End of road ahead"): without
        // punctuation they are never labels, even at line start.
        if (label in punctuationRequiredLabels) return false
        if (label in ambiguousShortLabels) {
            // "from"/"to" only as route phrasing at the very start.
            return start == 0
        }
        // Other labels ("pickup", "destination", ...) at line start,
        // allowing leading bullets/symbols such as "• Pickup ...".
        return lower.substring(0, start).none { it.isLetterOrDigit() }
    }

    private fun isFareOrEtaLike(value: String): Boolean =
        fareEtaRegexes.any { it.containsMatchIn(value) }

    private fun isMeaningfulValue(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.length < 4) return false
        if (trimmed.none { it.isLetter() }) return false
        if (isFareOrEtaLike(trimmed)) return false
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

    private data class ScoredCandidate(val text: String, val score: Int, val order: Int = 0)
    private data class LabelMatch(val label: String, val start: Int, val end: Int)
}
