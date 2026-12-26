package com.example.videoeditor

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

object GallerySaver {

    private const val FOLDER = "VideoEditor"

    /** Copies [source] to Movies/VideoEditor. Call from a background thread. */
    fun save(context: Context, source: File, name: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(context, source, name)
        } else {
            saveLegacy(context, source, name)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun saveScoped(context: Context, source: File, name: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Insert failed")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Cannot open output")
            output.use { out -> source.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Android 9 and older have no scoped alternative; needs WRITE_EXTERNAL_STORAGE. */
    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, source: File, name: String) {
        val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val folder = File(movies, FOLDER)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create folder")
        val target = source.copyTo(File(folder, name), overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf("video/mp4"), null)
    }
}
