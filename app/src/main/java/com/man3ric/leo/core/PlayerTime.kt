package com.man3ric.leo.core

/**
 * Formats a playback position for the Leo player overlay.
 *
 * Pure so it can be unit-tested without a device: `0:07`, `12:34`,
 * `1:02:03`. Negative and unset values collapse to `0:00` — a live stream
 * has no meaningful position to show.
 */
object PlayerTime {

    fun format(ms: Long): String {
        if (ms <= 0) return "0:00"
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    /**
     * How far one hold-seek tick jumps, given how long the key has been
     * held: gentle 10s taps at first, then bigger skips the longer the
     * button stays down — holding LEFT/RIGHT for a few seconds crosses
     * minutes of film, like a TV fast-forward.
     */
    fun holdStepMillis(heldMs: Long): Long = when {
        heldMs < 1_500L -> 10_000L
        heldMs < 3_000L -> 20_000L
        heldMs < 5_000L -> 40_000L
        else -> 60_000L
    }
}
