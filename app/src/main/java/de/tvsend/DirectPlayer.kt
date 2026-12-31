package de.tvsend

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spielt die Videoadresse, die das iPhone mitschickt, ohne die Webseite zu laden (wie AirPlay).
 * Probiert die Adressen der Reihe nach und meldet onFailed, wenn keine passt.
 */
@OptIn(UnstableApi::class)
class DirectPlayer(
    context: Context,
    private val container: ViewGroup,
    private val request: PlayRequest,
    private val listener: Listener,
) {
    interface Listener {
        fun onDirectReady()
        fun onDirectState(state: PlayState)
        fun onDirectFailed()
    }

    private val ui = Handler(Looper.getMainLooper())
    private val urls = ArrayDeque(request.directUrls())
    private val surface = SurfaceView(context)
    private var ready = false
    private var released = false
    private val giveUp = Runnable { next() }

    private val player = ExoPlayer.Builder(context).setMediaSourceFactory(
        DefaultMediaSourceFactory(context).setDataSourceFactory(
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(8000)
                .setReadTimeoutMs(8000)
                // Viele Server liefern nur aus, wenn Herkunft und Browser zur Seite passen.
                .setDefaultRequestProperties(mapOf("Referer" to originOf(request.url)))
                .apply { request.agent?.let(::setUserAgent) },
        ),
    ).build()

    init {
        container.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        player.setVideoSurfaceView(surface)
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY && !ready) check() }
            override fun onPlayerError(error: PlaybackException) = next()
            override fun onVideoSizeChanged(size: VideoSize) = fit(size)
        })
        next()
    }

    private fun next() {
        if (released) return
        ui.removeCallbacks(giveUp)
        val url = urls.removeFirstOrNull()
        if (url == null) {
            release()
            listener.onDirectFailed()
            return
        }
        val at = if (ready) player.currentPosition else (request.position * 1000).toLong()
        ready = false
        val item = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8", ignoreCase = true)) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        player.setMediaItem(item.build(), at)
        player.prepare()
        // Langsame Fernseher brauchen beim ersten Mal lange. Echte Fehler meldet der Player sofort.
        ui.postDelayed(giveUp, 30_000)
    }

    /** Passt die Länge nicht zum Video auf dem iPhone, war es Werbung oder eine Vorschau. */
    private fun check() {
        ui.removeCallbacks(giveUp)
        val length = if (player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0
        val wanted = request.duration
        if (wanted > 0 && length > 0 && abs(length - wanted) > max(5.0, wanted * 0.02)) return next()
        ready = true
        player.play()
        listener.onDirectReady()
        ui.post(report)
    }

    private val report = object : Runnable {
        override fun run() {
            if (released || !ready) return
            val live = player.isCurrentMediaItemLive
            listener.onDirectState(
                PlayState(
                    position = player.currentPosition / 1000.0,
                    duration = if (live) Double.POSITIVE_INFINITY else if (player.duration == C.TIME_UNSET) -1.0 else player.duration / 1000.0,
                    paused = !player.playWhenReady, waiting = player.playbackState == Player.STATE_BUFFERING,
                    ended = player.playbackState == Player.STATE_ENDED, error = 0, drm = false,
                    height = shortSide(player.videoSize.width, player.videoSize.height), levels = levels(),
                ),
            )
            ui.removeCallbacks(this)
            ui.postDelayed(this, 700)
        }
    }

    private fun shortSide(w: Int, h: Int) = min(w, h)

    private fun videoTracks() = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> Triple(shortSide(g.getTrackFormat(i).width, g.getTrackFormat(i).height), g, i) }
    }.filter { it.first > 0 }

    private fun levels() = videoTracks().map { it.first }.distinct().sortedDescending()

    fun quality(height: Int) {
        val (_, group, index) = videoTracks().filter { it.first == height }.maxByOrNull { it.second.getTrackFormat(it.third).bitrate } ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    private fun fit(size: VideoSize) {
        if (size.width == 0 || size.height == 0 || container.width == 0) return
        val ratio = size.width * size.pixelWidthHeightRatio / size.height
        val w = min(container.width.toFloat(), container.height * ratio)
        surface.layoutParams = FrameLayout.LayoutParams(w.toInt(), (w / ratio).toInt(), Gravity.CENTER)
    }

    fun toggle() = if (player.playbackState == Player.STATE_ENDED) { player.seekTo(0); player.play() } else player.playWhenReady = !player.playWhenReady
    fun play() = player.play()
    fun pause() = player.pause()

    fun seek(by: Int) {
        val end = if (player.duration == C.TIME_UNSET) Long.MAX_VALUE else max(0, player.duration - 1000)
        player.seekTo((player.currentPosition + by * 1000L).coerceIn(0, end))
    }

    fun seekTo(seconds: Double) = player.seekTo((seconds * 1000).toLong())

    fun release() {
        if (released) return
        released = true
        ui.removeCallbacksAndMessages(null)
        player.release()
        container.removeView(surface)
    }

    companion object {
        fun originOf(url: String) = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(url)?.value.orEmpty() + "/"
    }
}
