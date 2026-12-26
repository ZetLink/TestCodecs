package com.zetlink.testcodecs

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Tabs = listOf(R.string.tab_codecs, R.string.tab_videos, R.string.tab_log)

private enum class CodecFilter(@param:StringRes val label: Int, val matches: (CodecEntry) -> Boolean) {
    ALL(R.string.filter_all, { true }),
    VIDEO_DECODERS(R.string.filter_video_decoders, { it.isVideo && !it.isEncoder }),
    VIDEO_ENCODERS(R.string.filter_video_encoders, { it.isVideo && it.isEncoder }),
    AUDIO(R.string.filter_audio, { it.isAudio }),
    HARDWARE(R.string.filter_hardware, { it.isHardware }),
}

/** [codecs] y [videos] son null mientras se cargan. */
@Composable
fun HomeScreen(
    codecs: List<CodecEntry>?,
    videos: List<VideoAsset>?,
    onPlay: (VideoAsset) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabStates = rememberSaveableStateHolder()
    Scaffold(Modifier.fillMaxSize()) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tabs.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(title)) })
                }
            }
            // Conserva el filtro, la resolución y el scroll de cada pestaña al cambiar de una a otra.
            tabStates.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> CodecsTab(codecs)
                    1 -> VideosTab(videos, onPlay)
                    else -> LogTab()
                }
            }
        }
    }
}

@Composable
private fun CodecsTab(codecs: List<CodecEntry>?) {
    if (codecs == null) return Message(R.string.loading_codecs)
    var filter by rememberSaveable { mutableStateOf(CodecFilter.ALL) }
    val groups = remember(codecs, filter) {
        codecs.filter(filter.matches).groupBy { it.mime to it.isEncoder }.toList()
    }
    Column {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodecFilter.entries.forEach {
                FilterChip(selected = filter == it, onClick = { filter = it }, label = { Text(stringResource(it.label)) })
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(groups) { (key, entries) -> CodecGroupCard(key.first, key.second, entries) }
        }
    }
}

@Composable
private fun CodecGroupCard(mime: String, isEncoder: Boolean, entries: List<CodecEntry>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(mimeLabel(LocalResources.current, mime), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (isEncoder) R.string.encoder else R.string.decoder) + " · $mime",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            entries.forEach { codec ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            codec.name,
                            Modifier.weight(1f).padding(end = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        AccelerationBadge(codec.acceleration)
                    }
                    codec.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable
private fun AccelerationBadge(acceleration: Acceleration) {
    val colors = MaterialTheme.colorScheme
    val isHardware =
        acceleration == Acceleration.VENDOR_HARDWARE || acceleration == Acceleration.HARDWARE
    Surface(
        color = if (isHardware) colors.primary else colors.surfaceVariant,
        contentColor = if (isHardware) colors.onPrimary else colors.onSurfaceVariant,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            stringResource(acceleration.label),
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun VideosTab(videos: List<VideoAsset>?, onPlay: (VideoAsset) -> Unit) {
    if (videos == null) return Message(R.string.loading_videos)
    if (videos.isEmpty()) return Message(R.string.no_videos)
    val res = LocalResources.current
    val resolutions = remember(videos) { videos.map { it.resolution }.distinct() }
    var selected by rememberSaveable { mutableIntStateOf(resolutions.first()) }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ResolutionSelector(resolutions, selected, onSelect = { selected = it }) }
        items(videos.filter { it.resolution == selected }, key = { it.path }) { video ->
            Card(onClick = { onPlay(video) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(video.fileName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            video.mime?.let { "${mimeLabel(res, it)} · ${video.width}×${video.height}" }
                                ?: stringResource(R.string.unknown_format),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val best = video.decoders.firstOrNull()
                    if (best != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            AccelerationBadge(best.codec.acceleration)
                            if (!best.withinLimits) {
                                Text(
                                    stringResource(R.string.exceeds_limits),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.no_decoder),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResolutionSelector(resolutions: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.video_resolution), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            resolutions.forEachIndexed { index, resolution ->
                SegmentedButton(
                    selected = resolution == selected,
                    onClick = { onSelect(resolution) },
                    shape = SegmentedButtonDefaults.itemShape(index, resolutions.size),
                ) { Text("${resolution}p") }
            }
        }
    }
}

@Composable
private fun LogTab() {
    val entries by AppLog.entries.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    fun LogEntry.asText() = "${timeFormat.format(Date(timeMs))} ${level.name.first()} $message"

    Column {
        TextButton(
            onClick = {
                exporting = true
                scope.launch {
                    val message = try {
                        val fileName = withContext(Dispatchers.IO) { exportLog(context, entries) }
                        context.getString(R.string.export_done, fileName)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        context.getString(R.string.export_failed).also { AppLog.e(it, e) }
                    }
                    exporting = false
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            },
            enabled = !exporting,
            modifier = Modifier.align(Alignment.End).padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.export)) }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Lo más reciente primero.
            items(entries.asReversed()) { entry ->
                Text(
                    entry.asText(),
                    color = when (entry.level) {
                        LogLevel.ERROR -> MaterialTheme.colorScheme.error
                        LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                        LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun Message(@StringRes text: Int) {
    Text(stringResource(text), Modifier.padding(24.dp))
}
