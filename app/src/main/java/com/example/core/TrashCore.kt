package com.example.core

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlin.math.ceil

enum class TrashCategory(val label: String) {
    ALL("Tất cả"),
    IMAGES("Ảnh"),
    VIDEO("Video"),
    AUDIO("Âm thanh"),
    FILES("Tệp")
}

data class TrashedItem(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val dateExpiresSec: Long,
    val mimeType: String,
    val category: TrashCategory
)

/**
 * Android 11+ (API 30+) MediaStore system Trash reader.
 * Permanent delete uses MediaStore.createDeleteRequest; restore uses MediaStore.createTrashRequest(..., false).
 */
object TrashCore {

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun queryTrashedItems(context: Context): List<TrashedItem> {
        if (!isSupported()) return emptyList()
        val seenKeys = HashSet<String>()
        val results = mutableListOf<TrashedItem>()

        queryCollection(
            context = context,
            collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            defaultCategory = TrashCategory.IMAGES,
            skipMediaMimes = false,
            seenKeys = seenKeys,
            out = results
        )
        queryCollection(
            context = context,
            collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            defaultCategory = TrashCategory.VIDEO,
            skipMediaMimes = false,
            seenKeys = seenKeys,
            out = results
        )
        queryCollection(
            context = context,
            collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            defaultCategory = TrashCategory.AUDIO,
            skipMediaMimes = false,
            seenKeys = seenKeys,
            out = results
        )
        queryCollection(
            context = context,
            collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            defaultCategory = TrashCategory.FILES,
            skipMediaMimes = true,
            seenKeys = seenKeys,
            out = results
        )
        return results.sortedByDescending { it.sizeBytes }
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        defaultCategory: TrashCategory,
        skipMediaMimes: Boolean,
        seenKeys: MutableSet<String>,
        out: MutableList<TrashedItem>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.MIME_TYPE
        )
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(
                ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.MediaColumns.SIZE} DESC"
            )
        }
        runCatching {
            context.contentResolver.query(collection, projection, args, null)?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val expIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext()) {
                    if (idIdx < 0) continue
                    val id = c.getLong(idIdx)
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                    if (skipMediaMimes && (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/"))) {
                        continue
                    }
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty().ifBlank { "file_$id" } else "file_$id"
                    val size = if (sizeIdx >= 0) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val dedupeKey = "$name|$size"
                    if (!seenKeys.add(dedupeKey)) continue
                    val exp = if (expIdx >= 0) c.getLong(expIdx) else 0L
                    val uri = ContentUris.withAppendedId(collection, id)
                    out.add(
                        TrashedItem(
                            uri = uri,
                            name = name,
                            sizeBytes = size,
                            dateExpiresSec = exp,
                            mimeType = mime.ifBlank { "application/octet-stream" },
                            category = defaultCategory
                        )
                    )
                }
            }
        }
    }

    fun formatDaysLeft(dateExpiresSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): String {
        if (dateExpiresSec <= 0L) return ""
        val remSec = dateExpiresSec - nowSec
        if (remSec <= 0L) return "sắp tự xóa"
        val days = ceil(remSec / 86_400.0).toInt().coerceAtLeast(1)
        return "còn $days ngày"
    }
}
