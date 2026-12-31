package com.example.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

data class UriFileMeta(
    val displayName: String,
    val sizeBytes: Long
)

/**
 * Queries display name and byte size for a content Uri. Always call off the main thread.
 */
fun queryUriFileMeta(context: Context, uri: Uri, fallbackName: String = "file"): UriFileMeta {
    var name = fallbackName
    var size = 0L
    try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val ni = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) {
                    name = cursor.getString(ni)?.takeIf { it.isNotBlank() } ?: name
                }
                if (si >= 0 && !cursor.isNull(si)) {
                    size = cursor.getLong(si)
                }
            }
        }
        if (size <= 0L) {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) size = afd.length
            }
        }
    } catch (_: Exception) {
    }
    return UriFileMeta(displayName = name, sizeBytes = size)
}
