package io.iina.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import io.iina.android.data.MediaSourceType
import io.iina.android.data.PlaybackHistoryRepository
import io.iina.android.data.SavedFolder
import io.iina.android.data.StorageLocation
import io.iina.android.data.VideoItem
import io.iina.android.data.VideoRepository
import io.iina.android.data.WatchHistoryEntry
import io.iina.android.network.LocalStreamServer
import io.iina.android.network.NetworkProtocol
import io.iina.android.network.NetworkServer
import io.iina.android.network.NetworkServerRepository
import io.iina.android.network.SmbClientHelper
import io.iina.android.network.WebDavClientHelper
import io.iina.android.player.PlayerActivity
import io.iina.android.ui.history.HistoryScreen
import io.iina.android.ui.library.LibraryScreen
import io.iina.android.ui.network.NetworkScreen
import io.iina.android.ui.theme.IinaTheme
import kotlinx.coroutines.launch

private enum class MainTab(val label: String) {
    LOCAL("本機影片"),
    NETWORK("網路串流"),
    HISTORY("觀看紀錄")
}

class MainActivity : ComponentActivity() {

    private var hasMediaPermission by mutableStateOf(false)
    private var hasAllFilesAccess by mutableStateOf(false)
    private var videos by mutableStateOf<List<VideoItem>>(emptyList())
    private var savedFolders by mutableStateOf<List<SavedFolder>>(emptyList())
    private var historyEntries by mutableStateOf<List<WatchHistoryEntry>>(emptyList())
    private var isLoading by mutableStateOf(false)
    private var refreshTrigger by mutableIntStateOf(0)
    private var historyRefreshTrigger by mutableIntStateOf(0)

