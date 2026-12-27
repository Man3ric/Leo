package com.man3ric.leo.core

/**
 * Keeps one URL from being submitted twice in quick succession.
 *
 * A TV's on-screen keyboard is inconsistent about ENTER: some remotes send
 * it as a key event, some as an editor action, and some send both. If the
 * browser obeys both, the page reloads under the user's finger and the
 * video starts from the beginning again.
 *
 * The guard remembers the last submission and how long ago it happened. The
 * same target inside the window is refused; a different target, or the same
 * target later, is allowed.
 *
 * This is plain logic with no Android in it, so it is unit-tested rather
 * than being trusted on a sofa.
 */
class SubmitGuard(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {

    private var lastTarget: String? = null
    private var lastAt: Long = 0L

    /**
     * @param target the normalized URL or search that is about to be loaded
     * @param now a monotonic clock reading, in milliseconds
     * @return true when the submission should go ahead
     */
    fun shouldSubmit(target: String, now: Long): Boolean {
        if (target.isBlank()) return false
        if (target == lastTarget && now - lastAt < windowMillis) return false
        lastTarget = target
        lastAt = now
        return true
    }

    /** Forgets the last submission, so the same target is allowed again. */
    fun reset() {
        lastTarget = null
        lastAt = 0L
    }

    companion object {
        /**
         * Long enough to swallow a double ENTER, short enough that a user
         * who deliberately re-enters the same address is not ignored.
         */
        const val DEFAULT_WINDOW_MILLIS = 1000L
    }
}
