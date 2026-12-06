package com.cardlab.android

// https://yoto.dev/reference/card-content-schema/
// https://support.yotoplay.com/en_gb/how-much-audio-fits-on-a-make-your-own-card-r1ssdFimfl
// Use decimal MB conservatively; measure prepared and transcoded audio, not raw source size.
internal const val MYO_TITLE_MAX = 140
internal const val MYO_TRACK_MAX = 100
internal const val MYO_TRACK_SECONDS = 3600L
internal const val MYO_TOTAL_SECONDS = 18000L
internal const val MYO_TRACK_BYTES = 100_000_000L
internal const val MYO_TOTAL_BYTES = 500_000_000L

enum class MyoLimit(val message: String) {
    TITLE("Yoto playlist names must contain 1–140 characters."),
    EMPTY("Approve at least one recording."),
    TRACK_COUNT("A Yoto MYO playlist can contain at most 100 tracks."),
    TRACK_DURATION("A recording exceeds Yoto’s 60-minute track limit."),
    TRACK_SIZE("A recording exceeds Yoto’s 100 MB track limit."),
    TOTAL_DURATION("This playlist exceeds Yoto’s five-hour total audio limit."),
    TOTAL_SIZE("This playlist exceeds Yoto’s 500 MB total audio limit.")
}

internal class MyoLimitFailure(val limit: MyoLimit) : IllegalArgumentException(limit.message)

internal fun myoShapeIssue(title: String, count: Int, allowEmpty: Boolean = false): MyoLimit? = when {
    title.isBlank() || title.length > MYO_TITLE_MAX -> MyoLimit.TITLE
    count > MYO_TRACK_MAX -> MyoLimit.TRACK_COUNT
    count <= 0 && !allowEmpty -> MyoLimit.EMPTY
    else -> null
}

internal fun requireMyoShape(title: String, count: Int) {
    myoShapeIssue(title, count)?.let { throw MyoLimitFailure(it) }
}

internal fun requireMyoReadyAudio(audio: List<YotoTranscodedAudio>) {
    // Count each occurrence, even when identical audio uploads were deduplicated.
    if (audio.any { it.duration > MYO_TRACK_SECONDS }) throw MyoLimitFailure(MyoLimit.TRACK_DURATION)
    if (audio.any { it.bytes > MYO_TRACK_BYTES }) throw MyoLimitFailure(MyoLimit.TRACK_SIZE)
    if (audio.sumOf { it.duration } > MYO_TOTAL_SECONDS) throw MyoLimitFailure(MyoLimit.TOTAL_DURATION)
    if (audio.sumOf { it.bytes } > MYO_TOTAL_BYTES) throw MyoLimitFailure(MyoLimit.TOTAL_SIZE)
}