    private val mediaPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMediaPermission = granted
        refreshTrigger++
    }

    private val openFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            val title = DocumentFile.fromSingleUri(this, uri)?.name ?: uri.lastPathSegment ?: "Video"
            launchPlayer(
                uri = uri,
                title = title,
                mediaKey = uri.toString(),
                sourceType = MediaSourceType.LOCAL,
                sourceLabel = "本機檔案"
            )
        }
    }

    private val openFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            VideoRepository.addSavedFolder(this, treeUri)
            refreshTrigger++
        }
    }

    override fun onResume() {
        super.onResume()
        hasAllFilesAccess = checkAllFilesAccess()
        historyRefreshTrigger++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasMediaPermission = checkMediaPermission()
        hasAllFilesAccess = checkAllFilesAccess()

        setContent {
            val scope = rememberCoroutineScope()
            var selectedTab by remember { mutableStateOf(MainTab.LOCAL) }

            LaunchedEffect(historyRefreshTrigger) {
                historyEntries = PlaybackHistoryRepository.getAllHistory(this@MainActivity)
            }

            LaunchedEffect(refreshTrigger, hasMediaPermission) {
                isLoading = true
                savedFolders = VideoRepository.getSavedFolders(this@MainActivity)
                val mediaStoreList = if (hasMediaPermission) {
                    VideoRepository.loadMediaStoreVideos(this@MainActivity)
                } else {
                    emptyList()
                }
                val safList = VideoRepository.loadVideosFromSafFolders(this@MainActivity)
                val seen = HashSet<String>()
                val merged = ArrayList<VideoItem>(mediaStoreList.size + safList.size)
                for (item in safList + mediaStoreList) {
                    if (seen.add(item.uri.toString())) {
                        merged.add(item)
                    }
                }
                videos = merged
                isLoading = false
            }

            IinaTheme {
                val isWideScreen = LocalConfiguration.current.screenWidthDp >= 600
                val contentSlot: @Composable (Modifier) -> Unit = { mod ->
                    Box(modifier = mod) {
                        when (selectedTab) {
                            MainTab.LOCAL -> {
                                LibraryScreen(
                                    videos = videos,
                                    savedFolders = savedFolders,
                                    hasMediaPermission = hasMediaPermission,
                                    hasAllFilesAccess = hasAllFilesAccess,
                                    isLoading = isLoading,
                                    onRequestMediaPermission = {
                                        requestPermissionLauncher.launch(mediaPermission)
                                    },
                                    onRequestAllFilesAccess = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                Uri.parse("package:$packageName")
                                            )
                                            runCatching { startActivity(intent) }.onFailure {
                                                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                            }
                                        }
                                    },
                                    onOpenFilePicker = {
                                        openFileLauncher.launch(
                                            arrayOf("video/*", "application/octet-stream", "*/*")
                                        )
                                    },
                                    onAddFolderPicker = {
                                        openFolderLauncher.launch(null)
                                    },
                                    onRemoveFolder = { uri ->
                                        scope.launch {
                                            VideoRepository.removeSavedFolder(this@MainActivity, uri)
                                            refreshTrigger++
                                        }
                                    },
                                    onRefresh = { refreshTrigger++ },
                                    onOpenVideo = { item ->
                                        scope.launch {
                                            val localSubs = VideoRepository
                                                .findMatchingLocalSubtitles(
                                                    context = this@MainActivity,
                                                    videoTitle = item.title,
                                                    videoFolderPath = item.folderName,
                                                    videoFilePath = item.filePath
                                                )
                                            val label = when (item.location) {
                                                StorageLocation.SD_CARD -> "microSD · ${item.folderName}"
                                                StorageLocation.SAF_TREE -> "資料夾 · ${item.folderName}"
                                                StorageLocation.INTERNAL -> "本機 · ${item.folderName}"
                                            }
                                            launchPlayer(
                                                uri = item.uri,
                                                title = item.title,
                                                mediaKey = item.uri.toString(),
                                                sourceType = MediaSourceType.LOCAL,
                                                sourceLabel = label,
                                                localFolderPath = item.folderName,
                                                localFilePath = item.filePath,
                                                subtitleUrls = localSubs
                                            )
                                        }
                                    }
                                )
                            }

                            MainTab.NETWORK -> {
                                NetworkScreen(
                                    onPlayRemoteFile = { server, entry ->
                                        scope.launch {
                                            playRemoteFile(server, entry.path, entry.name)
                                        }
                                    }
                                )
                            }

                            MainTab.HISTORY -> {
                                HistoryScreen(
                                    entries = historyEntries,
                                    onOpenEntry = { entry ->
                                        scope.launch {
                                            openHistoryEntry(entry)
                                        }
                                    },
                                    onDeleteEntry = { entry ->
                                        PlaybackHistoryRepository.removeEntry(this@MainActivity, entry.mediaKey)
                                        historyRefreshTrigger++
                                    },
                                    onClearAll = {
                                        PlaybackHistoryRepository.clearAll(this@MainActivity)
                                        historyRefreshTrigger++
                                    }
                                )
                            }
                        }
                    }
                }

                if (isWideScreen) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            NavigationRailItem(
                                selected = selectedTab == MainTab.LOCAL,
                                onClick = { selectedTab = MainTab.LOCAL },
                                icon = { Icon(Icons.Default.VideoLibrary, contentDescription = MainTab.LOCAL.label) },
                                label = { Text(MainTab.LOCAL.label) }
                            )
                            NavigationRailItem(
                                selected = selectedTab == MainTab.NETWORK,
                                onClick = { selectedTab = MainTab.NETWORK },
                                icon = { Icon(Icons.Default.Cloud, contentDescription = MainTab.NETWORK.label) },
                                label = { Text(MainTab.NETWORK.label) }
                            )
                            NavigationRailItem(
                                selected = selectedTab == MainTab.HISTORY,
                                onClick = {
                                    selectedTab = MainTab.HISTORY
                                    historyRefreshTrigger++
                                },
                                icon = { Icon(Icons.Default.History, contentDescription = MainTab.HISTORY.label) },
                                label = { Text(MainTab.HISTORY.label) }
                            )
                        }
                        contentSlot(Modifier.weight(1f))
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        contentSlot(Modifier.weight(1f))
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            NavigationBarItem(
                                selected = selectedTab == MainTab.LOCAL,
                                onClick = { selectedTab = MainTab.LOCAL },
                                icon = { Icon(Icons.Default.VideoLibrary, contentDescription = MainTab.LOCAL.label) },
                                label = { Text(MainTab.LOCAL.label) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.NETWORK,
                                onClick = { selectedTab = MainTab.NETWORK },
                                icon = { Icon(Icons.Default.Cloud, contentDescription = MainTab.NETWORK.label) },
                                label = { Text(MainTab.NETWORK.label) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.HISTORY,
                                onClick = {
                                    selectedTab = MainTab.HISTORY
                                    historyRefreshTrigger++
                                },
                                icon = { Icon(Icons.Default.History, contentDescription = MainTab.HISTORY.label) },
                                label = { Text(MainTab.HISTORY.label) }
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun playRemoteFile(server: NetworkServer, remotePath: String, fileName: String) {
        val streamUrl = LocalStreamServer.registerStream(
            server = server,
            remotePath = remotePath,
            fileName = fileName
        )
        val remoteSubs = when (server.protocol) {
            NetworkProtocol.SMB -> SmbClientHelper.findMatchingSubtitles(server, remotePath)
            NetworkProtocol.WEBDAV -> WebDavClientHelper.findMatchingSubtitles(server, remotePath)
        }.map { sub ->
            LocalStreamServer.registerStream(
                server = server,
                remotePath = sub.path,
                fileName = sub.name
            )
        }
        launchPlayer(
            uri = Uri.parse(streamUrl),
            title = fileName,
            mediaKey = "${server.id}:$remotePath",
            sourceType = MediaSourceType.NETWORK,
            sourceLabel = "${server.protocol.label} · ${server.name}",
            serverId = server.id,
            remotePath = remotePath,
            subtitleUrls = remoteSubs
        )
    }

    private suspend fun openHistoryEntry(entry: WatchHistoryEntry) {
        when (entry.sourceType) {
            MediaSourceType.LOCAL -> {
                val uriStr = entry.localUri.ifBlank { entry.mediaKey }
                val uri = Uri.parse(uriStr)
                val matchedVideo = videos.firstOrNull { it.uri.toString() == uriStr }
                val folderPath = matchedVideo?.folderName.orEmpty()
                val filePath = matchedVideo?.filePath.orEmpty()
                val localSubs = VideoRepository.findMatchingLocalSubtitles(
                    context = this,
                    videoTitle = entry.title,
                    videoFolderPath = folderPath,
                    videoFilePath = filePath
                )
                launchPlayer(
                    uri = uri,
                    title = entry.title,
                    mediaKey = entry.mediaKey,
                    sourceType = MediaSourceType.LOCAL,
                    sourceLabel = entry.sourceLabel,
                    localFolderPath = folderPath,
                    localFilePath = filePath,
                    subtitleUrls = localSubs
                )
            }

            MediaSourceType.NETWORK -> {
                val server = NetworkServerRepository.loadServers(this)
                    .firstOrNull { it.id == entry.serverId }
                if (server == null) {
                    Toast.makeText(
                        this,
                        "找不到對應的伺服器（可能已被刪除）：${entry.sourceLabel}",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                playRemoteFile(server, entry.remotePath, entry.title)
            }
        }
    }

    private fun checkMediaPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, mediaPermission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun checkAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun launchPlayer(
        uri: Uri,
        title: String,
        mediaKey: String = uri.toString(),
        sourceType: MediaSourceType = MediaSourceType.LOCAL,
        sourceLabel: String = "本機",
        localFolderPath: String = "",
        localFilePath: String = "",
        serverId: String = "",
        remotePath: String = "",
        subtitleUrls: List<String> = emptyList()
    ) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            data = uri
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_MEDIA_KEY, mediaKey)
            putExtra(PlayerActivity.EXTRA_SOURCE_TYPE, sourceType.name)
            putExtra(PlayerActivity.EXTRA_SOURCE_LABEL, sourceLabel)
            putExtra(PlayerActivity.EXTRA_LOCAL_FOLDER_PATH, localFolderPath)
            putExtra(PlayerActivity.EXTRA_LOCAL_FILE_PATH, localFilePath)
            putExtra(PlayerActivity.EXTRA_SERVER_ID, serverId)
            putExtra(PlayerActivity.EXTRA_REMOTE_PATH, remotePath)
            if (subtitleUrls.isNotEmpty()) {
                putStringArrayListExtra(PlayerActivity.EXTRA_SUBTITLE_URLS, ArrayList(subtitleUrls))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }
}
