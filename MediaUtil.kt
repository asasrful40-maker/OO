package com.mytok.app.data.remote

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

data class MediaInfo(val mimeType: String, val sizeBytes: Long)

/** Reads mime type + size of a content:// or file:// uri (replaces Laravel's file validation helpers). */
fun Context.mediaInfo(uri: Uri): MediaInfo {
    var size = -1L
    contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && !c.isNull(i)) size = c.getLong(i)
        }
    }
    if (size < 0) size = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    val mime = contentResolver.getType(uri)
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(uri.toString()))
        ?: "application/octet-stream"
    return MediaInfo(mime, size)
}

fun extensionFor(mime: String): String = when (mime) {
    "video/quicktime" -> "mov"
    "video/webm" -> "webm"
    "video/mp4" -> "mp4"
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/jpeg" -> "jpg"
    else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
}
