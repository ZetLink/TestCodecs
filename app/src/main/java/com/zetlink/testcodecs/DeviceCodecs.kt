package com.zetlink.testcodecs

import android.content.res.Resources
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.StringRes
import java.lang.reflect.Modifier
import java.util.Locale

/** Cómo se ejecuta un códec, según lo que declara la plataforma. */
enum class Acceleration(@param:StringRes val label: Int) {
    VENDOR_HARDWARE(R.string.acceleration_vendor_hardware),
    HARDWARE(R.string.acceleration_hardware),
    SOFTWARE(R.string.acceleration_software),
    UNKNOWN(R.string.acceleration_unknown),
}

/** Una pareja códec + MIME: un mismo códec puede admitir varios tipos. */
data class CodecEntry(
    val name: String,
    val mime: String,
    val isEncoder: Boolean,
    val isVendor: Boolean,
    val acceleration: Acceleration,
    /** Límites y características, ya formateados en el idioma actual. */
    val details: List<String>,
) {
    val isVideo get() = mime.startsWith("video/")
    val isAudio get() = mime.startsWith("audio/")
    val isHardware
        get() = acceleration == Acceleration.VENDOR_HARDWARE || acceleration == Acceleration.HARDWARE
}

/** [withinLimits] indica si el códec declara admitir el perfil, la resolución y los fps pedidos. */
data class DecoderMatch(val codec: CodecEntry, val withinLimits: Boolean)

object DeviceCodecs {

    private val infos: List<MediaCodecInfo> by lazy {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filterNot { it.isAlias }
    }

    private var reportedLocale: Locale? = null

    /**
     * Todos los códecs del dispositivo. Registra además el informe en el log, una vez por idioma:
     * la actividad se recrea, y vuelve a llamar aquí, cada vez que cambia la configuración.
     */
    @Synchronized
    fun load(res: Resources): List<CodecEntry> {
        val entries = infos
            .flatMap { info -> info.supportedTypes.map { mime -> info.toEntry(res, mime) } }
            .sortedWith(
                compareBy({ !it.isVideo }, { it.isEncoder }, { it.mime }, { !it.isHardware }, { it.name })
            )
        val locale = res.configuration.locales[0]
        if (locale != reportedLocale) {
            reportedLocale = locale
            logReport(res, entries)
        }
        return entries
    }

