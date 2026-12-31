package com.example.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.InputStream
import java.security.MessageDigest

enum class DuplicateCategory(val label: String) {
    ALL("Tất cả"),
    IMAGES("Ảnh"),
    VIDEO("Video"),
    FILES("Tệp")
}

data class ScannedDuplicateFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val mimeType: String,
    val category: DuplicateCategory,
    val sourceLabel: String,
    val isFromSafTree: Boolean = false
)

data class DuplicateGroup(
    val hash: String,
    val sizeBytes: Long,
    val category: DuplicateCategory,
    val files: List<ScannedDuplicateFile>,
    val recommendedKeepIndex: Int
) {
    val reclaimableBytes: Long
        get() = sizeBytes * (files.size - 1).coerceAtLeast(0)
}

/**
 * Exact 2-stage duplicate detector (size -> 64 KB head SHA-256 -> full SHA-256).
 * Zero false positives and zero extra dependencies.
 */
object DuplicateFinderCore {

    private const val HEAD_HASH_BYTES = 64 * 1024
    private const val MAX_SCAN_FILES = 5_000
    private val COPY_SUFFIX_REGEX = Regex(
        """(\(\d+\)|\bcopy\b|\bban\s*sao\b|\bbản\s*sao\b|_dup|-copy)""",
        RegexOption.IGNORE_CASE
    )

    fun scanMediaStore(
        context: Context,
        includeImages: Boolean = true,
        includeVideo: Boolean = true,
        includeFiles: Boolean = true
    ): List<ScannedDuplicateFile> {
        val out = mutableListOf<ScannedDuplicateFile>()
        if (includeImages) {
            val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            queryCollection(context, col, DuplicateCategory.IMAGES, "Ảnh", out)
        }
        if (includeVideo) {
            val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            queryCollection(context, col, DuplicateCategory.VIDEO, "Video", out)
        }
        if (includeFiles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val col = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL)
            queryCollection(context, col, DuplicateCategory.FILES, "Tải xuống", out)
        }
        return out.distinctBy { it.uri }
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        category: DuplicateCategory,
        sourceLabel: String,
        out: MutableList<ScannedDuplicateFile>
    ) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE
        )
        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.SIZE} > 0",
                null,
                "${MediaStore.MediaColumns.DATE_ADDED} ASC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext() && out.size < MAX_SCAN_FILES) {
                    val size = c.getLong(sizeIdx)
                    if (size <= 0L) continue
                    val id = c.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = c.getString(nameIdx).orEmpty().ifBlank { "file_$id" }
                    val mime = c.getString(mimeIdx).orEmpty().ifBlank { "application/octet-stream" }
                    out.add(
                        ScannedDuplicateFile(
                            uri = uri,
                            name = name,
                            sizeBytes = size,
                            dateAddedSec = c.getLong(dateIdx),
                            mimeType = mime,
                            category = category,
                            sourceLabel = sourceLabel,
                            isFromSafTree = false
                        )
                    )
                }
            }
        }
    }

    fun scanSafTree(context: Context, treeUri: Uri, maxDepth: Int = 5): List<ScannedDuplicateFile> {
        val out = mutableListOf<ScannedDuplicateFile>()
        val folderLabel = MediaStoreSaver.resolveTreeDisplayName(treeUri)
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return out
        val visited = HashSet<String>()

        fun walk(docId: String, depth: Int) {
            if (depth > maxDepth || !visited.add(docId) || out.size >= MAX_SCAN_FILES) return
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
                    while (c.moveToNext() && out.size < MAX_SCAN_FILES) {
                        val childId = if (idIdx >= 0) c.getString(idIdx) else continue
                        val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(childId, depth + 1)
                        } else {
                            val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                            if (size <= 0L) continue
                            val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else childId
                            val modSec = if (modIdx >= 0) c.getLong(modIdx) / 1000L else 0L
                            val cat = when {
                                mime.startsWith("image/") -> DuplicateCategory.IMAGES
                                mime.startsWith("video/") -> DuplicateCategory.VIDEO
                                else -> DuplicateCategory.FILES
                            }
                            out.add(
                                ScannedDuplicateFile(
                                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId),
                                    name = name.ifBlank { "file" },
                                    sizeBytes = size,
                                    dateAddedSec = modSec,
                                    mimeType = mime.ifBlank { "application/octet-stream" },
                                    category = cat,
                                    sourceLabel = folderLabel,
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

    /**
     * Groups files with identical content using size -> partial SHA-256 -> full SHA-256.
     */
    fun findDuplicateGroups(
        files: List<ScannedDuplicateFile>,
        openStream: (ScannedDuplicateFile) -> InputStream?,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<DuplicateGroup> {
        val sizeCandidates = files
            .filter { it.sizeBytes > 0L }
            .groupBy { it.sizeBytes }
            .values
            .filter { it.size >= 2 }

        val candidateFiles = sizeCandidates.flatten()
        val total = candidateFiles.size.coerceAtLeast(1)
        var done = 0
        val groups = mutableListOf<DuplicateGroup>()

        for (bucket in sizeCandidates) {
            if (isCancelled()) break
            // Stage 2: partial 64 KB head SHA-256
            val byHead = HashMap<String, MutableList<ScannedDuplicateFile>>()
            for (file in bucket) {
                if (isCancelled()) break
                val head = runCatching { openStream(file)?.use { sha256(it, HEAD_HASH_BYTES.toLong()) } }.getOrNull()
                done++
                if (head != null) {
                    byHead.getOrPut(head) { mutableListOf() }.add(file)
                }
                onProgress(done, total)
            }
            // Stage 3: full SHA-256 only when head hash matches
            for (subBucket in byHead.values) {
                if (subBucket.size < 2 || isCancelled()) continue
                val byFull = HashMap<String, MutableList<ScannedDuplicateFile>>()
                for (file in subBucket) {
                    if (isCancelled()) break
                    val full = runCatching { openStream(file)?.use { sha256(it, maxBytes = Long.MAX_VALUE) } }.getOrNull()
                    if (full != null) {
                        byFull.getOrPut(full) { mutableListOf() }.add(file)
                    }
                }
                for ((hash, dupes) in byFull) {
                    if (dupes.size >= 2) {
                        val keepIdx = recommendKeepIndex(dupes)
                        groups.add(
                            DuplicateGroup(
                                hash = hash,
                                sizeBytes = dupes.first().sizeBytes,
                                category = dupes.first().category,
                                files = dupes,
                                recommendedKeepIndex = keepIdx
                            )
                        )
                    }
                }
            }
        }
        return groups.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * Prefers keeping files without copy suffixes like "(1)" / "copy", then oldest date, then shortest name.
     */
    fun recommendKeepIndex(files: List<ScannedDuplicateFile>): Int {
        if (files.isEmpty()) return 0
        return files.indices.minWithOrNull(
            compareBy<Int>(
                { if (COPY_SUFFIX_REGEX.containsMatchIn(files[it].name)) 1 else 0 },
                { if (files[it].dateAddedSec > 0L) files[it].dateAddedSec else Long.MAX_VALUE },
                { files[it].name.length }
            )
        ) ?: 0
    }

    private fun sha256(input: InputStream, maxBytes: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        var remaining = maxBytes
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, toRead)
            if (n <= 0) break
            md.update(buf, 0, n)
            if (maxBytes != Long.MAX_VALUE) remaining -= n
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
