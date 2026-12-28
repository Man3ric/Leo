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
}