    fun accelerationOf(codecName: String): Acceleration =
        runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.first { it.name == codecName }
        }.getOrNull()?.acceleration() ?: Acceleration.UNKNOWN

    /** Decodificadores del MIME del formato, con el hardware primero. */
    fun decodersFor(res: Resources, format: MediaFormat): List<DecoderMatch> {
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyList()
        return infos
            .filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
            .map { info ->
                val withinLimits =
                    runCatching { info.getCapabilitiesForType(mime).isFormatSupported(format) }
                        .getOrDefault(false)
                DecoderMatch(info.toEntry(res, mime), withinLimits)
            }
            .sortedWith(compareBy({ !it.withinLimits }, { !it.codec.isHardware }))
    }

    private fun MediaCodecInfo.acceleration() = when {
        isHardwareAccelerated && isVendor -> Acceleration.VENDOR_HARDWARE
        isHardwareAccelerated -> Acceleration.HARDWARE
        isSoftwareOnly -> Acceleration.SOFTWARE
        else -> Acceleration.UNKNOWN
    }

    private fun MediaCodecInfo.toEntry(res: Resources, mime: String) = CodecEntry(
        name = name,
        mime = mime,
        isEncoder = isEncoder,
        isVendor = isVendor,
        acceleration = acceleration(),
        details = runCatching { describe(res, getCapabilitiesForType(mime), mime) }
            .getOrElse { listOf(res.getString(R.string.caps_unavailable, it.toString())) },
    )

    private fun describe(
        res: Resources,
        caps: CodecCapabilities,
        mime: String,
    ): List<String> = buildList {
        caps.videoCapabilities?.let { video ->
            val width = video.supportedWidths.upper
            val height = runCatching { video.getSupportedHeightsFor(width).upper }.getOrNull()
            add(res.getString(R.string.caps_max_resolution, "$width×${height ?: "?"}"))
            val rates = listOf(
                "720p" to (1280 to 720),
                "1080p" to (1920 to 1080),
                "4K" to (3840 to 2160),
            )
                .mapNotNull { (label, size) ->
                    runCatching { video.getSupportedFrameRatesFor(size.first, size.second).upper }
                        .getOrNull()
                        ?.let { res.getString(R.string.caps_frame_rate, label, it.toInt()) }
                }
            if (rates.isNotEmpty()) add(rates.joinToString(" · "))
            add(res.getString(R.string.caps_max_bitrate, formatBitrate(video.bitrateRange.upper.toLong())))
        }
        caps.audioCapabilities?.let { audio ->
            add(res.getString(R.string.caps_max_channels, audio.maxInputChannelCount))
            add(res.getString(R.string.caps_max_bitrate, formatBitrate(audio.bitrateRange.upper.toLong())))
        }
        val profiles = caps.profileLevels.orEmpty()
            .groupBy { it.profile }
            .map { (profile, levels) ->
                val level = levels.maxOf { it.level }
                // Los códecs de audio suelen declarar nivel 0, que no significa nada.
                profileName(res, mime, profile) +
                    if (level > 0) " (${levelName(res, mime, level)})" else ""
            }
        if (profiles.isNotEmpty()) add(res.getString(R.string.caps_profiles, profiles.joinToString()))
        val features = listOf(
            CodecCapabilities.FEATURE_AdaptivePlayback to R.string.feature_adaptive,
            CodecCapabilities.FEATURE_SecurePlayback to R.string.feature_secure,
            CodecCapabilities.FEATURE_TunneledPlayback to R.string.feature_tunneled,
            CodecCapabilities.FEATURE_LowLatency to R.string.feature_low_latency,
        ).filter { caps.isFeatureSupported(it.first) }.map { res.getString(it.second) }
        if (features.isNotEmpty()) add(res.getString(R.string.caps_features, features.joinToString()))
        add(res.getString(R.string.caps_max_instances, caps.maxSupportedInstances))
    }

    private fun logReport(res: Resources, entries: List<CodecEntry>) {
        AppLog.i(
            res.getString(
                R.string.log_device,
                "${Build.MANUFACTURER} ${Build.MODEL}",
                "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}",
                Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT,
            )
        )
        entries.filter { it.isVideo && !it.isEncoder }.groupBy { it.mime }.forEach { (mime, codecs) ->
            val hardware = codecs.filter { it.isHardware }
            AppLog.i(
                if (hardware.isEmpty()) res.getString(R.string.log_decoding_software, mime)
                else res.getString(
                    R.string.log_decoding_hardware, mime, hardware.joinToString { it.name }
                )
            )
        }
        entries.forEach {
            val kind = res.getString(if (it.isEncoder) R.string.encoder else R.string.decoder)
            AppLog.i(
                "$kind ${it.mime} · ${it.name} · ${res.getString(it.acceleration.label)} · " +
                    "vendor=${it.isVendor} · " + it.details.joinToString(" | ")
            )
        }
    }

    // --- Nombres de perfiles y niveles, a partir de las constantes públicas del SDK ---

    private val profileConstants: List<Pair<String, Int>> by lazy {
        CodecProfileLevel::class.java.fields
            .filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .map { it.name to it.getInt(null) }
    }

    private fun prefixFor(mime: String): String? = when (mime.lowercase()) {
        MediaFormat.MIMETYPE_VIDEO_AVC -> "AVC"
        MediaFormat.MIMETYPE_VIDEO_HEVC -> "HEVC"
        MediaFormat.MIMETYPE_VIDEO_AV1 -> "AV1"
        MediaFormat.MIMETYPE_VIDEO_VP8 -> "VP8"
        MediaFormat.MIMETYPE_VIDEO_VP9 -> "VP9"
        MediaFormat.MIMETYPE_VIDEO_MPEG2 -> "MPEG2"
        MediaFormat.MIMETYPE_VIDEO_MPEG4 -> "MPEG4"
        MediaFormat.MIMETYPE_VIDEO_H263 -> "H263"
        MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION -> "DolbyVision"
        MediaFormat.MIMETYPE_AUDIO_AAC -> "AAC"
        else -> null
    }

    /** Perfil y nivel que declara una pista, o null si el extractor no los conoce. */
    fun profileOf(res: Resources, format: MediaFormat): String? {
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        if (!format.containsKey(MediaFormat.KEY_PROFILE)) return null
        val profile = profileName(res, mime, format.getInteger(MediaFormat.KEY_PROFILE))
        if (!format.containsKey(MediaFormat.KEY_LEVEL)) return profile
        return "$profile (${levelName(res, mime, format.getInteger(MediaFormat.KEY_LEVEL))})"
    }

    private fun profileName(res: Resources, mime: String, value: Int): String {
        val prefix = when (val p = prefixFor(mime)) {
            null -> return res.getString(R.string.profile_number, value)
            "AAC" -> "AACObject"
            else -> "${p}Profile"
        }
        return constantName(prefix, value) ?: res.getString(R.string.profile_number, value)
    }

    private fun levelName(res: Resources, mime: String, value: Int): String {
        val prefix = prefixFor(mime) ?: return res.getString(R.string.level, value.toString())
        val name = if (prefix == "HEVC") {
            constantName("HEVCMainTierLevel", value)?.let { "Main $it" }
                ?: constantName("HEVCHighTierLevel", value)?.let { "High $it" }
        } else {
            constantName("${prefix}Level", value)
        }
        return res.getString(R.string.level, name ?: value.toString())
    }

    private fun constantName(prefix: String, value: Int): String? =
        profileConstants.firstOrNull { it.first.startsWith(prefix) && it.second == value }
            ?.first?.removePrefix(prefix)?.trimStart('_')
}

fun mimeLabel(res: Resources, mime: String): String = when (mime.lowercase()) {
    MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264 / AVC"
    MediaFormat.MIMETYPE_VIDEO_HEVC -> "H.265 / HEVC"
    MediaFormat.MIMETYPE_VIDEO_AV1 -> "AV1"
    MediaFormat.MIMETYPE_VIDEO_VP8 -> "VP8"
    MediaFormat.MIMETYPE_VIDEO_VP9 -> "VP9"
    MediaFormat.MIMETYPE_VIDEO_MPEG2 -> "MPEG-2"
    MediaFormat.MIMETYPE_VIDEO_MPEG4 -> res.getString(R.string.mime_mpeg4)
    MediaFormat.MIMETYPE_VIDEO_H263 -> "H.263"
    MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION -> "Dolby Vision"
    else -> mime.substringAfter('/').uppercase()
}

fun formatBitrate(bitsPerSecond: Long): String =
    if (bitsPerSecond >= 1_000_000) "%.1f Mbps".format(bitsPerSecond / 1_000_000.0)
    else "%.0f kbps".format(bitsPerSecond / 1_000.0)
