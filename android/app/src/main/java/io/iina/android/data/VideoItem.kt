package io.iina.android.data

import android.net.Uri

enum class StorageLocation {
    INTERNAL,
    SD_CARD,
    SAF_TREE
}

data class VideoItem(
    val uri: Uri,
    val title: String,
    val folderName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val resolution: String,
    val location: StorageLocation,
    val dateModifiedSec: Long,
    val filePath: String = ""
)

data class SavedFolder(
    val treeUri: Uri,
    val displayName: String,
    val isSdCard: Boolean
)
