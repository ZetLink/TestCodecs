package com.zetlink.testcodecs

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat

/** Carpetas de assets con vídeos: "videos" seguido de la resolución vertical (videos1080, videos720…). */
private val VideoFolder = Regex("videos(\\d+)")

data class VideoAsset(
    /** Ruta dentro de assets; identifica el vídeo, ya que el nombre se repite en cada resolución. */
    val path: String,
    /** Resolución vertical indicada por la carpeta. */
    val resolution: Int,
    val sizeBytes: Long,
    val mime: String?,
    val width: Int?,
    val height: Int?,
    val profile: String?,
    /** Decodificadores para el MIME del vídeo; el primero es el más adecuado. */
    val decoders: List<DecoderMatch>,
) {
    val fileName get() = path.substringAfterLast('/')
    val uri get() = "asset:///$path"
}

/** Lee los vídeos empaquetados. Hace E/S: no llamar desde el hilo principal. */
fun loadVideoAssets(context: Context): List<VideoAsset> =
    context.assets.list("").orEmpty()
        .mapNotNull { folder -> VideoFolder.matchEntire(folder)?.let { folder to it.groupValues[1].toInt() } }
        .sortedByDescending { (_, resolution) -> resolution }
        .flatMap { (folder, resolution) ->
            context.assets.list(folder).orEmpty().sorted()
                .map { readVideoAsset(context, "$folder/$it", resolution) }
        }

private fun readVideoAsset(context: Context, path: String, resolution: Int): VideoAsset {
    val res = context.resources
    var size = 0L
    var format: MediaFormat? = null
    val extractor = MediaExtractor()
    try {
        context.assets.openFd(path).use { fd ->
            size = fd.length
            extractor.setDataSource(fd)
            format = (0 until extractor.trackCount)
                .map(extractor::getTrackFormat)
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        }
    } catch (e: Exception) {
        AppLog.w(res.getString(R.string.log_video_unreadable, path), e)
    } finally {
        extractor.release()
    }

    val asset = VideoAsset(
        path = path,
        resolution = resolution,
        sizeBytes = size,
        mime = format?.getString(MediaFormat.KEY_MIME),
        width = format?.intOrNull(MediaFormat.KEY_WIDTH),
        height = format?.intOrNull(MediaFormat.KEY_HEIGHT),
        profile = format?.let { DeviceCodecs.profileOf(res, it) },
        decoders = format?.let { DeviceCodecs.decodersFor(res, it) }.orEmpty(),
    )
    if (asset.mime != null) {
        val decoders = asset.decoders.joinToString { (codec, withinLimits) ->
            val limits = if (withinLimits) "" else ", " + res.getString(R.string.log_outside_limits)
            "${codec.name} [${res.getString(codec.acceleration.label)}$limits]"
        }.ifEmpty { res.getString(R.string.log_none) }
        val message = res.getString(
            R.string.log_video, path, asset.mime, asset.width ?: 0, asset.height ?: 0, decoders
        )
        if (asset.decoders.any { it.withinLimits }) AppLog.i(message) else AppLog.w(message)
    }
    return asset
}

private fun MediaFormat.intOrNull(key: String): Int? = if (containsKey(key)) getInteger(key) else null
