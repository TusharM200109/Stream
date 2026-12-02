package com.example.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.example.data.local.CachedTrackEntity
import com.example.model.DownloadFileFormat
import com.example.model.DownloadStatus
import java.io.File
import java.io.FileInputStream

data class ExportResult(
    val exportedCount: Int,
    val skippedCount: Int,
    val failedCount: Int
)

object OfflineExportManager {

    fun formatTreeUriLabel(uri: Uri): String {
        val rawId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        if (rawId.isBlank()) {
            return uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { "Selected Folder" } ?: "Selected Folder"
        }
        val clean = rawId
            .replace("primary:", "Internal Storage / ")
            .replace(":", " / ")
        return clean.ifBlank { "Selected Folder" }
    }

    fun exportOfflineTracksToTree(
        context: Context,
        treeUri: Uri,
        cachedTracks: List<CachedTrackEntity>,
        preferredFormat: DownloadFileFormat
    ): ExportResult {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)

        val existingNames = HashSet<String>()
        runCatching {
            resolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (nameCol >= 0) {
                        cursor.getString(nameCol)?.let { existingNames.add(it.lowercase()) }
                    }
                }
            }
        }

        val completed = cachedTracks.filter { it.downloadStatus == DownloadStatus.COMPLETED.name }
        var exported = 0
        var skipped = 0
        var failed = 0

        for (entity in completed) {
            val sourceUri = entity.streamUrl
            if (!sourceUri.startsWith("file://")) {
                skipped++
                continue
            }
            val srcPath = Uri.parse(sourceUri).path ?: run {
                failed++
                continue
            }
            val srcFile = File(srcPath)
            if (!srcFile.exists() || srcFile.length() <= 0L) {
                failed++
                continue
            }

            val ext = srcFile.extension.ifBlank { preferredFormat.primaryExtension }
            val mimeType = when (ext.lowercase()) {
                "m4a", "mp4" -> "audio/mp4"
                "ogg", "opus" -> "audio/ogg"
                "webm" -> "audio/webm"
                "mp3" -> "audio/mpeg"
                else -> preferredFormat.mimeType
            }
            val safeTitle = "${entity.title} - ${entity.artist}"
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .trim()
                .take(80)
                .ifBlank { entity.trackId }
            val displayName = "$safeTitle.$ext"

            if (existingNames.contains(displayName.lowercase())) {
                skipped++
                continue
            }

            val ok = runCatching {
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    parentDocUri,
                    mimeType,
                    displayName
                ) ?: return@runCatching false
                resolver.openOutputStream(createdUri)?.use { out ->
                    FileInputStream(srcFile).use { input ->
                        input.copyTo(out, bufferSize = 16 * 1024)
                    }
                    out.flush()
                } ?: return@runCatching false
                existingNames.add(displayName.lowercase())
                true
            }.getOrDefault(false)

            if (ok) exported++ else failed++
        }

        return ExportResult(exportedCount = exported, skippedCount = skipped, failedCount = failed)
    }

    @OptIn(ExperimentalCoilApi::class)
    fun getImageCacheBytes(context: Context): Long {
        return runCatching {
            context.imageLoader.diskCache?.size ?: 0L
        }.getOrDefault(0L)
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearImageCache(context: Context) {
        runCatching {
            context.imageLoader.memoryCache?.clear()
        }
        runCatching {
            context.imageLoader.diskCache?.clear()
        }
    }
}
