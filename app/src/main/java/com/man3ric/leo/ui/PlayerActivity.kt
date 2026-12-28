package com.man3ric.leo.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.man3ric.leo.R
import com.man3ric.leo.core.PlayerTime
import com.man3ric.leo.core.leoPrefs

/**
 * The Leo player: Leo's own fullscreen player, handed a stream the page
 * was playing (see BrowserHost's handoff).
 *
 * Built for the remote only: any key brings the controls up, LEFT/RIGHT
 * seek, UP/DOWN change the volume, OK pauses, and the controls tuck
 * themselves away after a few seconds — the exact behaviours the site's
 * own player (designed for a mouse) could not offer. BACK or MENU leaves
 * and returns to the page, which resumes the film where Leo's left off.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var ended = false

    /** True once a no-audio stream has been handed back to the site player. */
    private var bailedOut = false

    /** The stream we were handed, kept so a failed source can reload fresh. */
    private var streamUrl: String = ""

    /** HTTP factory for [streamUrl]; reloaded sources reuse it. */
    private var httpFactory: DefaultHttpDataSource.Factory? = null

    /** True once a READY state actually showed an audio track. */
    private var hadAudioTrack = false

    /** True once the one-time "does this stream have audio" check began. */
    private var initialAudioCheckDone = false

    /** Source-reload recoveries used since the last stretch of clean playback. */
    private var recoveryAttempts = 0

    /** Clean-playback grace that resets [recoveryAttempts]. */
    private val resetRecoveryRunnable = Runnable { recoveryAttempts = 0 }

    /** One-time recheck of the audio audit, in case tracks settled late. */
    private val initialAudioRecheckRunnable = Runnable { recheckAudioAtStart() }

    /** Whether playback was running when the activity was last paused. */
    private var wasPlaying = false

    /** Direction of an in-progress hold-seek (+1 right, -1 left, 0 none). */
    private var holdSeekDirection = 0
    private var holdSeekStartedAtMs = 0L

    /**
     * Where repeated seeks have aimed, while the player's reported
     * position lags behind during buffering. -1 = follow the player.
     */
    private var seekVirtualMs = -1L

    /** Drives accelerating seeks while LEFT/RIGHT is held down. */
    private val holdSeekRunnable = object : Runnable {
        override fun run() {
            val direction = holdSeekDirection
            if (direction == 0) return
            val heldMs = SystemClock.elapsedRealtime() - holdSeekStartedAtMs
            seekStep(direction * PlayerTime.holdStepMillis(heldMs))
            handler.postDelayed(this, HOLD_SEEK_TICK_MILLIS)
        }
    }

    private lateinit var controls: View
    private lateinit var centerLabel: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var currentLabel: TextView
    private lateinit var durationLabel: TextView
    private lateinit var playerView: PlayerView

    private val handler = Handler(Looper.getMainLooper())

    private val hideControlsRunnable = Runnable { hideControls() }

    /** Keeps the seek bar and time labels honest while playing. */
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, TICK_MILLIS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        controls = findViewById(R.id.player_controls)
        centerLabel = findViewById(R.id.player_center_label)
        seekBar = findViewById(R.id.player_seek)
        currentLabel = findViewById(R.id.player_current)
        durationLabel = findViewById(R.id.player_duration)

        playerView = findViewById<PlayerView>(R.id.player_surface)
        // Default matches the site's player: fit, with black bars when
        // the film's shape differs from the screen's. The Settings
        // toggle stretches to fill instead.
        playerView.resizeMode = if (leoPrefs().stretchVideo) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }

        buildPlayer()
        pokeControls()
        handler.post(tickRunnable)
    }

    private fun buildPlayer() {
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isBlank()) {
            finish()
            return
        }

        streamUrl = url

        val headers = intentHeaders()
        try {
            val cookies = CookieManager.getInstance().getCookie(url)
            if (!cookies.isNullOrBlank() && !headers.containsKey("Cookie")) {
                headers["Cookie"] = cookies
            }
        } catch (t: Throwable) {
            // Cookies are a nice-to-have; the stream may not need them.
        }
        val userAgent = headers.remove("User-Agent") ?: FALLBACK_USER_AGENT

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(HashMap(headers))
            .setAllowCrossProtocolRedirects(true)
        this.httpFactory = httpFactory

        val exo = ExoPlayer.Builder(this).build()
        exo.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            ended = false
                            seekVirtualMs = -1L
                            pokeControls()
                            ensureAudioTrack()
                            // A stretch of clean playback earns a fresh
                            // recovery budget for the next failure.
                            handler.removeCallbacks(resetRecoveryRunnable)
                            handler.postDelayed(
                                resetRecoveryRunnable,
                                RECOVERY_RESET_MILLIS,
                            )
                        }

                        Player.STATE_ENDED -> {
                            ended = true
                            seekVirtualMs = -1L
                            pokeControls(getString(R.string.player_glyph_play))
                        }

                        else -> Unit
                    }
                    updateProgress()
                }

                override fun onPlayerError(error: PlaybackException) {
                    seekVirtualMs = -1L
                    try {
                        leoPrefs().recordFailure(
                            "Leo player error: ${error.message ?: error.errorCodeName}",
                        )
                    } catch (t: Throwable) {
                        // Diagnostics are best-effort.
                    }
                    // The site player survives errors like this by
                    // re-fetching its stream; do the same (bounded)
                    // instead of quitting on the first one.
                    recoverFromError("player error: ${error.errorCodeName}")
                }
            },
        )
        exo.setMediaSource(buildSource(MediaItem.fromUri(url), url, httpFactory))
        val startMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
        if (startMs > 0) exo.seekTo(startMs)
        player = exo
        // Take the audio stage properly — media usage, with audio focus
        // handled — rather than sharing output with whatever media
        // session the paused page left registered.
        exo.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        exo.prepare()
        exo.playWhenReady = true
        // Attach PlayerView only AFTER prepare(). This reproduces the
        // exact ordering of the one build that ever produced sound on
        // this TV (0.3.0: prepare first, surface bound afterwards);
        // every build that bound a surface first played silent video.
        // PlayerView (surface_view) then binds its surface and applies
        // the aspect-ratio fit.
        playerView.player = exo
    }

    /** HLS/DASH/progressive, picked by the stream's own extension. */
    private fun buildSource(
        item: MediaItem,
        url: String,
        httpFactory: DefaultHttpDataSource.Factory,
    ): MediaSource {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".mpd") -> DashMediaSource.Factory(httpFactory).createMediaSource(item)
            path.endsWith(".m3u8") -> HlsMediaSource.Factory(httpFactory).createMediaSource(item)
            else -> ProgressiveMediaSource.Factory(httpFactory).createMediaSource(item)
        }
    }

    /**
     * Runs when playback is ready. Records what the player actually
     * selected (Diagnostics, "Last failure") — the ground truth when
     * this player ever misbehaves — and makes two guarantees:
     *
     * 1. If no audio track is selected but the stream has one, select
     *    it explicitly. The default selector can leave audio
     *    unselected, silently, when it cannot prove decoder support.
     * 2. If the stream we were handed has no audio track at all,
     *    return to the site's player instead of playing silent video.
     *    That verdict is one-time-only, at the first READY (with a
     *    short recheck): audio that vanishes later is a dying audio
     *    URL, and reloading the source — see [recoverFromError] — is
     *    the cure, not quitting.
     */
    private fun ensureAudioTrack() {
        val exo = player ?: return
        try {
            val groups = exo.currentTracks.groups
            val audioGroup = groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }
            val videoGroup = groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
            val streamTail = streamUrl.takeLast(70)
            leoPrefs().recordFailure(
                "Leo player ready: audio ${describeGroup(audioGroup)} · " +
                    "video ${describeGroup(videoGroup)} · $streamTail",
            )
            if (audioGroup != null) {
                hadAudioTrack = true
                if (!audioGroup.isSelected) selectAudioTrack(audioGroup)
                return
            }
            // No audio track in the current track list.
            when {
                hadAudioTrack -> {
                    // It was here and vanished mid-film (an expired
                    // audio-rendition URL is the usual suspect): reload
                    // the source at this position to fetch fresh
                    // playlist URLs instead of quitting on the spot.
                    pokeControls(getString(R.string.player_recovering))
                    recoverFromError("audio track vanished")
                }

                !initialAudioCheckDone -> {
                    // First READY of this stream: the track list may
                    // still be settling, so give it one short recheck
                    // before deciding this stream has no sound at all.
                    initialAudioCheckDone = true
                    handler.postDelayed(
                        initialAudioRecheckRunnable,
                        INITIAL_AUDIO_RECHECK_MILLIS,
                    )
                }

                else -> Unit // The recheck owns the no-audio verdict.
            }
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
    }

    /** The one short-delay verdict on a stream that showed no audio at first READY. */
    private fun recheckAudioAtStart() {
        val exo = player ?: return
        if (bailedOut) return
        try {
            val audioGroup = exo.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_AUDIO }
            if (audioGroup != null) {
                hadAudioTrack = true
                if (!audioGroup.isSelected) selectAudioTrack(audioGroup)
            } else if (!hadAudioTrack) {
                pokeControls(getString(R.string.player_no_audio))
                exitWithFailure()
            }
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
    }

    /** Forces the given audio track on; the default selector can leave it off. */
    private fun selectAudioTrack(audioGroup: Tracks.Group) {
        val exo = player ?: return
        try {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(audioGroup.mediaTrackGroup, 0))
                .build()
        } catch (t: Throwable) {
            // Selection is best-effort; a later READY retries.
        }
    }

    /** Where playback has got to, safe to hand back to the browser. */
    private fun currentPositionSafe(): Long {
        val exo = player ?: return 0L
        val pos = if (seekVirtualMs >= 0) seekVirtualMs else exo.currentPosition
        return if (pos < 0) 0L else pos
    }

    /**
     * Reloads the stream at the current position — a fresh manifest
     * fetch, like the site player's own error recovery — up to
     * [MAX_RECOVERY_ATTEMPTS] times in a row (a stretch of clean
     * playback resets the count). Only when reloading keeps failing
     * does the film go back to the site's player, at this position.
     */
    private fun recoverFromError(reason: String) {
        player ?: return
        if (bailedOut) return
        val factory = httpFactory
        if (streamUrl.isBlank() || factory == null) {
            pokeControls(getString(R.string.player_error))
            exitWithFailure()
            return
        }
        if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            pokeControls(getString(R.string.player_error))
            exitWithFailure()
            return
        }
        recoveryAttempts++
        val positionMs = currentPositionSafe()
        seekVirtualMs = -1L
        try {
            leoPrefs().recordFailure(
                "Leo player recovering ($recoveryAttempts/$MAX_RECOVERY_ATTEMPTS) " +
                    "after $reason at ${positionMs}ms",
            )
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
        pokeControls(getString(R.string.player_recovering))
        val delayMs = RECOVERY_BASE_DELAY_MILLIS shl (recoveryAttempts - 1)
        handler.postDelayed({
            val p = player ?: return@postDelayed
            if (bailedOut) return@postDelayed
            try {
                p.setMediaSource(
                    buildSource(MediaItem.fromUri(streamUrl), streamUrl, factory),
                )
                if (positionMs > 0) p.seekTo(positionMs)
                p.prepare()
                p.playWhenReady = true
            } catch (t: Throwable) {
                pokeControls(getString(R.string.player_error))
                exitWithFailure()
            }
        }, delayMs)
    }

    /**
     * Hands the screen back to the site's player after a failure (no
     * audio track in the stream, or a player error). The result tells
     * the browser this was a failure, not a user exit, so it latches
     * the film and will not grab it again — the site's player plays
     * with sound, and being yanked back here every minute was worse
     * than either player alone.
     */
    private fun exitWithFailure() {
        if (bailedOut) return
        bailedOut = true
        // Hand the position back too, so the site's player resumes the
        // film where Leo's gave up instead of restarting it.
        setResult(
            RESULT_FAILED,
            Intent().putExtra(EXTRA_POSITION_MS, currentPositionSafe()),
        )
        handler.postDelayed({ finish() }, FAILURE_EXIT_MILLIS)
    }

    /** One-line track summary for Diagnostics, e.g. "selected (video/avc)". */
    private fun describeGroup(group: Tracks.Group?): String {
        if (group == null) return "none in stream"
        val codec = group.mediaTrackGroup.getFormat(0).sampleMimeType ?: "unknown codec"
        return if (group.isSelected) "selected ($codec)" else "not selected ($codec)"
    }

    private fun intentHeaders(): MutableMap<String, String> {
        val keys = intent.getStringArrayExtra(EXTRA_HEADER_KEYS) ?: return mutableMapOf()
        val values = intent.getStringArrayExtra(EXTRA_HEADER_VALUES) ?: return mutableMapOf()
        val out = mutableMapOf<String, String>()
        for (i in keys.indices) {
            if (i < values.size) out[keys[i]] = values[i]
        }
        return out
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val exo = player
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> {
                // Tell the browser where the film had got to, so its
                // player picks up there rather than from the start.
                setResult(
                    RESULT_OK,
                    Intent().putExtra(EXTRA_POSITION_MS, currentPositionSafe()),
                )
                finish()
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            -> {
                if (exo != null) {
                    if (ended) {
                        ended = false
                        exo.seekTo(0)
                        exo.play()
                    } else if (exo.playWhenReady) {
                        exo.pause()
                    } else {
                        exo.play()
                    }
                    pokeControls(
                        getString(
                            if (exo.playWhenReady) R.string.player_glyph_play
                            else R.string.player_glyph_pause,
                        ),
                    )
                }
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                exo?.play()
                pokeControls(getString(R.string.player_glyph_play))
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> {
                exo?.pause()
                pokeControls(getString(R.string.player_glyph_pause))
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                startHoldSeek(-1, event.repeatCount == 0)
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                startHoldSeek(1, event.repeatCount == 0)
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                changeVolume(1)
                return true
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                changeVolume(-1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * LEFT/RIGHT handling. The first press seeks the base step at once;
     * while the key stays held, [holdSeekRunnable] keeps seeking with an
     * escalating step (see [PlayerTime.holdStepMillis]) so holding the
     * button for a few seconds skips minutes, like a TV fast-forward.
     */
    private fun startHoldSeek(direction: Int, isInitialPress: Boolean) {
        holdSeekDirection = direction
        if (!isInitialPress) return
        holdSeekStartedAtMs = SystemClock.elapsedRealtime()
        seekVirtualMs = -1L
        seekStep(direction * PlayerTime.holdStepMillis(0))
        handler.removeCallbacks(holdSeekRunnable)
        handler.postDelayed(holdSeekRunnable, HOLD_SEEK_START_MILLIS)
    }

    private fun stopHoldSeek() {
        holdSeekDirection = 0
        handler.removeCallbacks(holdSeekRunnable)
    }

    /**
     * Seeks by [deltaMs] from where the last seek aimed (the reported
     * position lags while buffering, which would otherwise make held
     * seeks chase their tails), and guarantees playback continues: a
     * seek that lands on a frozen frame with no sound is exactly the bug
     * this replaces. The end clamp stops 1s short so a forward seek can
     * never park the player on its final frame in the ENDED state.
     */
    private fun seekStep(deltaMs: Long) {
        val exo = player ?: return
        val duration = exo.duration
        val base = if (seekVirtualMs >= 0) seekVirtualMs else exo.currentPosition
        var target = base + deltaMs
        if (target < 0) target = 0
        if (duration != C.TIME_UNSET && duration > 0) {
            val maxTarget = maxOf(0L, duration - SEEK_END_GUARD_MILLIS)
            if (target > maxTarget) target = maxTarget
        }
        seekVirtualMs = target
        exo.seekTo(target)
        exo.play()
        pokeControls()
        updateProgress()
    }

    private fun changeVolume(steps: Int) {
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                0,
            )
            val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            pokeControls(getString(R.string.player_volume, volume))
        } catch (t: Throwable) {
            // No volume control is better than a crash.
        }
    }

    /** Shows the controls (and an optional centre flash), then starts the tuck-away timer. */
    private fun pokeControls(centerText: String? = null) {
        controls.visibility = View.VISIBLE
        if (centerText != null) {
            centerLabel.text = centerText
            centerLabel.visibility = View.VISIBLE
        } else {
            centerLabel.visibility = View.GONE
        }
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, CONTROLS_VISIBLE_MILLIS)
    }

    private fun hideControls() {
        // Paused or ended players keep their controls: there is nothing
        // playing to watch, and the user is deciding what to do next.
        val exo = player
        if (ended || (exo != null && !exo.playWhenReady)) return
        controls.visibility = View.GONE
        centerLabel.visibility = View.GONE
    }

    private fun updateProgress() {
        val exo = player ?: return
        val duration = exo.duration
        if (duration != C.TIME_UNSET && duration > 0) {
            seekBar.max = duration.toInt()
            durationLabel.text = PlayerTime.format(duration)
        }
        // While hold-seeking, show where the seeks are aiming: the
        // player's own position lags until each seek lands.
        val position = if (seekVirtualMs >= 0) seekVirtualMs else exo.currentPosition
        seekBar.progress = position.toInt()
        currentLabel.text = PlayerTime.format(position)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            stopHoldSeek()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        if (wasPlaying && !ended) {
            try {
                player?.play()
            } catch (t: Throwable) {
                // Staying paused is safe; OK resumes.
            }
        }
        wasPlaying = false
    }

    override fun onPause() {
        stopHoldSeek()
        wasPlaying = player?.playWhenReady == true
        try {
            player?.pause()
        } catch (t: Throwable) {
            // Releasing in onDestroy is what matters.
        }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            if (::playerView.isInitialized) playerView.player = null
        } catch (t: Throwable) {
            // Detaching is courtesy; releasing below is what matters.
        }
        try {
            player?.release()
        } catch (t: Throwable) {
            // A player that will not die quietly is not fatal.
        }
        player = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    /** Hides the system bars. The film is the whole screen. */
    private fun applyImmersive() {
        try {
            val controller = window.decorView.windowInsetsController ?: return
            controller.hide(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars(),
            )
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (t: Throwable) {
            // Cosmetic on any device that refuses it.
        }
    }

    companion object {
        /** Result code: playback failed; the browser must not re-grab this film. */
        const val RESULT_FAILED = 1001

        const val EXTRA_URL = "url"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_HEADER_KEYS = "header_keys"
        const val EXTRA_HEADER_VALUES = "header_values"

        private const val FAILURE_EXIT_MILLIS = 1_800L
        private const val MAX_RECOVERY_ATTEMPTS = 3
        private const val RECOVERY_BASE_DELAY_MILLIS = 1_000L
        private const val RECOVERY_RESET_MILLIS = 20_000L
        private const val INITIAL_AUDIO_RECHECK_MILLIS = 2_500L
        private const val CONTROLS_VISIBLE_MILLIS = 3_000L
        private const val TICK_MILLIS = 250L
        private const val HOLD_SEEK_START_MILLIS = 600L
        private const val HOLD_SEEK_TICK_MILLIS = 300L
        private const val SEEK_END_GUARD_MILLIS = 1_000L
        private const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    }
}
