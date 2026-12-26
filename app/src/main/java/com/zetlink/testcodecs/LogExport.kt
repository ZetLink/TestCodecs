package com.zetlink.testcodecs

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guarda el registro en Descargas como TestCodecs_2026-12-25_22-45-10.txt y devuelve el nombre.
 * La hora lleva guiones porque ":" no es válido en nombres de archivo. No requiere permisos.
 * Hace E/S: no llamar desde el hilo principal.
 */
fun exportLog(context: Context, entries: List<LogEntry>): String {
    val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
    val fileName = "TestCodecs_$timestamp.txt"
    val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("MediaStore insert failed: $fileName")
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
        output.bufferedWriter().use { writer ->
            entries.forEach {
                val time = timeFormat.format(Date(it.timeMs))
                writer.appendLine("$time ${it.level.name.first()} ${it.message}")
            }
        }
    } catch (e: Exception) {
        // No dejar un archivo vacío o a medias.
        resolver.delete(uri, null, null)
        throw e
    }
    return fileName
}
