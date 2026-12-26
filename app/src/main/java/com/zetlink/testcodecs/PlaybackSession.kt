package com.zetlink.testcodecs

import android.content.Context
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

data class PlaybackStats(
    val format: Format? = null,
    val videoSize: VideoSize = VideoSize.UNKNOWN,
    val decoderName: String? = null,
    val acceleration: Acceleration? = null,
    val renderedFrames: Int = 0,
    val droppedFrames: Int = 0,
    val measuredFps: Float? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    @param:StringRes val state: Int = R.string.state_preparing,
    val isPlaying: Boolean = false,
    val error: String? = null,
)

/** Reproduce un vídeo, recopila los datos del overlay y registra errores y resultado. */
@OptIn(UnstableApi::class)
class PlaybackSession(private val context: Context, val video: VideoAsset) : AnalyticsListener {

    var stats by mutableStateOf(PlaybackStats())
        private set

    val player: ExoPlayer = ExoPlayer.Builder(context).build()

    private var lastSampleNs = 0L
    private var lastSampleFrames = 0
    private var summaryLogged = false

    init {
        AppLog.i(context.getString(R.string.log_playing, video.path))
        player.addAnalyticsListener(this)
        player.setMediaItem(MediaItem.fromUri(video.uri))
        player.playWhenReady = true
        player.prepare()
    }

    /** Actualiza contadores y posición; se llama periódicamente desde la UI. */
    fun sample() {
        val counters = player.videoDecoderCounters?.apply { ensureUpdated() }
        val frames = counters?.renderedOutputBufferCount ?: 0
        val now = System.nanoTime()
        val elapsedSeconds = (now - lastSampleNs) / 1e9f
        val canMeasure = stats.decoderName != null && lastSampleNs != 0L && player.isPlaying
        val fps = if (canMeasure && frames >= lastSampleFrames) {
            (frames - lastSampleFrames) / elapsedSeconds
        } else null
        lastSampleNs = now
        lastSampleFrames = frames
        stats = stats.copy(
            renderedFrames = frames,
            droppedFrames = counters?.droppedBufferCount ?: 0,
            measuredFps = fps,
            positionMs = player.currentPosition,
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0,
        )
    }

    fun togglePlay() {
        Util.handlePlayPauseButtonAction(player)
    }

    fun restart() {
        summaryLogged = false
        stats = stats.copy(error = null)
        player.seekTo(0)
        player.prepare()
        player.play()
    }

    fun release() {
        logSummary()
        player.release()
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        // Sin decodificador para el vídeo, ExoPlayer reproduce solo el audio y no lanza ningún error.
        val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (tracks.isEmpty || videoGroups.any { it.isSelected }) return
        val format = videoGroups.firstOrNull()?.getTrackFormat(0)
        stats = stats.copy(format = format)
        fail(
            if (format == null) context.getString(R.string.error_no_video_track)
            else context.getString(
                R.string.error_no_decoder,
                format.sampleMimeType,
                Util.getFormatSupportString(videoGroups.first().getTrackSupport(0)),
            )
        )
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        stats = stats.copy(format = format)
        AppLog.i(context.getString(R.string.log_format, video.path, Format.toLogString(format)))
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val acceleration = DeviceCodecs.accelerationOf(decoderName)
        stats = stats.copy(decoderName = decoderName, acceleration = acceleration)
        AppLog.i(
            context.getString(
                R.string.log_decoder_started,
                video.path,
                decoderName,
                context.getString(acceleration.label),
                initializationDurationMs,
            )
        )
    }

    override fun onVideoSizeChanged(eventTime: AnalyticsListener.EventTime, videoSize: VideoSize) {
        stats = stats.copy(videoSize = videoSize)
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        stats = stats.copy(
            state = when (state) {
                Player.STATE_BUFFERING -> R.string.state_buffering
                Player.STATE_READY -> R.string.state_ready
                Player.STATE_ENDED -> R.string.state_ended
                else -> R.string.state_idle
            }
        )
        if (state == Player.STATE_ENDED) logSummary()
    }

    override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
        stats = stats.copy(isPlaying = isPlaying)
    }

    override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
        AppLog.e(context.getString(R.string.log_video_codec_error, video.path), videoCodecError)
    }

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        AppLog.e(context.getString(R.string.log_audio_codec_error, video.path), audioCodecError)
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
        fail("${error.errorCodeName}: ${error.cause?.message ?: error.message}", error)
    }

    private fun fail(message: String, error: Throwable? = null) {
        stats = stats.copy(error = message)
        AppLog.e("✖ ${video.path}: $message", error)
    }

    private fun logSummary() {
        if (summaryLogged) return
        summaryLogged = true
        sample()
        val result = if (stats.error == null) R.string.log_result_ok else R.string.log_result_error
        AppLog.i(
            context.getString(
                R.string.log_summary,
                video.path,
                context.getString(result),
                stats.renderedFrames,
                stats.droppedFrames,
                stats.decoderName ?: context.getString(R.string.log_no_decoder),
            )
        )
    }
}
