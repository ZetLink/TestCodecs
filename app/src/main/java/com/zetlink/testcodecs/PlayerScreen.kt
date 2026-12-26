package com.zetlink.testcodecs

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import kotlinx.coroutines.delay

private const val SAMPLE_INTERVAL_MS = 500L
private val ErrorColor = Color(0xFFFF8A80)
private val HardwareColor = Color(0xFFA5D6A7)
private val SoftwareColor = Color(0xFFFFCC80)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(video: VideoAsset, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val session = remember(video) { PlaybackSession(context, video) }

    BackHandler(onBack = onClose)
    DisposableEffect(session) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            session.release()
        }
    }
    LifecycleStartEffect(session) {
        onStopOrDispose { session.player.pause() }
    }
    LaunchedEffect(session) {
        while (true) {
            session.sample()
            delay(SAMPLE_INTERVAL_MS)
        }
    }

    val stats = session.stats
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val size = stats.videoSize
        val ratio = if (size.width > 0 && size.height > 0) {
            size.width * size.pixelWidthHeightRatio / size.height
        } else 16f / 9f
        // Al girar durante la reproducción, el SurfaceView existente puede quedarse en negro;
        // se recrea y el reproductor continúa en la nueva superficie.
        key(LocalConfiguration.current.orientation) {
            PlayerSurface(
                player = session.player,
                modifier = Modifier.align(Alignment.Center).aspectRatio(ratio),
            )
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
            StatsOverlay(video, stats, Modifier.align(Alignment.TopStart))
            Row(
                modifier = Modifier.align(Alignment.BottomCenter),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = session::togglePlay) {
                    Text(stringResource(if (stats.isPlaying) R.string.pause else R.string.play))
                }
                FilledTonalButton(onClick = session::restart) { Text(stringResource(R.string.restart)) }
                FilledTonalButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun StatsOverlay(video: VideoAsset, stats: PlaybackStats, modifier: Modifier = Modifier) {
    val res = LocalResources.current
    val format = stats.format
    Column(
        modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        StatRow(R.string.stat_file, "${video.path} (${"%.1f".format(video.sizeBytes / 1_000_000.0)} MB)")
        StatRow(R.string.stat_codec, format?.sampleMimeType?.let { "${mimeLabel(res, it)} ($it)" })
        // Media3 no informa del perfil en todos los códecs (p. ej. MPEG-4 Parte 2).
        StatRow(R.string.stat_profile, format?.codecs ?: video.profile)
        StatRow(
            R.string.stat_resolution,
            stats.videoSize.takeIf { it.width > 0 }?.let { "${it.width}×${it.height}" }
                ?: format?.takeIf { it.width != Format.NO_VALUE }?.let { "${it.width}×${it.height}" },
        )
        StatRow(R.string.stat_fps, fpsText(res, format, stats))
        StatRow(R.string.stat_bitrate, bitrateText(res, video, format, stats))
        StatRow(R.string.stat_color, format?.colorInfo?.let { colorText(res, it) })
        StatRow(R.string.stat_decoder, stats.decoderName)
        StatRow(
            R.string.stat_acceleration,
            stats.acceleration?.let { stringResource(it.label) },
            when (stats.acceleration) {
                Acceleration.VENDOR_HARDWARE, Acceleration.HARDWARE -> HardwareColor
                else -> SoftwareColor
            },
        )
        StatRow(
            R.string.stat_frames,
            stringResource(R.string.frames_count, stats.renderedFrames, stats.droppedFrames),
            if (stats.droppedFrames > 0) SoftwareColor else Color.White,
        )
        StatRow(
            R.string.stat_state,
            stringResource(if (stats.isPlaying) R.string.state_playing else stats.state) + " · " +
                "${formatTime(stats.positionMs)} / ${formatTime(stats.durationMs)}",
        )
        stats.error?.let { StatRow(R.string.stat_error, it, ErrorColor) }
    }
}

@Composable
private fun StatRow(@StringRes label: Int, value: String?, color: Color = Color.White) {
    Row {
        Text(stringResource(label), Modifier.width(92.dp), Color.LightGray, fontSize = 12.sp, lineHeight = 17.sp)
        Text(
            value ?: "—",
            color = if (value == null) Color.LightGray else color,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@OptIn(UnstableApi::class)
private fun fpsText(res: Resources, format: Format?, stats: PlaybackStats): String? = listOfNotNull(
    format?.frameRate?.takeIf { it > 0 }?.let { res.getString(R.string.fps_nominal, it) },
    stats.measuredFps?.let { res.getString(R.string.fps_measured, it) },
).joinToString(" · ").ifEmpty { null }

/** WebM y TS no suelen declarar el bitrate; en ese caso se muestra la media del archivo. */
@OptIn(UnstableApi::class)
private fun bitrateText(
    res: Resources,
    video: VideoAsset,
    format: Format?,
    stats: PlaybackStats,
): String? {
    val declared = format?.bitrate ?: Format.NO_VALUE
    return when {
        declared > 0 -> formatBitrate(declared.toLong())
        stats.durationMs > 0 -> res.getString(
            R.string.bitrate_average, formatBitrate(video.sizeBytes * 8_000 / stats.durationMs)
        )
        else -> null
    }
}

@OptIn(UnstableApi::class)
private fun colorText(res: Resources, color: ColorInfo): String {
    val space = when (color.colorSpace) {
        C.COLOR_SPACE_BT601 -> "BT.601"
        C.COLOR_SPACE_BT709 -> "BT.709"
        C.COLOR_SPACE_BT2020 -> "BT.2020"
        else -> null
    }
    val transfer = when (color.colorTransfer) {
        C.COLOR_TRANSFER_SDR -> "SDR"
        C.COLOR_TRANSFER_ST2084 -> "HDR10 (PQ)"
        C.COLOR_TRANSFER_HLG -> "HLG"
        else -> null
    }
    val depth = color.lumaBitdepth.takeIf { it > 0 }?.let { res.getString(R.string.bit_depth, it) }
    return listOfNotNull(space, transfer, depth).joinToString(" · ")
        .ifEmpty { res.getString(R.string.acceleration_unknown) }
}

private fun formatTime(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1_000 % 60)
