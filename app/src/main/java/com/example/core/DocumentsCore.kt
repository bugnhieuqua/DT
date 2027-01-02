package com.example.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.InputStreamReader
import java.util.Locale

enum class DocumentCategory(val label: String, val badge: String, val extensions: Set<String>) {
    ALL("Tất cả", "ALL", emptySet()),
    AUDIO("MP3", "MP3", setOf("mp3", "m4a", "wav", "flac", "aac", "ogg")),
    VIDEO("MP4", "MP4", setOf("mp4", "mkv", "webm", "mov")),
    DOC("DOC", "DOC", setOf("doc", "docx", "rtf", "odt")),
    EXCEL("Excel", "XLS", setOf("xls", "xlsx", "csv", "ods")),
    PPT("PPT", "PPT", setOf("ppt", "pptx", "odp")),
    TXT("TXT", "TXT", setOf("txt", "md", "log", "json", "xml")),
    PDF("PDF", "PDF", setOf("pdf"))
}

enum class DocumentSort(val label: String) {
    NEWEST("Mới nhất"),
    NAME("Tên A-Z"),
    SIZE("Dung lượng")
}

data class DeviceDocument(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedSec: Long,
    val mimeType: String,
    val category: DocumentCategory,
    val folderLabel: String,
    val isFromSafTree: Boolean = false,
    val durationSec: Long = 0L,
    val artist: String? = null
)

/**
 * Unified local document scanner supporting MediaStore + user-granted SAF folders (Download/Documents).
 * Zero extra dependencies; persisted SAF grants reload automatically across app restarts.
 */
object DocumentsCore {

    private const val MAX_DOCS = 2_000

    fun classifyDocument(name: String, mimeType: String = ""): DocumentCategory? {
        val ext = UrlParser.extensionOf(name).lowercase(Locale.ROOT)
        if (ext.isNotEmpty()) {
            DocumentCategory.entries.firstOrNull { it != DocumentCategory.ALL && ext in it.extensions }?.let { return it }
        }
        val m = mimeType.lowercase(Locale.ROOT)
        return when {
            m == "application/pdf" -> DocumentCategory.PDF
            m.startsWith("audio/") -> DocumentCategory.AUDIO
            m.startsWith("video/") -> DocumentCategory.VIDEO
            m.contains("wordprocessingml") || m == "application/msword" || m == "application/rtf" -> DocumentCategory.DOC
            m.contains("spreadsheetml") || m == "application/vnd.ms-excel" || m == "text/csv" -> DocumentCategory.EXCEL
            m.contains("presentationml") || m == "application/vnd.ms-powerpoint" -> DocumentCategory.PPT
            m.startsWith("text/plain") || m == "text/markdown" || m == "application/json" -> DocumentCategory.TXT
            else -> null
        }
    }

    fun scanAll(context: Context): List<DeviceDocument> {
        val out = mutableListOf<DeviceDocument>()
        queryMediaStoreDocuments(context, out)
        queryMediaStoreAudio(context, out)
        queryMediaStoreVideo(context, out)
        // Automatically reuse persisted SAF folder grants (Download/Documents) across sessions
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .forEach { perm ->
                runCatching { scanSafFolder(context, perm.uri, out) }
            }
        return out
            .distinctBy { "${it.name}|${it.sizeBytes}|${it.folderLabel}" }
            .sortedByDescending { it.lastModifiedSec }
    }

