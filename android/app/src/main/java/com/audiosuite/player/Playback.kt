package com.audiosuite.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Owns the ExoPlayer so playback continues in the background with a notification + lock-screen controls. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val p = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        player = p
        session = MediaSession.Builder(this, p).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        Hub.onServiceGone()
        session?.run {
            player.release()
            release()
        }
        session = null
        player = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var player: ExoPlayer? = null
    }
}

/** UI-facing playback state + commands (same process as the service). */
object Hub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: ExoPlayer? = null
    private var started = false
    private var tickerStarted = false
    private var keep: Any? = null
    private var sleepJob: Job? = null

    var ready by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableStateOf(0L)
    var durationMs by mutableStateOf(0L)
    var currentKey by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var sleepEndsAt by mutableStateOf(0L)
    var sleepEndOfTrack by mutableStateOf(false)

    fun connect(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val f = MediaController.Builder(app, token).buildAsync()
        keep = f
        f.addListener({ attach() }, ContextCompat.getMainExecutor(app))
    }

    fun onServiceGone() {
        player = null
        ready = false
        isPlaying = false
        started = false
        keep = null
    }

    private fun attach() {
        val p = PlaybackService.player ?: return
        if (player === p) return
        player = p
        p.addListener(listener)
        p.setSkipSilenceEnabled(Store.skipSilence)
        p.setPlaybackSpeed(Store.speed)
        p.repeatMode = repeatConst(Store.repeatMode)
        p.shuffleModeEnabled = Store.shuffle
        Fx.attach(p.audioSessionId)
        val item = p.currentMediaItem
        currentKey = item?.mediaId
        title = item?.mediaMetadata?.title?.toString() ?: ""
        artist = item?.mediaMetadata?.artist?.toString() ?: ""
        ready = true
        startTicker()
    }

    private fun repeatConst(m: Int) = when (m) {
        1 -> Player.REPEAT_MODE_ALL
        2 -> Player.REPEAT_MODE_ONE
        else -> Player.REPEAT_MODE_OFF
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            this@Hub.isPlaying = isPlaying
            if (!isPlaying) savePosition()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            currentKey = mediaItem?.mediaId
            title = mediaItem?.mediaMetadata?.title?.toString() ?: ""
            artist = mediaItem?.mediaMetadata?.artist?.toString() ?: ""
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                oldPosition.mediaItem?.mediaId?.let {
                    Store.markPlayed(it)
                    Store.setPosition(it, 0L)
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                currentKey?.let {
                    Store.markPlayed(it)
                    Store.setPosition(it, 0L)
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && sleepEndOfTrack) {
                sleepEndOfTrack = false
                player?.setPauseAtEndOfMediaItems(false)
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            Fx.attach(audioSessionId)
        }
    }

    private fun startTicker() {
        if (tickerStarted) return
        tickerStarted = true
        scope.launch {
            var n = 0
            while (true) {
                val p = player
                if (p != null) {
                    positionMs = p.currentPosition
                    durationMs = if (p.duration == C.TIME_UNSET) 0L else p.duration
                    if (p.isPlaying && ++n % 12 == 0) savePosition()
                }
                delay(400)
            }
        }
    }

    private fun savePosition() {
        val p = player ?: return
        val key = p.currentMediaItem?.mediaId ?: return
        val d = p.duration
        val pos = p.currentPosition
        if (d > 0 && pos >= d * 0.95) {
            Store.markPlayed(key)
            Store.setPosition(key, 0L)
        } else {
            Store.setPosition(key, pos)
        }
    }

    private fun toItem(t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.key)
        .setUri(Uri.parse(t.uri))
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).build()
        )
        .build()

    // ------------------------------------------------------------------ commands
    fun playQueue(list: List<Track>, startKey: String, startPos: Long? = null) {
        val p = player ?: return
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.key == startKey }.coerceAtLeast(0)
        val t = list[idx]
        val saved = Store.positions[t.key]
        val pos = startPos
            ?: saved?.takeIf { t.durationMs <= 0 || it < t.durationMs * 0.95 }
            ?: 0L
        p.setMediaItems(list.map { toItem(it) }, idx, pos)
        p.prepare()
        p.play()
    }

    /** Opens a single file chosen from another app ("Open with"). */
    fun playUri(uri: Uri) {
        val name = (uri.lastPathSegment ?: "Audio").substringAfterLast('/').substringBeforeLast('.')
        val t = Store.byKey(uri.toString()) ?: Track(uri.toString(), uri.toString(), name, "", "", 0L, "", "")
        playQueue(listOf(t), t.key, 0L)
    }

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            p.play()
        }
    }

    fun next() { player?.seekToNext() }
    fun previous() { player?.seekToPrevious() }
    fun back10() { player?.seekBack() }
    fun forward30() { player?.seekForward() }
    fun seekTo(ms: Long) { player?.seekTo(ms) }

    fun setSpeed(s: Float) {
        Store.speed = s
        Store.save()
        player?.setPlaybackSpeed(s)
    }

    fun setSkipSilence(on: Boolean) {
        Store.skipSilence = on
        Store.save()
        player?.setSkipSilenceEnabled(on)
    }

    fun cycleRepeat() {
        Store.repeatMode = (Store.repeatMode + 1) % 3
        Store.save()
        player?.repeatMode = repeatConst(Store.repeatMode)
    }

    fun toggleShuffle() {
        Store.shuffle = !Store.shuffle
        Store.save()
        player?.shuffleModeEnabled = Store.shuffle
    }

    /** minutes > 0 starts a countdown; endOfTrack pauses when the current item finishes; both false cancels. */
    fun setSleep(minutes: Int, endOfTrack: Boolean) {
        sleepJob?.cancel()
        sleepEndsAt = 0L
        sleepEndOfTrack = false
        player?.setPauseAtEndOfMediaItems(false)
        if (endOfTrack) {
            sleepEndOfTrack = true
            player?.setPauseAtEndOfMediaItems(true)
        } else if (minutes > 0) {
            val ms = minutes * 60_000L
            sleepEndsAt = System.currentTimeMillis() + ms
            sleepJob = scope.launch {
                delay(ms)
                player?.pause()
                sleepEndsAt = 0L
            }
        }
    }
}

