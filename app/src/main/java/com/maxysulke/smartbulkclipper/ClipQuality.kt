package com.maxysulke.smartbulkclipper

data class ClipBatchWarnings(val duplicateLines: List<Int> = emptyList(), val overlappingPairs: List<Pair<Int, Int>> = emptyList(), val invalidTimestampLines: List<Int> = emptyList()) {
    val messages: List<String> get() = buildList {
        if (duplicateLines.isNotEmpty()) add("Duplicate clip lines: ${duplicateLines.joinToString()}. Review repeated ranges.")
        if (overlappingPairs.isNotEmpty()) add("Overlapping clips: " + overlappingPairs.joinToString { "lines ${it.first} & ${it.second}" } + ". These clips share source time.")
        if (invalidTimestampLines.isNotEmpty()) add("Invalid timestamp order on lines: ${invalidTimestampLines.joinToString()}. End must be after start.")
    }
}
data class SkippedClip(val lineNumber: Int, val reason: String)
data class ClipValidationResult(val accepted: List<ClipSpec>, val skipped: List<SkippedClip>)
internal fun applyTrimBuffer(startSeconds: Long, endSeconds: Long, preRollSeconds: Int, postRollSeconds: Int): Pair<Long, Long> {
    require(preRollSeconds in 0..2 && postRollSeconds in 0..2)
    if (endSeconds <= startSeconds) return startSeconds.coerceAtLeast(0L) to endSeconds
    return (startSeconds - preRollSeconds).coerceAtLeast(0L) to (endSeconds + postRollSeconds)
}
internal fun analyzeClipBatch(clips: List<ClipSpec>): ClipBatchWarnings {
    val duplicates = clips.groupBy { listOf(it.videoId, it.startSeconds, it.endSeconds, it.audio) }
        .values.filter { it.size > 1 }.flatten().map { it.lineNumber }.distinct().sorted()
    val overlaps = mutableListOf<Pair<Int, Int>>()
    clips.groupBy { it.videoId }.values.forEach { group ->
        for (i in group.indices) for (j in i + 1 until group.size) {
            val a = group[i]; val b = group[j]
            if (a.startSeconds < b.endSeconds && b.startSeconds < a.endSeconds)
                overlaps += minOf(a.lineNumber, b.lineNumber) to maxOf(a.lineNumber, b.lineNumber)
        }
    }
    val invalid = clips.filter { it.endSeconds <= it.startSeconds }.map { it.lineNumber }.distinct().sorted()
    return ClipBatchWarnings(duplicates, overlaps.distinct().sortedWith(compareBy({ it.first }, { it.second })), invalid)
}
internal fun validateClipsAgainstDuration(clips: List<ClipSpec>, durationMillisByVideoId: Map<String, Long>): ClipValidationResult {
    val accepted = mutableListOf<ClipSpec>()
    val skipped = mutableListOf<SkippedClip>()
    clips.forEach { clip ->
        val duration = durationMillisByVideoId[clip.videoId]
        val reason = when {
            clip.endSeconds <= clip.startSeconds -> "invalid timestamp ordering (end must be after start)"
            duration == null || duration <= 0L -> "source duration could not be read"
            clip.startSeconds * 1000L >= duration -> "start is beyond source duration"
            clip.endSeconds * 1000L > duration -> "end exceeds source duration"
            else -> null
        }
        if (reason == null) accepted += clip else skipped += SkippedClip(clip.lineNumber, reason)
    }
    return ClipValidationResult(accepted, skipped)
}
internal fun previewUriOrNull(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }
