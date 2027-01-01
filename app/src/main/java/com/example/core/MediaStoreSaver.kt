package com.example.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class SaveResult(
    val uri: Uri?,
    val displayName: String,
    val folderLabel: String = "",
    val skipped: Boolean = false,
    val fallbackRenamedFromOverwrite: Boolean = false
)

class MediaStoreSaver(private val context: Context) {

    fun relativeFolder(format: MediaFormat): String {
        return when (format) {
            MediaFormat.MP3 -> "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"
            MediaFormat.MP4 -> "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME"
        }
    }

    fun effectiveFolderLabel(
        format: MediaFormat,
        targetTreeUri: String? = null,
        targetFolderLabel: String? = null
    ): String {
        if (!targetTreeUri.isNullOrBlank()) {
            return targetFolderLabel?.takeIf { it.isNotBlank() }
                ?: resolveTreeDisplayName(Uri.parse(targetTreeUri))
        }
        return relativeFolder(format)
    }

    fun findExistingUri(displayName: String, format: MediaFormat): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = collectionUri(format)
            val relPath = "${relativeFolder(format)}/"
            val selection =
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                arrayOf(displayName, relPath),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    Uri.withAppendedPath(collection, id.toString())
                } else {
                    null
                }
            }
        } else {
            val dir = legacyPublicDir(format)
            val file = File(dir, displayName)
            if (file.exists()) file.toUri() else null
        }
    }

    fun fileExists(displayName: String, format: MediaFormat, targetTreeUri: String? = null): Boolean {
        if (!targetTreeUri.isNullOrBlank()) {
            return findExistingUriInTree(Uri.parse(targetTreeUri), displayName) != null
        }
        return findExistingUri(displayName, format) != null
    }

    fun saveFile(
        sourceFile: File,
        desiredBaseName: String,
        format: MediaFormat,
        conflictResolution: ConflictResolution?,
        targetTreeUri: String? = null,
        targetFolderLabel: String? = null
    ): SaveResult {
        if (!targetTreeUri.isNullOrBlank()) {
            return saveFileToTree(
                sourceFile = sourceFile,
                desiredBaseName = desiredBaseName,
                format = format,
                treeUri = Uri.parse(targetTreeUri),
                folderLabel = effectiveFolderLabel(format, targetTreeUri, targetFolderLabel),
                conflictResolution = conflictResolution
            )
        }

        val folderLabel = relativeFolder(format)
        val safeBase = UrlParser.sanitizeFileName(desiredBaseName)
        val initialDisplayName = "$safeBase.${format.extension}"
        val existingUri = findExistingUri(initialDisplayName, format)

        var fallbackRenamed = false
        val finalDisplayName = if (existingUri != null) {
            when (conflictResolution ?: ConflictResolution.RENAME) {
                ConflictResolution.SKIP -> {
                    return SaveResult(
                        uri = null,
                        displayName = initialDisplayName,
                        folderLabel = folderLabel,
                        skipped = true
                    )
                }
                ConflictResolution.RENAME -> {
                    UrlParser.buildUniqueFileName(safeBase, format.extension) { candidate ->
                        fileExists(candidate, format)
                    }
                }
                ConflictResolution.OVERWRITE -> {
                    val deleted = deleteExistingSafely(existingUri, format)
                    if (deleted) {
                        initialDisplayName
                    } else {
                        fallbackRenamed = true
                        UrlParser.buildUniqueFileName(safeBase, format.extension) { candidate ->
                            fileExists(candidate, format)
                        }
                    }
                }
            }
        } else {
            initialDisplayName
        }

        val savedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStoreApi29Plus(sourceFile, finalDisplayName, format)
        } else {
            saveViaLegacyPublicDir(sourceFile, finalDisplayName, format)
        }

        return SaveResult(
            uri = savedUri,
            displayName = finalDisplayName,
            folderLabel = folderLabel,
            skipped = false,
            fallbackRenamedFromOverwrite = fallbackRenamed
        )
    }

    private fun findExistingUriInTree(treeUri: Uri, displayName: String): Uri? {
        return try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name.equals(displayName, ignoreCase = true) && idIdx >= 0) {
                        val docId = cursor.getString(idIdx)
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveFileToTree(
        sourceFile: File,
        desiredBaseName: String,
        format: MediaFormat,
        treeUri: Uri,
        folderLabel: String,
        conflictResolution: ConflictResolution?
    ): SaveResult {
        val resolver = context.contentResolver
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            throw IOException("Thư mục đã chọn không còn hợp lệ. Hãy chọn lại thư mục lưu.", e)
        }
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

        val safeBase = UrlParser.sanitizeFileName(desiredBaseName)
        val initialDisplayName = "$safeBase.${format.extension}"
        val existingUri = findExistingUriInTree(treeUri, initialDisplayName)

        var fallbackRenamed = false
        val finalDisplayName = if (existingUri != null) {
            when (conflictResolution ?: ConflictResolution.RENAME) {
                ConflictResolution.SKIP -> {
                    return SaveResult(
                        uri = null,
                        displayName = initialDisplayName,
                        folderLabel = folderLabel,
                        skipped = true
                    )
                }
                ConflictResolution.RENAME -> {
                    UrlParser.buildUniqueFileName(safeBase, format.extension) { candidate ->
                        findExistingUriInTree(treeUri, candidate) != null
                    }
                }
                ConflictResolution.OVERWRITE -> {
                    val deleted = try {
                        DocumentsContract.deleteDocument(resolver, existingUri)
                    } catch (_: Exception) {
                        false
                    }
                    if (deleted) {
                        initialDisplayName
                    } else {
                        fallbackRenamed = true
                        UrlParser.buildUniqueFileName(safeBase, format.extension) { candidate ->
                            findExistingUriInTree(treeUri, candidate) != null
                        }
                    }
                }
            }
        } else {
            initialDisplayName
        }

        val createdUri = try {
            DocumentsContract.createDocument(resolver, parentDocUri, format.mimeType, finalDisplayName)
        } catch (e: SecurityException) {
            throw IOException("Không còn quyền ghi vào thư mục $folderLabel. Hãy chọn lại thư mục lưu.", e)
        } ?: throw IOException("Không thể tạo tệp trong thư mục $folderLabel. Hãy chọn lại thư mục lưu.")

        try {
            resolver.openOutputStream(createdUri, "w")?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                    output.flush()
                }
            } ?: throw IOException("Không thể ghi dữ liệu vào thư mục $folderLabel.")
            return SaveResult(
                uri = createdUri,
                displayName = finalDisplayName,
                folderLabel = folderLabel,
                skipped = false,
                fallbackRenamedFromOverwrite = fallbackRenamed
            )
        } catch (e: Exception) {
            try {
                DocumentsContract.deleteDocument(resolver, createdUri)
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private fun deleteExistingSafely(uri: Uri, format: MediaFormat): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.delete(uri, null, null) > 0
            } else {
                val path = uri.path
                if (path != null) {
                    val file = File(path)
                    if (file.exists()) file.delete() else false
                } else {
                    false
                }
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun saveViaMediaStoreApi29Plus(
        sourceFile: File,
        displayName: String,
        format: MediaFormat
    ): Uri {
        val resolver = context.contentResolver
        val collection = collectionUri(format)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, format.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${relativeFolder(format)}/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(collection, values)
            ?: throw IOException("Không thể tạo mục lưu trong MediaStore")

        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                    output.flush()
                }
            } ?: throw IOException("Không thể mở luồng ghi MediaStore")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            return itemUri
        } catch (e: Exception) {
            resolver.delete(itemUri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveViaLegacyPublicDir(
        sourceFile: File,
        displayName: String,
        format: MediaFormat
    ): Uri {
        val dir = legacyPublicDir(format)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Không thể tạo thư mục ${dir.absolutePath}")
        }
        val destFile = File(dir, displayName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output, bufferSize = 128 * 1024)
                output.flush()
            }
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(destFile.absolutePath),
            arrayOf(format.mimeType),
            null
        )
        return destFile.toUri()
    }

    private fun collectionUri(format: MediaFormat): Uri {
        return when (format) {
            MediaFormat.MP3 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                }
            }
            MediaFormat.MP4 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyPublicDir(format: MediaFormat): File {
        val root = when (format) {
            MediaFormat.MP3 -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            MediaFormat.MP4 -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        }
        return File(root, FOLDER_NAME)
    }

    fun saveStudioVideo(sourceFile: File, desiredBaseName: String): SaveResult {
        return saveStudioMedia(
            sourceFile = sourceFile,
            desiredBaseName = desiredBaseName,
            extension = "mp4",
            mimeType = "video/mp4",
            relativeSubDir = "${Environment.DIRECTORY_MOVIES}/$STUDIO_FOLDER_NAME",
            collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            },
            legacyRoot = Environment.DIRECTORY_MOVIES
        )
    }

    fun saveStudioImage(
        sourceFile: File,
        desiredBaseName: String,
        extension: String = "png",
        mimeType: String = "image/png"
    ): SaveResult {
        return saveStudioMedia(
            sourceFile = sourceFile,
            desiredBaseName = desiredBaseName,
            extension = extension,
            mimeType = mimeType,
            relativeSubDir = "${Environment.DIRECTORY_PICTURES}/$STUDIO_FOLDER_NAME",
            collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            },
            legacyRoot = Environment.DIRECTORY_PICTURES
        )
    }

    fun saveStudioAudio(sourceFile: File, desiredBaseName: String): SaveResult {
        return saveStudioMedia(
            sourceFile = sourceFile,
            desiredBaseName = desiredBaseName,
            extension = "mp3",
            mimeType = "audio/mpeg",
            relativeSubDir = "${Environment.DIRECTORY_MUSIC}/$STUDIO_FOLDER_NAME",
            collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            },
            legacyRoot = Environment.DIRECTORY_MUSIC
        )
    }

    fun saveStudioDocument(sourceFile: File, desiredBaseName: String, extension: String = "pdf", mimeType: String = "application/pdf"): SaveResult {
        return saveStudioMedia(
            sourceFile = sourceFile,
            desiredBaseName = desiredBaseName,
            extension = extension,
            mimeType = mimeType,
            relativeSubDir = "${Environment.DIRECTORY_DOCUMENTS}/$STUDIO_FOLDER_NAME",
            collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Files.getContentUri("external")
            },
            legacyRoot = Environment.DIRECTORY_DOCUMENTS
        )
    }

    fun saveStudioDownload(sourceFile: File, desiredBaseName: String, extension: String, mimeType: String): SaveResult {
        return saveStudioMedia(
            sourceFile = sourceFile,
            desiredBaseName = desiredBaseName,
            extension = extension.ifBlank { "bin" },
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            relativeSubDir = "${Environment.DIRECTORY_DOWNLOADS}/$STUDIO_FOLDER_NAME",
            collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Files.getContentUri("external")
            },
            legacyRoot = Environment.DIRECTORY_DOWNLOADS
        )
    }

    @Suppress("DEPRECATION")
    private fun saveStudioMedia(
        sourceFile: File,
        desiredBaseName: String,
        extension: String,
        mimeType: String,
        relativeSubDir: String,
        collection: Uri,
        legacyRoot: String
    ): SaveResult {
        val safeBase = UrlParser.sanitizeFileName(desiredBaseName)
        val finalDisplayName = UrlParser.buildUniqueFileName(safeBase, extension) { candidate ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                    arrayOf(candidate, "$relativeSubDir/"),
                    null
                )?.use { it.moveToFirst() } == true
            } else {
                File(File(Environment.getExternalStoragePublicDirectory(legacyRoot), STUDIO_FOLDER_NAME), candidate).exists()
            }
        }

        val savedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, finalDisplayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativeSubDir/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(collection, values)
                ?: throw IOException("Không thể tạo mục lưu trong MediaStore")
            try {
                resolver.openOutputStream(itemUri)?.use { output ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(output, bufferSize = 128 * 1024)
                        output.flush()
                    }
                } ?: throw IOException("Không thể mở luồng ghi MediaStore")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                itemUri
            } catch (e: Exception) {
                resolver.delete(itemUri, null, null)
                throw e
            }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(legacyRoot), STUDIO_FOLDER_NAME)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Không thể tạo thư mục ${dir.absolutePath}")
            }
            val destFile = File(dir, finalDisplayName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                    output.flush()
                }
            }
            MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mimeType), null)
            destFile.toUri()
        }

        return SaveResult(
            uri = savedUri,
            displayName = finalDisplayName,
            folderLabel = relativeSubDir
        )
    }

    companion object {
        const val FOLDER_NAME = "DT Studio"
        const val STUDIO_FOLDER_NAME = "DT Studio"

        fun resolveTreeDisplayName(treeUri: Uri): String {
            return resolveTreeDisplayNameFromRaw(treeUri.toString())
        }

        fun resolveTreeDisplayNameFromRaw(rawUri: String): String {
            val decoded = Uri.decode(rawUri)
            val afterTree = decoded.substringAfter("/tree/", missingDelimiterValue = decoded)
                .substringBefore("/document/")
                .trim('/')
            if (afterTree.contains(':')) {
                val volume = afterTree.substringBefore(':')
                val path = afterTree.substringAfter(':').trim('/')
                return when {
                    volume.equals("primary", ignoreCase = true) ->
                        if (path.isNotBlank()) path else "Bộ nhớ trong"
                    path.isNotBlank() -> "Thẻ nhớ/$path"
                    else -> "Thẻ nhớ"
                }
            }
            return afterTree.substringAfterLast('/').ifBlank { "Thư mục đã chọn" }
        }
    }
}
