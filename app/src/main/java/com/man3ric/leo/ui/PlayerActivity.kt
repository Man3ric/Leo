package com.man3ric.leo.ui

import android.content.Context
import android.media.AudioManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import com.man3ric.leo.R
import com.man3ric.leo.core.PlayerTime

/**
 * The Leo player: Leo's own fullscreen player, handed a stream the page
 * was playing (see BrowserHost's handoff).
 *
 * Built for the remote only: any key brings the controls up, LEFT/RIGHT
 * seek, UP/DOWN change the volume, OK pauses, and the controls tuck
 * themselves away after a few seconds — the exact behaviours the site's
 * own player (designed for a mouse) could not offer. BACK or MENU leaves
 * and returns to the (paused) page.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var videoSurface: Surface? = null
    private var ended = false

    /** True once prepare() has been issued; it happens only with a surface. */
    private var prepared = false

    /** Whether playback was running when the activity was last paused. */
    private var wasPlaying = false

    private lateinit var controls: View
    private lateinit var centerLabel: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var currentLabel: TextView
    private lateinit var durationLabel: TextView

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

        findViewById<TextureView>(R.id.player_surface).surfaceTextureListener =
            object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(
                    surfaceTexture: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) {
                    videoSurface = Surface(surfaceTexture)
                    startPlaybackIfReady()
                }

                override fun onSurfaceTextureSizeChanged(
                    surfaceTexture: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) = Unit

                override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                    videoSurface = null
                    try {
                        player?.clearVideoSurface()
                    } catch (t: Throwable) {
                        // The surface is gone either way.
                    }
                    return true
                }

                override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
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

        val exo = ExoPlayer.Builder(this).build()
        exo.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            ended = false
                            pokeControls()
                        }

                        Player.STATE_ENDED -> {
                            ended = true
                            pokeControls(getString(R.string.player_glyph_play))
                        }

                        else -> Unit
                    }
                    updateProgress()
                }

                override fun onPlayerError(error: PlaybackException) {
                    pokeControls(getString(R.string.player_error))
                }
            },
        )
        exo.setMediaSource(buildSource(MediaItem.fromUri(url), url, httpFactory))
        val startMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
        if (startMs > 0) exo.seekTo(startMs)
        player = exo
        // prepare() waits until the TextureView has a surface (see
        // startPlaybackIfReady): a player that starts decoding into no
        // surface at all can stay audio-only with a black picture.
        startPlaybackIfReady()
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

    /** Binds the video surface and starts playback, once both exist. */
    private fun startPlaybackIfReady() {
        val exo = player ?: return
        val surface = videoSurface ?: return
        try {
            if (surface.isValid) exo.setVideoSurface(surface)
        } catch (t: Throwable) {
            // A dead surface is recreated by the listener above.
        }
        if (!prepared) {
            prepared = true
            exo.prepare()
            exo.playWhenReady = true
        }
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
                seekBy(-SEEK_STEP_MS)
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                seekBy(SEEK_STEP_MS)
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

    private fun seekBy(deltaMs: Long) {
        val exo = player ?: return
        val duration = exo.duration
        var target = exo.currentPosition + deltaMs
        if (target < 0) target = 0
        if (duration != C.TIME_UNSET && duration > 0 && target > duration) target = duration
        exo.seekTo(target)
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
        val position = exo.currentPosition
        seekBar.progress = position.toInt()
        currentLabel.text = PlayerTime.format(position)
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
        const val EXTRA_URL = "url"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_HEADER_KEYS = "header_keys"
        const val EXTRA_HEADER_VALUES = "header_values"

        private const val CONTROLS_VISIBLE_MILLIS = 3_000L
        private const val TICK_MILLIS = 250L
        private const val SEEK_STEP_MS = 10_000L
        private const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    }
}
