package io.iina.android.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object VideoRepository {

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "m2ts", "mts",
        "flv", "wmv", "mpg", "mpeg", "vob", "3gp", "ogv", "rmvb", "asf", "divx"
    )

    private const val PREFS_NAME = "iina_folders"
    private const val KEY_TREE_URIS = "saf_tree_uris"

    suspend fun loadMediaStoreVideos(context: Context): List<VideoItem> = withContext(Dispatchers.IO) {
        val videos = mutableListOf<VideoItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.DATA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Video.Media.VOLUME_NAME)
            projection.add(MediaStore.Video.Media.RELATIVE_PATH)
        }

        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"

        try {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                val volCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.VOLUME_NAME)
                } else -1
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Unknown"
                    val bucket = cursor.getString(bucketCol) ?: "Videos"
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol)?.trim('/') else null
                    val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    val folderPath = when {
                        !relPath.isNullOrBlank() -> relPath
                        filePath.startsWith("/storage/emulated/0/") ->
                            File(filePath).parent.orEmpty().removePrefix("/storage/emulated/0/").trim('/')
                        filePath.startsWith("/storage/") -> {
                            val rest = filePath.removePrefix("/storage/")
                            val afterUuid = rest.substringAfter('/', "")
                            if (afterUuid.contains('/')) afterUuid.substringBeforeLast('/') else bucket
                        }
                        else -> bucket
                    }.ifBlank { bucket }
                    val size = cursor.getLong(sizeCol)
                    val duration = cursor.getLong(durCol)
                    val w = cursor.getInt(widthCol)
                    val h = cursor.getInt(heightCol)
                    val modified = cursor.getLong(modCol)
                    val volumeName = if (volCol >= 0) cursor.getString(volCol) else null

                    val location = if (
                        (volumeName != null && volumeName != MediaStore.VOLUME_EXTERNAL_PRIMARY) ||
                        (filePath.startsWith("/storage/") && !filePath.startsWith("/storage/emulated/"))
                    ) {
                        StorageLocation.SD_CARD
                    } else {
                        StorageLocation.INTERNAL
                    }

                    val contentUri = ContentUris.withAppendedId(collection, id)
                    val res = if (w > 0 && h > 0) "${w}×${h}" else ""
                    videos.add(
                        VideoItem(
                            uri = contentUri,
                            title = name,
                            folderName = folderPath,
                            sizeBytes = size,
                            durationMs = duration,
                            resolution = res,
                            location = location,
                            dateModifiedSec = modified,
                            filePath = filePath
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet
        }
        videos
    }

    fun getSavedFolders(context: Context): List<SavedFolder> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet(KEY_TREE_URIS, emptySet()) ?: emptySet()
        val persisted = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()

        return raw.filter { it in persisted }.map { uriStr ->
            val uri = Uri.parse(uriStr)
            val doc = DocumentFile.fromTreeUri(context, uri)
            val name = doc?.name ?: uri.lastPathSegment ?: uriStr
            val isSd = !uriStr.contains("primary%3A", ignoreCase = true) &&
                !uriStr.contains("primary:", ignoreCase = true)
            SavedFolder(uri, name, isSd)
        }.sortedBy { it.displayName.lowercase() }
    }

    fun addSavedFolder(context: Context, treeUri: Uri) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_TREE_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(treeUri.toString())
        prefs.edit().putStringSet(KEY_TREE_URIS, current).apply()
    }

    fun removeSavedFolder(context: Context, treeUri: Uri) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_TREE_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.remove(treeUri.toString())
        prefs.edit().putStringSet(KEY_TREE_URIS, current).apply()
    }

    suspend fun loadVideosFromSafFolders(context: Context): List<VideoItem> = withContext(Dispatchers.IO) {
        val folders = getSavedFolders(context)
        val results = mutableListOf<VideoItem>()

        for (folder in folders) {
            val root = DocumentFile.fromTreeUri(context, folder.treeUri) ?: continue
            scanDocumentTree(root, folder.displayName, folder.isSdCard, results, maxDepth = 4)
        }
        results.sortedByDescending { it.dateModifiedSec }
    }

    private fun scanDocumentTree(
        dir: DocumentFile,
        folderLabel: String,
        isSdCard: Boolean,
        out: MutableList<VideoItem>,
        maxDepth: Int
    ) {
        if (maxDepth < 0) return
        val children = try {
            dir.listFiles()
        } catch (_: Exception) {
            emptyArray()
        }

        for (file in children) {
            val name = file.name ?: continue
            if (name.startsWith(".")) continue
            if (file.isDirectory) {
                scanDocumentTree(file, "$folderLabel/$name", isSdCard, out, maxDepth - 1)
            } else if (file.isFile && isVideoFile(name, file.type)) {
                out.add(
                    VideoItem(
                        uri = file.uri,
                        title = name,
                        folderName = folderLabel,
                        sizeBytes = file.length(),
                        durationMs = 0L,
                        resolution = "",
                        location = if (isSdCard) StorageLocation.SD_CARD else StorageLocation.SAF_TREE,
                        dateModifiedSec = file.lastModified() / 1000L
                    )
                )
            }
        }
    }

    private fun isVideoFile(name: String, mimeType: String?): Boolean {
        if (mimeType != null && mimeType.startsWith("video/")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTENSIONS
    }

    suspend fun findMatchingLocalSubtitles(
        context: Context,
        videoTitle: String,
        videoFolderPath: String = "",
        videoFilePath: String = ""
    ): List<String> = withContext(Dispatchers.IO) {
        val scored = mutableListOf<Pair<Int, String>>()

        // 1. Direct filesystem scan in the exact same directory (works for internal + microSD with MANAGE_EXTERNAL_STORAGE)
        if (videoFilePath.isNotBlank()) {
            val parentDir = File(videoFilePath).parentFile
            val siblings = try {
                parentDir?.listFiles()
            } catch (_: Throwable) {
                null
            }
            if (siblings != null) {
                for (f in siblings) {
                    if (!f.isFile || f.name.startsWith(".")) continue
                    val score = io.iina.android.network.NetworkServerRepository
                        .subtitleMatchScore(videoTitle, f.name)
                    if (score > 0) {
                        scored.add(score to f.absolutePath)
                    }
                }
            }
        }

        // 2. Also check SAF saved folders
        val targetFolder = videoFolderPath.trim('/')
        val folders = getSavedFolders(context)
        for (folder in folders) {
            val root = DocumentFile.fromTreeUri(context, folder.treeUri) ?: continue
            scanMatchingSubtitles(
                dir = root,
                currentFolderLabel = folder.displayName,
                targetFolderPath = targetFolder,
                videoTitle = videoTitle,
                out = scored,
                maxDepth = 4
            )
        }
        scored
            .distinctBy { it.second }
            .sortedByDescending { it.first }
            .map { it.second }
    }

    suspend fun listAllLocalSubtitlesInSameFolder(videoFilePath: String): List<File> =
        withContext(Dispatchers.IO) {
            if (videoFilePath.isBlank()) return@withContext emptyList()
            val parentDir = File(videoFilePath).parentFile ?: return@withContext emptyList()
            val siblings = try {
                parentDir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return@withContext emptyList()
            siblings
                .filter {
                    it.isFile &&
                        !it.name.startsWith(".") &&
                        io.iina.android.network.NetworkServerRepository.isSubtitleFileName(it.name)
                }
                .sortedBy { it.name.lowercase() }
        }

    private fun scanMatchingSubtitles(
        dir: DocumentFile,
        currentFolderLabel: String,
        targetFolderPath: String,
        videoTitle: String,
        out: MutableList<Pair<Int, String>>,
        maxDepth: Int
    ) {
        if (maxDepth < 0) return
        val children = try {
            dir.listFiles()
        } catch (_: Exception) {
            emptyArray()
        }
        val inTargetFolder = targetFolderPath.isEmpty() ||
            currentFolderLabel.equals(targetFolderPath, ignoreCase = true)

        for (file in children) {
            val name = file.name ?: continue
            if (name.startsWith(".")) continue
            if (file.isDirectory) {
                scanMatchingSubtitles(
                    dir = file,
                    currentFolderLabel = "$currentFolderLabel/$name",
                    targetFolderPath = targetFolderPath,
                    videoTitle = videoTitle,
                    out = out,
                    maxDepth = maxDepth - 1
                )
            } else if (file.isFile && inTargetFolder) {
                val score = io.iina.android.network.NetworkServerRepository
                    .subtitleMatchScore(videoTitle, name)
                if (score > 0) {
                    out.add(score to file.uri.toString())
                }
            }
        }
    }
}
