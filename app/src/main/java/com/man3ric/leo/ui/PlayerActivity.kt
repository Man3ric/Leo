package com.man3ric.leo.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.media3.common.MimeTypes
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
import com.man3ric.leo.core.LanguageHint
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

    /** Handoff headers for [streamUrl] (UA/cookie re-derived per load). */
    private var streamHeaders: MutableMap<String, String> = mutableMapOf()

    /** Audio language the site's player chose (hint from sniffed URLs). */
    private var audioLanguageHint: String = ""

    /** Subtitle candidates from the browser (parallel lists). */
    private var subtitleUrls: List<String> = emptyList()
    private var subtitleLanguages: List<String> = emptyList()
    private var subtitleLabels: List<String> = emptyList()

    /** Index into the candidates the browser prefers (-1 = none). */
    private var preferredSubtitleIndexHint = -1

    /** Language of the preferred candidate (for in-band mirroring). */
    private var subtitleLanguageHint: String = ""

    /** -2 auto (mirror site), -1 off, >= 0 explicit subtitle track. */
    private var subsMode = SUBS_OFF

    /** True once the user has cycled subtitles with INFO this session. */
    private var subsTouched = false

    /** True when the page offered a next episode at handoff. */
    private var hasNextEpisode = false

    /** True once the up-next pill showed near the credits. */
    private var upNextAnnounced = false

    /** True once a READY state actually showed an audio track. */
    private var hadAudioTrack = false

    /** True once the one-time "does this stream have audio" check began. */
    private var initialAudioCheckDone = false

    /**
     * Recovery ladder rung: 0 = none, 1 = seek-nudge in progress,
     * 2 = source reload in progress. Advanced by the watchdog when a
     * rung makes no progress; reset after clean playback.
     */
    private var recoveryRung = 0

    /** True while the seek-nudge's brief pause awaits its auto-play. */
    private var recoveryPausePending = false

    /** Clean-playback grace that resets the recovery ladder. */
    private val resetRecoveryRunnable = Runnable { recoveryRung = 0 }

    /** Plays again after the seek-nudge's brief pause (the manual fix, automated). */
    private val playAfterPauseRunnable = Runnable {
        if (recoveryPausePending) {
            recoveryPausePending = false
            try {
                player?.play()
            } catch (t: Throwable) {
                // Staying paused is safe; OK resumes.
            }
        }
    }

    /** Escalates the recovery ladder if a rung makes no real progress. */
    private val recoveryWatchdogRunnable = Runnable {
        if (bailedOut || recoveryRung == 0) return@Runnable
        val exo = player ?: return@Runnable
        if (!exo.playWhenReady) return@Runnable // User paused: leave it alone.
        val hasAudio = exo.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
        if (!(exo.isPlaying && hasAudio)) {
            advanceRecovery("no progress")
        }
    }

    /** One-time recheck of the audio audit, in case tracks settled late. */
    private val initialAudioRecheckRunnable = Runnable { recheckAudioAtStart() }

    /**
     * Catches a handoff that never reaches READY (stale stream, stuck
     * seek): feeds the recovery ladder instead of sitting on a black
     * screen forever. Cancelled by the first READY.
     */
    private val startupWatchdogRunnable = Runnable {
        if (bailedOut) return@Runnable
        val exo = player ?: return@Runnable
        if (exo.playWhenReady && exo.playbackState != Player.STATE_READY) {
            triggerRecovery("startup stall", seekNudgeFirst = false)
        }
    }

    /** Auto-advance to the next episode after the up-next grace. */
    private val upNextRunnable = Runnable {
        if (!bailedOut) {
            setResult(
                RESULT_NEXT_EPISODE,
                Intent().putExtra(EXTRA_POSITION_MS, currentPositionSafe()),
            )
            finish()
        }
    }

    /** Shows "Up next" near the credits (~97%), like the site does. */
    private val creditsTickerRunnable = object : Runnable {
        override fun run() {
            val exo = player
            if (bailedOut || ended || exo == null) return
            try {
                val duration = exo.duration
                val position = exo.currentPosition
                if (duration > 0 && position > 0) {
                    val ratio = position.toDouble() / duration.toDouble()
                    if (ratio >= 0.97 && !upNextAnnounced) {
                        upNextAnnounced = true
                        pokeControls(getString(R.string.player_up_next))
                    } else if (ratio < 0.9) {
                        upNextAnnounced = false
                    }
                }
            } catch (t: Throwable) {
                // Best-effort.
            }
            handler.postDelayed(this, CREDITS_TICK_MILLIS)
        }
    }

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
        streamHeaders = HashMap(intentHeaders())
        audioLanguageHint = intent.getStringExtra(EXTRA_AUDIO_LANGUAGE).orEmpty()
        subtitleUrls = intent.getStringArrayExtra(EXTRA_SUBTITLE_URLS)?.toList().orEmpty()
        subtitleLanguages =
            intent.getStringArrayExtra(EXTRA_SUBTITLE_LANGUAGES)?.toList().orEmpty()
        subtitleLabels = intent.getStringArrayExtra(EXTRA_SUBTITLE_LABELS)?.toList().orEmpty()
        preferredSubtitleIndexHint = intent.getIntExtra(EXTRA_SUBTITLE_PREFERRED, -1)
        subtitleLanguageHint = subtitleLanguages.getOrNull(preferredSubtitleIndexHint).orEmpty()
        // Auto (mirror the site) is the default; the mode application
        // decides whether a matching track exists to show.
        subsMode = SUBS_AUTO
        hasNextEpisode = intent.getBooleanExtra(EXTRA_HAS_NEXT, false)

        val httpFactory = buildHttpFactory()

        val exo = ExoPlayer.Builder(this).build()
        exo.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            ended = false
                            upNextAnnounced = false
                            seekVirtualMs = -1L
                            handler.removeCallbacks(startupWatchdogRunnable)
                            pokeControls()
                            ensureAudioTrack()
                            applySubtitleMode(announce = false)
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
                            if (hasNextEpisode && !bailedOut) {
                                pokeControls(getString(R.string.player_up_next))
                                handler.removeCallbacks(upNextRunnable)
                                handler.postDelayed(upNextRunnable, UP_NEXT_DELAY_MILLIS)
                            } else {
                                pokeControls(getString(R.string.player_glyph_play))
                            }
                        }

                        else -> Unit
                    }
                    updateProgress()
                }

                override fun onTracksChanged(tracks: Tracks) {
                    // External subtitle tracks can land after READY;
                    // in auto mode keep the mirrored pick selected.
                    if (!subsTouched && subsMode == SUBS_AUTO) {
                        applySubtitleMode(announce = false)
                    }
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
                    // Errors enter the recovery ladder at the reload
                    // rung (a seek alone cannot revive an errored
                    // player); the watchdog escalates from there.
                    triggerRecovery(
                        "player error: ${error.errorCodeName}",
                        seekNudgeFirst = false,
                    )
                }
            },
        )
        exo.setMediaSource(buildSource(buildMediaItem(url), url, httpFactory))
        val startMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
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
        // Seek AFTER prepare (standard order): seeking an unprepared
        // player to a mid-film position could leave this TV staring at
        // a black screen, notably on the retry takeover.
        if (startMs > 0) exo.seekTo(startMs)
        exo.playWhenReady = true
        // Attach PlayerView only AFTER prepare(). This reproduces the
        // exact ordering of the one build that ever produced sound on
        // this TV (0.3.0: prepare first, surface bound afterwards);
        // every build that bound a surface first played silent video.
        // PlayerView (surface_view) then binds its surface and applies
        // the aspect-ratio fit.
        playerView.player = exo
        handler.postDelayed(startupWatchdogRunnable, STARTUP_WATCHDOG_MILLIS)
        if (hasNextEpisode) handler.postDelayed(creditsTickerRunnable, CREDITS_TICK_MILLIS)
    }

    /** The stream as a MediaItem, with every handed subtitle attached. */
    private fun buildMediaItem(url: String): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
        val configs = subtitleUrls.mapIndexedNotNull { index, subUrl ->
            if (subUrl.isBlank()) {
                null
            } else {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                    .setMimeType(subtitleMimeType(subUrl))
                    .setLanguage(subtitleLanguages.getOrNull(index).orEmpty())
                    .setLabel(subtitleLabels.getOrNull(index).orEmpty())
                    .build()
            }
        }
        if (configs.isNotEmpty()) builder.setSubtitleConfigurations(configs)
        return builder.build()
    }

    private fun subtitleMimeType(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            // Media3 1.5.1 has no TEXT_SRT constant; the SRT decoder
            // registers under this literal mime type.
            path.endsWith(".srt") -> "application/x-subrip"
            path.endsWith(".ass") || path.endsWith(".ssa") -> "text/x-ssa"
            path.endsWith(".ttml") || path.endsWith(".dfxp") -> "application/ttml+xml"
            else -> MimeTypes.TEXT_VTT
        }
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
            val textGroup = groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT }
            val streamTail = streamUrl.takeLast(70)
            leoPrefs().recordFailure(
                "Leo player ready: audio ${describeGroup(audioGroup)} · " +
                    "video ${describeGroup(videoGroup)} · " +
                    "subs ${describeGroup(textGroup)} " +
                    "cand=${subtitleUrls.count { it.isNotBlank() }} " +
                    "pref=$preferredSubtitleIndexHint · $streamTail",
            )
            if (audioGroup != null) {
                hadAudioTrack = true
                // The site's chosen language wins over the player's
                // default: same film, same language as the site's.
                val hintIndex = audioLanguageTrackIndex(audioGroup)
                when {
                    hintIndex != null -> selectAudioTrack(audioGroup, hintIndex)
                    !audioGroup.isSelected -> selectAudioTrack(audioGroup, 0)
                    else -> Unit
                }
                return
            }
            // No audio track in the current track list.
            when {
                hadAudioTrack -> {
                    // It was here and vanished mid-film (an expired
                    // audio-rendition URL is the usual suspect): run
                    // the recovery ladder instead of quitting on the spot.
                    triggerRecovery("audio track vanished", seekNudgeFirst = true)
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

    /** Index of the audio track matching the site's language hint, if any. */
    private fun audioLanguageTrackIndex(audioGroup: Tracks.Group): Int? {
        val hint = audioLanguageHint.takeIf { it.isNotBlank() } ?: return null
        for (i in 0 until audioGroup.length) {
            val fmt = audioGroup.mediaTrackGroup.getFormat(i)
            if (LanguageHint.matches(fmt.language, fmt.label, hint)) return i
        }
        return null
    }

    /** Index of the preferred subtitle track (hint, then device language). */
    private fun preferredSubtitleIndex(group: Tracks.Group): Int? {
        val deviceLang = java.util.Locale.getDefault().language.lowercase()
        val wanted = listOf(subtitleLanguageHint, deviceLang, audioLanguageHint)
            .map { it.lowercase() }.filter { it.isNotBlank() }.distinct()
        for (code in wanted) {
            for (i in 0 until group.length) {
                val fmt = group.mediaTrackGroup.getFormat(i)
                if (LanguageHint.matches(fmt.language, fmt.label, code)) return i
            }
        }
        // With handed-over candidates, showing the first beats none;
        // for a purely in-band stream with no language match, leave
        // the selector default alone (no forced subtitles).
        return if (subtitleUrls.any { it.isNotBlank() } && group.length > 0) 0 else null
    }

    /** Applies the subtitle mode; [announce] flashes the result (INFO key). */
    private fun applySubtitleMode(announce: Boolean) {
        val exo = player ?: return
        if (subsMode == SUBS_OFF && !subsTouched) return
        try {
            val group = exo.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_TEXT }
            val params = exo.trackSelectionParameters.buildUpon()
            when {
                subsMode == SUBS_OFF -> {
                    if (group != null) {
                        params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    }
                }

                subsMode >= 0 -> {
                    params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    if (group != null && group.length > 0) {
                        params.setOverrideForType(
                            TrackSelectionOverride(
                                group.mediaTrackGroup,
                                subsMode.coerceAtMost(group.length - 1),
                            ),
                        )
                    }
                }

                else -> {
                    if (group != null && group.length > 0) {
                        val index = preferredSubtitleIndex(group)
                        if (index != null) {
                            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            params.setOverrideForType(
                                TrackSelectionOverride(group.mediaTrackGroup, index),
                            )
                        }
                    }
                }
            }
            exo.trackSelectionParameters = params.build()
            if (announce) pokeControls(subtitleFlashText(group))
        } catch (t: Throwable) {
            // Subtitles are best-effort.
        }
    }

    private fun subtitleFlashText(group: Tracks.Group?): String {
        if (subsMode == SUBS_OFF || group == null || group.length == 0) {
            return getString(R.string.player_subs_off)
        }
        val index = when {
            subsMode >= 0 -> subsMode.coerceAtMost(group.length - 1)
            else -> preferredSubtitleIndex(group) ?: 0
        }
        val fmt = group.mediaTrackGroup.getFormat(index)
        val name = fmt.label?.takeIf { it.isNotBlank() }
            ?: fmt.language?.takeIf { it.isNotBlank() }
            ?: "track ${index + 1}"
        return getString(R.string.player_subs_on, name)
    }

    /** INFO: cycle subtitles auto -> each track -> off. */
    private fun cycleSubtitles() {
        val exo = player ?: return
        subsTouched = true
        val group = exo.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_TEXT }
        if (group == null || group.length == 0) {
            if (subtitleUrls.none { it.isNotBlank() }) {
                pokeControls(getString(R.string.player_subs_none))
                return
            }
            // Tracks are still loading (or the type was disabled):
            // toggle the mode anyway; the next READY/tracks change
            // applies it.
            subsMode = if (subsMode == SUBS_OFF) 0 else SUBS_OFF
            if (subsMode == SUBS_OFF) {
                pokeControls(getString(R.string.player_subs_off))
            } else {
                val at = preferredSubtitleIndexHint.coerceAtLeast(0)
                val label = subtitleLabels.getOrNull(at)?.takeIf { it.isNotBlank() }
                    ?: subtitleLanguages.getOrNull(at)?.takeIf { it.isNotBlank() }
                    ?: "track 1"
                pokeControls(getString(R.string.player_subs_on, label))
            }
            applySubtitleMode(announce = false)
            return
        }
        val current = when {
            subsMode == SUBS_AUTO -> preferredSubtitleIndex(group) ?: -1
            subsMode < 0 -> -1
            else -> subsMode
        }
        subsMode = if (current >= group.length - 1) SUBS_OFF else current + 1
        applySubtitleMode(announce = true)
    }

    /** Forces the given audio track on; the default selector can leave it off. */
    private fun selectAudioTrack(audioGroup: Tracks.Group, index: Int = 0) {
        val exo = player ?: return
        try {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(audioGroup.mediaTrackGroup, index))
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
     * Recovery ladder, entered when playback breaks mid-film. Rung 1
     * mimics the manual fix that works on this TV — seek a little way
     * forward, pause a moment, play again — on the existing source.
     * Rung 2 reloads the source (fresh factory and cookie, prepare,
     * then seek). A watchdog escalates when a rung makes no progress,
     * and the last rung hands the film back to the site's player, so
     * recovery can never sit frozen on "Recovering…" forever.
     */
    private fun triggerRecovery(reason: String, seekNudgeFirst: Boolean) {
        if (bailedOut) return
        when {
            recoveryRung == 0 -> {
                pokeControls(getString(R.string.player_recovering))
                recordRecoveryFailure(reason)
                if (seekNudgeFirst) {
                    recoveryRung = 1
                    seekNudgeRecovery()
                } else {
                    recoveryRung = 2
                    reloadRecovery()
                }
                scheduleWatchdog()
            }

            !seekNudgeFirst -> advanceRecovery(reason)

            else -> scheduleWatchdog()
        }
    }

    private fun advanceRecovery(reason: String) {
        if (bailedOut || recoveryRung == 0) return
        if (recoveryRung == 1) {
            recoveryRung = 2
            pokeControls(getString(R.string.player_recovering))
            recordRecoveryFailure(reason)
            reloadRecovery()
            scheduleWatchdog()
        } else {
            pokeControls(getString(R.string.player_error))
            exitWithFailure()
        }
    }

    private fun recordRecoveryFailure(reason: String) {
        try {
            leoPrefs().recordFailure(
                "Leo player recovering after $reason at ${currentPositionSafe()}ms",
            )
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
    }

    private fun scheduleWatchdog() {
        handler.removeCallbacks(recoveryWatchdogRunnable)
        handler.postDelayed(recoveryWatchdogRunnable, RECOVERY_WATCHDOG_MILLIS)
    }

    /** Cancels the seek-nudge's pending auto-play (the user took over). */
    private fun cancelRecoveryPause() {
        if (recoveryPausePending) {
            recoveryPausePending = false
            handler.removeCallbacks(playAfterPauseRunnable)
        }
    }

    /** Rung 1: skip the poisoned spot on the existing source, pause, replay. */
    private fun seekNudgeRecovery() {
        val exo = player ?: return
        val base = currentPositionSafe()
        seekVirtualMs = -1L
        val target = recoveryTarget(base + RECOVERY_SEEK_MS)
        try {
            exo.seekTo(target)
            exo.pause()
            recoveryPausePending = true
            handler.removeCallbacks(playAfterPauseRunnable)
            handler.postDelayed(playAfterPauseRunnable, RECOVERY_PAUSE_PLAY_MILLIS)
        } catch (t: Throwable) {
            // The watchdog escalates if this did not take.
        }
    }

    /** Rung 2: fresh source (fresh cookie too), prepare, then seek past the spot. */
    private fun reloadRecovery() {
        val base = currentPositionSafe()
        seekVirtualMs = -1L
        val target = recoveryTarget(base + RECOVERY_RELOAD_SKIP_MS)
        reloadSourceAt(target)
    }

    private fun reloadSourceAt(positionMs: Long) {
        val exo = player ?: return
        try {
            val factory = buildHttpFactory()
            exo.setMediaSource(
                buildSource(buildMediaItem(streamUrl), streamUrl, factory),
            )
            exo.prepare()
            if (positionMs > 0) exo.seekTo(positionMs)
            exo.playWhenReady = true
        } catch (t: Throwable) {
            pokeControls(getString(R.string.player_error))
            exitWithFailure()
        }
    }

    /** [unclamped] pulled back from the very end, like a seek. */
    private fun recoveryTarget(unclamped: Long): Long {
        val duration = player?.duration ?: C.TIME_UNSET
        if (duration == C.TIME_UNSET || duration <= 0) {
            return unclamped.coerceAtLeast(0L)
        }
        return minOf(unclamped, maxOf(0L, duration - SEEK_END_GUARD_MILLIS))
            .coerceAtLeast(0L)
    }

    /** A factory for [streamUrl] with a freshly-read cookie (cookies rotate). */
    private fun buildHttpFactory(): DefaultHttpDataSource.Factory {
        val headers = HashMap(streamHeaders)
        try {
            val cookies = CookieManager.getInstance().getCookie(streamUrl)
            if (!cookies.isNullOrBlank() && !headers.containsKey("Cookie")) {
                headers["Cookie"] = cookies
            }
        } catch (t: Throwable) {
            // Cookies are a nice-to-have; the stream may not need them.
        }
        val userAgent = headers.remove("User-Agent") ?: FALLBACK_USER_AGENT
        return DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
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
        val langs = (0 until group.length)
            .mapNotNull { group.mediaTrackGroup.getFormat(it).language }
            .distinct()
        val langPart = if (langs.isEmpty()) "" else ", ${langs.joinToString("/")}"
        return if (group.isSelected) "selected ($codec$langPart)"
        else "not selected ($codec$langPart)"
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
                cancelRecoveryPause()
                if (exo != null) {
                    if (ended) {
                        handler.removeCallbacks(upNextRunnable)
                        ended = false
                        upNextAnnounced = false
                        exo.seekTo(0)
                        if (hasNextEpisode) {
                            handler.postDelayed(creditsTickerRunnable, CREDITS_TICK_MILLIS)
                        }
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
                cancelRecoveryPause()
                exo?.pause()
                pokeControls(getString(R.string.player_glyph_pause))
                return true
            }

            KeyEvent.KEYCODE_INFO -> {
                cycleSubtitles()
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
        cancelRecoveryPause()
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

        /** Result code: episode ended and the next one should play. */
        const val RESULT_NEXT_EPISODE = 1002

        const val EXTRA_AUDIO_LANGUAGE = "audio_language"
        const val EXTRA_SUBTITLE_URLS = "subtitle_urls"
        const val EXTRA_SUBTITLE_LANGUAGES = "subtitle_languages"
        const val EXTRA_SUBTITLE_LABELS = "subtitle_labels"
        const val EXTRA_SUBTITLE_PREFERRED = "subtitle_preferred"
        const val EXTRA_HAS_NEXT = "has_next"

        const val EXTRA_URL = "url"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_HEADER_KEYS = "header_keys"
        const val EXTRA_HEADER_VALUES = "header_values"

        private const val FAILURE_EXIT_MILLIS = 1_800L
        private const val RECOVERY_RESET_MILLIS = 20_000L
        private const val RECOVERY_SEEK_MS = 5_000L
        private const val RECOVERY_RELOAD_SKIP_MS = 2_000L
        private const val RECOVERY_PAUSE_PLAY_MILLIS = 1_500L
        private const val RECOVERY_WATCHDOG_MILLIS = 12_000L
        private const val STARTUP_WATCHDOG_MILLIS = 12_000L
        private const val UP_NEXT_DELAY_MILLIS = 3_000L
        private const val CREDITS_TICK_MILLIS = 2_000L
        private const val SUBS_AUTO = -2
        private const val SUBS_OFF = -1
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
