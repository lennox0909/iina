package io.iina.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import io.iina.android.data.SavedFolder
import io.iina.android.data.VideoItem
import io.iina.android.data.VideoRepository
import io.iina.android.network.LocalStreamServer
import io.iina.android.player.PlayerActivity
import io.iina.android.ui.library.LibraryScreen
import io.iina.android.ui.network.NetworkScreen
import io.iina.android.ui.theme.IinaTheme
import kotlinx.coroutines.launch

private enum class MainTab(val label: String) {
    LOCAL("本機影片"),
    NETWORK("網路串流")
}

class MainActivity : ComponentActivity() {

    private var hasMediaPermission by mutableStateOf(false)
    private var videos by mutableStateOf<List<VideoItem>>(emptyList())
    private var savedFolders by mutableStateOf<List<SavedFolder>>(emptyList())
    private var isLoading by mutableStateOf(false)
    private var refreshTrigger by mutableIntStateOf(0)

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
            launchPlayer(uri, title)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasMediaPermission = checkMediaPermission()

        setContent {
            val scope = rememberCoroutineScope()
            var selectedTab by remember { mutableStateOf(MainTab.LOCAL) }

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
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        when (selectedTab) {
                            MainTab.LOCAL -> {
                                LibraryScreen(
                                    videos = videos,
                                    savedFolders = savedFolders,
                                    hasMediaPermission = hasMediaPermission,
                                    isLoading = isLoading,
                                    onRequestMediaPermission = {
                                        requestPermissionLauncher.launch(mediaPermission)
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
                                    onOpenVideo = { item -> launchPlayer(item.uri, item.title) }
                                )
                            }

                            MainTab.NETWORK -> {
                                NetworkScreen(
                                    onPlayRemoteFile = { server, entry ->
                                        val streamUrl = LocalStreamServer.registerStream(
                                            server = server,
                                            remotePath = entry.path,
                                            fileName = entry.name
                                        )
                                        launchPlayer(Uri.parse(streamUrl), entry.name)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun checkMediaPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, mediaPermission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun launchPlayer(uri: Uri, title: String) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            data = uri
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }
}
