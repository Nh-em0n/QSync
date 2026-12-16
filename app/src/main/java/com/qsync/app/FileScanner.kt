package com.qsync.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

enum class FileCategory(val remoteFolder: String, val label: String) {
    PICTURES("Pictures", "Pictures"),
    DOCUMENTS("Documents", "Documents"),
    AUDIO("Audio", "Audio"),
    VIDEO("Video", "Video"),
    OTHER("Other", "Other");

    companion object {
        fun fromMime(mime: String?, name: String): FileCategory {
            val m = (mime ?: "").lowercase()
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                m.startsWith("image/") || ext in IMAGE_EXT -> PICTURES
                m.startsWith("video/") || ext in VIDEO_EXT -> VIDEO
                m.startsWith("audio/") || ext in AUDIO_EXT -> AUDIO
                m.startsWith("text/") ||
                    m.contains("pdf") ||
                    m.contains("document") ||
                    m.contains("spreadsheet") ||
                    m.contains("presentation") ||
                    m.contains("msword") ||
                    m.contains("json") ||
                    m.contains("xml") ||
                    ext in DOC_EXT -> DOCUMENTS
                else -> OTHER
            }
        }

        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg")
        private val VIDEO_EXT = setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v")
        private val AUDIO_EXT = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "opus", "amr")
        private val DOC_EXT = setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "csv",
            "md", "html", "htm", "odt", "ods", "odp", "epub"
        )
    }
}

data class LocalFileItem(
    val uri: Uri?,
    val file: File?,           // direct file if available
    val displayName: String,
    val sizeBytes: Long,
    val modifiedMillis: Long,
    val mimeType: String?,
    val category: FileCategory,
    var selected: Boolean,
    val localKey: String       // stable key for "already synced" tracking
) {
    val sizeLabel: String
        get() = formatSize(sizeBytes)

    val remotePath: String
        get() = "${category.remoteFolder}/$displayName"

    fun defaultSelected(): Boolean {
        // "not by default video and audio and large files(< 10mb) are not selected"
        // Interpreted as: videos/audio/large files (>10MB) are not selected by default.
        if (category == FileCategory.VIDEO || category == FileCategory.AUDIO) return false
        if (sizeBytes > MAX_DEFAULT_SIZE) return false
        return true
    }

    companion object {
        const val MAX_DEFAULT_SIZE: Long = 10L * 1024L * 1024L // 10 MB

        fun formatSize(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return String.format("%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format("%.2f GB", gb)
        }
    }
}

class FileScanner(private val context: Context) {

    fun scan(): List<LocalFileItem> {
        val items = mutableListOf<LocalFileItem>()
        items += scanMediaStoreImages()
        items += scanMediaStoreVideos()
        items += scanMediaStoreAudio()
        items += scanMediaStoreDownloads()
        // Deduplicate by localKey (some files appear in multiple queries)
        val seen = LinkedHashMap<String, LocalFileItem>()
        for (item in items) {
            val existing = seen[item.localKey]
            if (existing == null || item.modifiedMillis > existing.modifiedMillis) {
                seen[item.localKey] = item
            }
        }
        return seen.values.sortedByDescending { it.modifiedMillis }
    }

    private fun scanMediaStoreImages(): List<LocalFileItem> = scanMediaStore(
        collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        categoryOverride = null
    )

    private fun scanMediaStoreVideos(): List<LocalFileItem> = scanMediaStore(
        collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        categoryOverride = null
    )

    private fun scanMediaStoreAudio(): List<LocalFileItem> = scanMediaStore(
        collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        categoryOverride = null
    )

    private fun scanMediaStoreDownloads(): List<LocalFileItem> {
        // Downloads / Documents collection (API 29+)
        return try {
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.DATA
            )
            // Pull common document types from Files table
            val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL AND (" +
                    "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'application/%' OR " +
                    "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'text/%'" +
                    ")"
            queryCollection(collection, projection, selection, null)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun scanMediaStore(
        collection: Uri,
        categoryOverride: FileCategory?
    ): List<LocalFileItem> {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATA
        )
        return queryCollection(collection, projection, null, categoryOverride)
    }

    private fun queryCollection(
        collection: Uri,
        projection: Array<String>,
        selection: String?,
        categoryOverride: FileCategory?
    ): List<LocalFileItem> {
        val out = mutableListOf<LocalFileItem>()
        try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val modifiedSec = cursor.getLong(modCol)
                    val mime = cursor.getString(mimeCol)
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    val file = dataPath?.let { File(it) }?.takeIf { it.exists() && it.isFile }
                    val uri = ContentUris.withAppendedId(collection, id)

                    val category = categoryOverride ?: FileCategory.fromMime(mime, name)
                    val key = dataPath?.takeIf { it.isNotBlank() } ?: "${collection}_$id"
                    val item = LocalFileItem(
                        uri = uri,
                        file = file,
                        displayName = name,
                        sizeBytes = size,
                        modifiedMillis = modifiedSec * 1000L,
                        mimeType = mime ?: guessMime(name),
                        category = category,
                        selected = false,
                        localKey = key
                    )
                    item.selected = item.defaultSelected()
                    out.add(item)
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted for this media type; skip.
        } catch (_: Exception) {
            // Be resilient; partial results are fine.
        }
        return out
    }

    private fun guessMime(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    companion object {
        /**
         * Resolve a LocalFileItem to a readable File. If we have a direct path, use it.
         * Otherwise copy the content URI to a temp file in cache.
         */
        fun resolveToFile(context: Context, item: LocalFileItem): File? {
            item.file?.let { if (it.exists() && it.canRead()) return it }
            val uri = item.uri ?: return null
            return try {
                val ext = item.displayName.substringAfterLast('.', "")
                val tmp = File.createTempFile("qsync_", if (ext.isNotBlank()) ".$ext" else null, context.cacheDir)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                } ?: return null
                tmp
            } catch (_: Exception) {
                null
            }
        }
    }
}
