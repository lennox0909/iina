package io.iina.android.ui.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.iina.android.data.SavedFolder
import io.iina.android.data.StorageLocation
import io.iina.android.data.VideoItem
import java.util.Locale

private enum class LibraryFilter(val label: String) {
    ALL("全部"),
    INTERNAL("內部儲存空間"),
    SD_CARD("microSD 卡"),
    SAF("已新增資料夾")
}

private data class FolderNode(
    val name: String,
    val fullPath: String,
    val videoCount: Int,
    val location: StorageLocation
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    videos: List<VideoItem>,
    savedFolders: List<SavedFolder>,
    hasMediaPermission: Boolean,
    hasAllFilesAccess: Boolean,
    isLoading: Boolean,
    onRequestMediaPermission: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onAddFolderPicker: () -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onRefresh: () -> Unit,
    onOpenVideo: (VideoItem) -> Unit
) {
    var selectedFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var currentFolderPath by remember { mutableStateOf("") }
    val isCompact = LocalConfiguration.current.screenWidthDp < 600

    BackHandler(enabled = currentFolderPath.isNotEmpty()) {
        currentFolderPath = currentFolderPath.substringBeforeLast('/', "")
    }

    val filteredVideos = remember(videos, selectedFilter) {
        when (selectedFilter) {
            LibraryFilter.ALL -> videos
            LibraryFilter.INTERNAL -> videos.filter { it.location == StorageLocation.INTERNAL }
            LibraryFilter.SD_CARD -> videos.filter { it.location == StorageLocation.SD_CARD }
            LibraryFilter.SAF -> videos.filter {
                it.location == StorageLocation.SAF_TREE || it.location == StorageLocation.SD_CARD
            }
        }
    }

    // Build immediate child folders and direct videos for currentFolderPath
    val (childFolders, directVideos) = remember(filteredVideos, currentFolderPath) {
        val folderStats = LinkedHashMap<String, Pair<Int, StorageLocation>>()
        val direct = mutableListOf<VideoItem>()

        for (video in filteredVideos) {
            val vPath = video.folderName.trim('/')
            if (currentFolderPath.isEmpty()) {
                if (vPath.isEmpty()) {
                    direct.add(video)
                } else {
                    val topSeg = vPath.substringBefore('/')
                    val prev = folderStats[topSeg]
                    folderStats[topSeg] = Pair((prev?.first ?: 0) + 1, prev?.second ?: video.location)
                }
            } else {
                if (vPath == currentFolderPath) {
                    direct.add(video)
                } else if (vPath.startsWith("$currentFolderPath/")) {
                    val remainder = vPath.removePrefix("$currentFolderPath/")
                    val nextSeg = remainder.substringBefore('/')
                    val childFull = "$currentFolderPath/$nextSeg"
                    val prev = folderStats[childFull]
                    folderStats[childFull] = Pair((prev?.first ?: 0) + 1, prev?.second ?: video.location)
                }
            }
        }

        val folders = folderStats.entries.map { (fullPath, stat) ->
            FolderNode(
                name = fullPath.substringAfterLast('/'),
                fullPath = fullPath,
                videoCount = stat.first,
                location = stat.second
            )
        }.sortedBy { it.name.lowercase() }

        val sortedVideos = direct.sortedBy { it.title.lowercase() }
        folders to sortedVideos
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (currentFolderPath.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                currentFolderPath = currentFolderPath.substringBeforeLast('/', "")
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上層資料夾")
                        }
                    }
                },
                title = {
                    if (currentFolderPath.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "IINA-Leno",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "libmpv",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        Column {
                            Text(
                                text = currentFolderPath.substringAfterLast('/'),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "/$currentFolderPath",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    if (isCompact) {
                        IconButton(onClick = onOpenFilePicker) {
                            Icon(Icons.Default.FolderOpen, contentDescription = "開啟檔案")
                        }
                        IconButton(onClick = onAddFolderPicker) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "新增資料夾 / SD卡")
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onOpenFilePicker,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("開啟檔案")
                        }
                        Button(
                            onClick = onAddFolderPicker,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("新增資料夾 / SD卡")
                        }
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = if (isCompact) 12.dp else 16.dp)
        ) {
            if (!hasMediaPermission && currentFolderPath.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    if (isCompact) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Text(
                                text = "授予影片讀取權限以自動掃描本機與 SD 卡影片",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "不授權也可直接點右上角圖示開啟檔案或新增資料夾。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = onRequestMediaPermission) {
                                Text("授權掃描")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "授予影片讀取權限以自動掃描本機與 microSD 影片庫",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "即使不授權，也可直接使用右上角「開啟檔案」或「新增資料夾 / SD卡」瀏覽任意目錄。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Button(onClick = onRequestMediaPermission) {
                                Text("授權掃描")
                            }
                        }
                    }
                }
            } else if (!hasAllFilesAccess && currentFolderPath.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    if (isCompact) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Text(
                                text = "建議開啟「所有檔案存取權」以自動載入字幕",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Android 13+ 需要此權限才能讀取影片旁的 .srt / .ass 字幕檔。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = onRequestAllFilesAccess) {
                                Text("前往授權")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "建議開啟「所有檔案存取權」以自動載入同資料夾字幕",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Android 13+ 需要此權限才能讀取本機與 microSD 卡中影片旁的 .srt / .ass 字幕檔。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Button(onClick = onRequestAllFilesAccess) {
                                Text("前往授權")
                            }
                        }
                    }
                }
            }

            val summary = buildList {
                if (childFolders.isNotEmpty()) add("${childFolders.size} 個資料夾")
                if (directVideos.isNotEmpty()) add("${directVideos.size} 部影片")
            }.joinToString(" · ")

            if (isCompact) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    items(LibraryFilter.entries) { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = {
                                selectedFilter = filter
                                currentFolderPath = ""
                            },
                            label = { Text(filter.label, maxLines = 1) }
                        )
                    }
                }
                Text(
                    text = summary.ifEmpty { "0 部影片" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LibraryFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = {
                                selectedFilter = filter
                                currentFolderPath = ""
                            },
                            label = { Text(filter.label) }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = summary.ifEmpty { "0 部影片" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (savedFolders.isNotEmpty() && currentFolderPath.isEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    items(savedFolders, key = { it.treeUri.toString() }) { folder ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { currentFolderPath = folder.displayName }
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (folder.isSdCard) Icons.Default.SdStorage else Icons.Default.Storage,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = folder.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { onRemoveFolder(folder.treeUri) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "移除資料夾",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            when {
                isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                childFolders.isEmpty() && directVideos.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Default.Movie,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "目前資料夾沒有影片檔案",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "請點選右上角「開啟檔案」或「新增資料夾 / SD卡」選擇本機或 microSD 中的影片（支援 MKV / MP4 / TS / M2TS 等格式）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 280.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(childFolders, key = { "folder:${it.fullPath}" }) { folder ->
                            FolderCard(
                                folder = folder,
                                onClick = { currentFolderPath = folder.fullPath }
                            )
                        }
                        items(directVideos, key = { "video:${it.uri}" }) { video ->
                            VideoCard(video = video, onClick = { onOpenVideo(video) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCard(
    folder: FolderNode,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF3A4458).copy(alpha = 0.5f))
            ) {
                Icon(
                    Icons.Default.Folder,
                    contentDescription = null,
                    tint = Color(0xFFFFCA62)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StorageBadge(folder.location)
                    Text(
                        text = "${folder.videoCount} 部影片",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoCard(
    video: VideoItem,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                ) {
                    Icon(
                        Icons.Default.Movie,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))

            val metaParts = buildList {
                if (video.durationMs > 0) add(formatDurationMs(video.durationMs))
                if (video.resolution.isNotEmpty()) add(video.resolution)
                if (video.sizeBytes > 0) add(formatFileSize(video.sizeBytes))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StorageBadge(video.location)
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageBadge(location: StorageLocation) {
    val badgeText = when (location) {
        StorageLocation.SD_CARD -> "microSD"
        StorageLocation.SAF_TREE -> "資料夾"
        StorageLocation.INTERNAL -> "本機"
    }
    val badgeColor = if (location == StorageLocation.SD_CARD) {
        Color(0xFF2EA043)
    } else {
        MaterialTheme.colorScheme.primary
    }
    Text(
        text = badgeText,
        style = MaterialTheme.typography.labelSmall,
        color = badgeColor,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(badgeColor.copy(alpha = 0.15f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

private fun formatFileSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    val kb = bytes / 1024.0
    return String.format(Locale.US, "%.0f KB", kb)
}