    private fun queryMediaStoreAudio(context: Context, out: MutableList<DeviceDocument>) {
        val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.DISPLAY_NAME)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.DATE_MODIFIED)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.ARTIST)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()
        runCatching {
            context.contentResolver.query(
                col,
                projection,
                "${MediaStore.Audio.Media.SIZE} > 0",
                null,
                "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.Audio.Media._ID)
                val nameIdx = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val modIdx = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
                val mimeIdx = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val durIdx = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val artistIdx = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else -1
                while (c.moveToNext() && out.size < MAX_DOCS) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                    if (name.isBlank()) continue
                    val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                    val size = if (sizeIdx >= 0) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val modSec = if (modIdx >= 0) c.getLong(modIdx) else 0L
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                    val durSec = if (durIdx >= 0) (c.getLong(durIdx) / 1000L).coerceAtLeast(0L) else 0L
                    val artist = if (artistIdx >= 0) c.getString(artistIdx)?.takeIf { it.isNotBlank() && it != "<unknown>" } else null
                    val folder = if (relIdx >= 0) c.getString(relIdx).orEmpty().trimEnd('/') else "Music"
                    out.add(
                        DeviceDocument(
                            uri = ContentUris.withAppendedId(col, id),
                            name = name,
                            sizeBytes = size,
                            lastModifiedSec = modSec,
                            mimeType = mime.ifBlank { mimeFallback(DocumentCategory.AUDIO, name) },
                            category = DocumentCategory.AUDIO,
                            folderLabel = folder.ifBlank { "Music" },
                            durationSec = durSec,
                            artist = artist
                        )
                    )
                }
            }
        }
    }

    private fun queryMediaStoreVideo(context: Context, out: MutableList<DeviceDocument>) {
        val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val projection = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.DATE_MODIFIED)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Video.Media.RELATIVE_PATH)
            }
        }.toTypedArray()
        runCatching {
            context.contentResolver.query(
                col,
                projection,
                "${MediaStore.Video.Media.SIZE} > 0",
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.Video.Media._ID)
                val nameIdx = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(MediaStore.Video.Media.SIZE)
                val modIdx = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                val mimeIdx = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val durIdx = c.getColumnIndex(MediaStore.Video.Media.DURATION)
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else -1
                while (c.moveToNext() && out.size < MAX_DOCS) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                    if (name.isBlank()) continue
                    val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                    val size = if (sizeIdx >= 0) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val modSec = if (modIdx >= 0) c.getLong(modIdx) else 0L
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                    val durSec = if (durIdx >= 0) (c.getLong(durIdx) / 1000L).coerceAtLeast(0L) else 0L
                    val folder = if (relIdx >= 0) c.getString(relIdx).orEmpty().trimEnd('/') else "Movies"
                    out.add(
                        DeviceDocument(
                            uri = ContentUris.withAppendedId(col, id),
                            name = name,
                            sizeBytes = size,
                            lastModifiedSec = modSec,
                            mimeType = mime.ifBlank { mimeFallback(DocumentCategory.VIDEO, name) },
                            category = DocumentCategory.VIDEO,
                            folderLabel = folder.ifBlank { "Movies" },
                            durationSec = durSec
                        )
                    )
                }
            }
        }
    }

    private fun queryMediaStoreDocuments(context: Context, out: MutableList<DeviceDocument>) {
        val collections = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            listOf(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL),
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            )
        } else {
            listOf(MediaStore.Files.getContentUri("external"))
        }
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
        }.toTypedArray()

        for (col in collections) {
            runCatching {
                context.contentResolver.query(
                    col,
                    projection,
                    "${MediaStore.MediaColumns.SIZE} > 0",
                    null,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { c ->
                    val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val modIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                    val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    } else -1
                    while (c.moveToNext() && out.size < MAX_DOCS) {
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        val cat = classifyDocument(name, mime) ?: continue
                        val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                        val size = if (sizeIdx >= 0) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                        val modSec = if (modIdx >= 0) c.getLong(modIdx) else 0L
                        val folder = if (relIdx >= 0) c.getString(relIdx).orEmpty().trimEnd('/') else "Bộ nhớ"
                        out.add(
                            DeviceDocument(
                                uri = ContentUris.withAppendedId(col, id),
                                name = name,
                                sizeBytes = size,
                                lastModifiedSec = modSec,
                                mimeType = mime.ifBlank { mimeFallback(cat, name) },
                                category = cat,
                                folderLabel = folder.ifBlank { "Bộ nhớ" },
                                isFromSafTree = false
                            )
                        )
                    }
                }
            }
        }
    }

    fun scanSafFolder(
        context: Context,
        treeUri: Uri,
        out: MutableList<DeviceDocument> = mutableListOf(),
        maxDepth: Int = 5
    ): List<DeviceDocument> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return out
        val folderLabel = MediaStoreSaver.resolveTreeDisplayName(treeUri)
        val visited = HashSet<String>()

        fun walk(docId: String, depth: Int) {
            if (depth > maxDepth || !visited.add(docId) || out.size >= MAX_DOCS) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    while (c.moveToNext() && out.size < MAX_DOCS) {
                        val cid = if (idIdx >= 0) c.getString(idIdx) else continue
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(cid, depth + 1)
                        } else {
                            val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else continue
                            val cat = classifyDocument(name, mime) ?: continue
                            val size = if (sizeIdx >= 0) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                            val modSec = if (modIdx >= 0) c.getLong(modIdx) / 1000L else 0L
                            out.add(
                                DeviceDocument(
                                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cid),
                                    name = name,
                                    sizeBytes = size,
                                    lastModifiedSec = modSec,
                                    mimeType = mime.ifBlank { mimeFallback(cat, name) },
                                    category = cat,
                                    folderLabel = folderLabel,
                                    isFromSafTree = true
                                )
                            )
                        }
                    }
                }
            }
        }
        walk(rootDocId, 0)
        return out
    }

    fun readTextPreview(context: Context, uri: Uri, maxChars: Int = 50_000): String {
        val stream = context.contentResolver.openInputStream(uri) ?: return ""
        return stream.use { input ->
            InputStreamReader(input, Charsets.UTF_8).use { reader ->
                val buf = CharArray(4096)
                val sb = StringBuilder()
                while (sb.length < maxChars) {
                    val toRead = minOf(buf.size, maxChars - sb.length)
                    val n = reader.read(buf, 0, toRead)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }
        }
    }

    fun filterAndSort(
        docs: List<DeviceDocument>,
        category: DocumentCategory,
        query: String,
        sort: DocumentSort,
        onlyStudioFolder: Boolean = false
    ): List<DeviceDocument> {
        val q = query.trim().lower()
        val filtered = docs.filter { doc ->
            val catOk = category == DocumentCategory.ALL || doc.category == category
            val studioOk = !onlyStudioFolder || doc.folderLabel.contains("DT Studio", ignoreCase = true)
            val qOk = q.isEmpty() || doc.name.lower().contains(q) ||
                doc.folderLabel.lower().contains(q) ||
                doc.artist.orEmpty().lower().contains(q)
            catOk && studioOk && qOk
        }
        return when (sort) {
            DocumentSort.NEWEST -> filtered.sortedByDescending { it.lastModifiedSec }
            DocumentSort.NAME -> filtered.sortedBy { it.name.lower() }
            DocumentSort.SIZE -> filtered.sortedByDescending { it.sizeBytes }
        }
    }

    private fun String.lower(): String = lowercase(Locale.ROOT)

    private fun mimeFallback(cat: DocumentCategory, name: String): String {
        val ext = UrlParser.extensionOf(name).lowercase(Locale.ROOT)
        return when (cat) {
            DocumentCategory.AUDIO -> if (ext == "m4a") "audio/mp4" else if (ext == "wav") "audio/wav" else if (ext == "flac") "audio/flac" else if (ext == "ogg") "audio/ogg" else "audio/mpeg"
            DocumentCategory.VIDEO -> if (ext == "mkv") "video/x-matroska" else if (ext == "webm") "video/webm" else if (ext == "mov") "video/quicktime" else "video/mp4"
            DocumentCategory.PDF -> "application/pdf"
            DocumentCategory.DOC -> if (ext == "docx") DocxPdfCore.DOCX_MIME else "application/msword"
            DocumentCategory.EXCEL -> if (ext == "csv") "text/csv" else if (ext == "xlsx") {
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            } else "application/vnd.ms-excel"
            DocumentCategory.PPT -> if (ext == "pptx") {
                "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            } else "application/vnd.ms-powerpoint"
            DocumentCategory.TXT -> "text/plain"
            DocumentCategory.ALL -> "application/octet-stream"
        }
    }
}
