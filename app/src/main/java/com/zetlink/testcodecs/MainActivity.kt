package com.zetlink.testcodecs

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.zetlink.testcodecs.ui.theme.TestCodecsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TestCodecsTheme {
                TestCodecsApp()
            }
        }
    }
}

@Composable
private fun TestCodecsApp() {
    // El contexto de la actividad, que siempre tiene el idioma actual del dispositivo.
    val context = LocalContext.current
    val codecs by produceState<List<CodecEntry>?>(null) {
        value = withContext(Dispatchers.IO) { DeviceCodecs.load(context.resources) }
    }
    val videos by produceState<List<VideoAsset>?>(null, codecs) {
        // Después de los códecs, para que el informe del dispositivo encabece el registro.
        if (codecs != null) value = withContext(Dispatchers.IO) { loadVideoAssets(context) }
    }
    var playingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val playing = videos?.firstOrNull { it.path == playingPath }

    // Conserva la pestaña y el scroll mientras el reproductor ocupa la pantalla.
    val stateHolder = rememberSaveableStateHolder()
    if (playing != null) {
        PlayerScreen(video = playing, onClose = { playingPath = null })
    } else {
        stateHolder.SaveableStateProvider("home") {
            HomeScreen(codecs, videos, onPlay = { playingPath = it.path })
        }
    }
}