/** Equalizer + bass boost on the player's audio session (quality depends on the phone). */
object Fx {
    private var eq: Equalizer? = null
    private var bb: BassBoost? = null

    var supported by mutableStateOf(false)
    var minLevel by mutableStateOf(-1500)
    var maxLevel by mutableStateOf(1500)
    var freqs by mutableStateOf(listOf<Int>())

    fun attach(session: Int) {
        release()
        if (session == 0) return
        try {
            val e = Equalizer(0, session)
            val range = e.bandLevelRange
            minLevel = range[0].toInt()
            maxLevel = range[1].toInt()
            freqs = (0 until e.numberOfBands.toInt()).map { e.getCenterFreq(it.toShort()) / 1000 }
            eq = e
            supported = true
        } catch (t: Throwable) {
            eq = null
            supported = false
        }
        try {
            bb = BassBoost(0, session)
        } catch (t: Throwable) {
            bb = null
        }
        apply()
    }

    private fun release() {
        try { eq?.release() } catch (_: Throwable) {}
        try { bb?.release() } catch (_: Throwable) {}
        eq = null
        bb = null
    }

    fun apply() {
        eq?.let { e ->
            try {
                e.enabled = Store.eqEnabled
                for (i in freqs.indices) {
                    val lv = Store.eqLevels.getOrElse(i) { 0 }.coerceIn(minLevel, maxLevel)
                    e.setBandLevel(i.toShort(), lv.toShort())
                }
            } catch (_: Throwable) {
            }
        }
        bb?.let { b ->
            try {
                b.enabled = Store.eqEnabled && Store.bass > 0
                if (b.strengthSupported) b.setStrength(Store.bass.coerceIn(0, 1000).toShort())
            } catch (_: Throwable) {
            }
        }
    }
}
