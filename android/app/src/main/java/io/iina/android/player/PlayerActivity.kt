package io.iina.android.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Rational
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenLockRotation
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import io.iina.android.data.MediaSourceType
import io.iina.android.data.PlaybackHistoryRepository
import io.iina.android.data.PlaybackSettings
import io.iina.android.data.VideoRepository
import java.io.File
import io.iina.android.mpv.AspectMode
import io.iina.android.mpv.MediaTrack
import io.iina.android.mpv.MpvPlayer
import io.iina.android.network.LocalStreamServer
import io.iina.android.network.NetworkProtocol
import io.iina.android.network.NetworkServerRepository
import io.iina.android.network.RemoteEntry
import io.iina.android.network.SmbClientHelper
import io.iina.android.network.WebDavClientHelper
import io.iina.android.ui.theme.IinaTheme
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_MEDIA_KEY = "extra_media_key"
        const val EXTRA_SUBTITLE_URLS = "extra_subtitle_urls"
        const val EXTRA_SOURCE_TYPE = "extra_source_type"
        const val EXTRA_SOURCE_LABEL = "extra_source_label"
        const val EXTRA_LOCAL_FOLDER_PATH = "extra_local_folder_path"
        const val EXTRA_LOCAL_FILE_PATH = "extra_local_file_path"
        const val EXTRA_SERVER_ID = "extra_server_id"
        const val EXTRA_REMOTE_PATH = "extra_remote_path"
    }

    private val player = MpvPlayer()
    private var mediaUri: Uri? = null
    private var mediaTitle: String = "IINA-Leno"
    private var mediaKey: String = ""
    private var sourceType: MediaSourceType = MediaSourceType.LOCAL
    private var sourceLabel: String = "本機"
    private var localFolderPath: String = ""
    private var localFilePath: String = ""
    private var serverId: String = ""
    private var remotePath: String = ""
    private var pendingAutoSubtitles: List<String> = emptyList()
    private var currentSettings: PlaybackSettings = PlaybackSettings()
    private var mediaLoaded = false
    private var autoSubtitlesLoaded = false
    private var isInPip by mutableStateOf(false)
    private var isRotationLocked by mutableStateOf(false)
    private var subtitleRefreshTick by mutableIntStateOf(0)
    private var pickingForSecondarySub: Boolean = false
    private var remoteFolderSubtitles by mutableStateOf<List<RemoteEntry>>(emptyList())
    private var localFolderSubtitles by mutableStateOf<List<File>>(emptyList())
    private var isLoadingRemoteSubs by mutableStateOf(false)
    private var showRemoteSubPicker by mutableStateOf(false)
    private var showLocalSubPicker by mutableStateOf(false)

    private val pickSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri: Uri? = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            val ok = if (pickingForSecondarySub) {
                val added = player.addSubtitleUri(this, uri, select = false)
                if (added) {
                    val latestSubId = player.getTracks()
                        .filter { it.type == "sub" }
                        .maxOfOrNull { it.id } ?: 0
                    if (latestSubId > 0) {
                        player.selectSecondarySubtitleTrack(latestSubId)
                    }
                }
                added
            } else {
                player.addSubtitleUri(this, uri, select = true)
            }
            if (ok) {
                currentSettings = currentSettings.copy(
                    externalSubtitleUri = if (!pickingForSecondarySub) uri.toString() else currentSettings.externalSubtitleUri,
                    subtitleTrackId = player.getSelectedSubtitleTrackId(),
                    secondarySubtitleTrackId = player.getSelectedSecondarySubtitleTrackId()
                )
                saveWatchHistory(player.getPositionSec(), player.getDurationSec())
                subtitleRefreshTick++
                Toast.makeText(
                    this,
                    if (pickingForSecondarySub) "已載入外掛副字幕" else "已載入外掛主字幕",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(this, "載入外掛字幕失敗", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        mediaUri = intent?.data
        mediaKey = intent?.getStringExtra(EXTRA_MEDIA_KEY) ?: mediaUri?.toString().orEmpty()
        pendingAutoSubtitles = intent?.getStringArrayListExtra(EXTRA_SUBTITLE_URLS) ?: emptyList()
        sourceType = runCatching {
            MediaSourceType.valueOf(intent?.getStringExtra(EXTRA_SOURCE_TYPE) ?: MediaSourceType.LOCAL.name)
        }.getOrDefault(MediaSourceType.LOCAL)
        sourceLabel = intent?.getStringExtra(EXTRA_SOURCE_LABEL)
            ?: if (sourceType == MediaSourceType.NETWORK) "NAS" else "本機"
        localFolderPath = intent?.getStringExtra(EXTRA_LOCAL_FOLDER_PATH).orEmpty()
        localFilePath = intent?.getStringExtra(EXTRA_LOCAL_FILE_PATH).orEmpty()
        serverId = intent?.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        remotePath = intent?.getStringExtra(EXTRA_REMOTE_PATH).orEmpty()

        val title = intent?.getStringExtra(EXTRA_TITLE)
            ?: mediaUri?.let { DocumentFile.fromSingleUri(this, it)?.name }
            ?: mediaUri?.lastPathSegment
            ?: "IINA-Leno"
        mediaTitle = title

        val savedEntry = PlaybackHistoryRepository.getEntry(this, mediaKey)
        val savedResumeSec = PlaybackHistoryRepository.getResumePositionSec(this, mediaKey)
        currentSettings = savedEntry?.settings ?: PlaybackSettings()

        // Restore saved brightness, volume, and screen orientation/lock
        if (currentSettings.brightness in 0.01f..1.0f) {
            applyWindowBrightness(window, currentSettings.brightness)
        }
        if (currentSettings.volumePercent in 0..100) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val targetVol = ((currentSettings.volumePercent / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0) }
        }
        isRotationLocked = currentSettings.rotationLocked
        if (currentSettings.orientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            requestedOrientation = currentSettings.orientation
        }

        val initialized = try {
            player.createAndInitialize(this)
        } catch (e: Throwable) {
            Toast.makeText(this, "播放核心初始化失敗：${e.message}", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        if (!initialized) {
            Toast.makeText(this, "無法啟動 libmpv 播放核心", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        if (savedResumeSec >= 5.0) {
            Toast.makeText(this, "已從 ${formatSec(savedResumeSec)} 繼續播放", Toast.LENGTH_SHORT).show()
        }

        setContent {
            IinaTheme {
                PlayerScreen(
                    title = title,
                    window = window,
                    player = player,
                    initialSettings = currentSettings,
                    isInPipMode = isInPip,
                    isRotationLocked = isRotationLocked,
                    subtitleRefreshTick = subtitleRefreshTick,
                    onSurfaceAvailable = { holder ->
                        player.attachSurface(holder.surface)
                        val frame = holder.surfaceFrame
                        if (frame != null && frame.width() > 0 && frame.height() > 0) {
                            player.setSurfaceSize(frame.width(), frame.height())
                        }
                        if (!mediaLoaded) {
                            mediaUri?.let { uri ->
                                try {
                                    mediaLoaded = player.loadUri(this, uri, savedResumeSec)
                                    if (!mediaLoaded) {
                                        Toast.makeText(this, "無法開啟此影片檔案", Toast.LENGTH_LONG).show()
                                    }
                                } catch (e: Throwable) {
                                    Toast.makeText(this, "讀取影片失敗：${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    onSurfaceChanged = { w, h ->
                        player.setSurfaceSize(w, h)
                    },
                    onSurfaceDestroyed = {
                        player.detachSurface()
                    },
                    onPlaybackReady = {
                        if (!autoSubtitlesLoaded) {
                            autoSubtitlesLoaded = true
                            val hasSavedSubChoice = currentSettings.subtitleTrackId >= 0
                            pendingAutoSubtitles.forEachIndexed { idx, subStr ->
                                val parsed = Uri.parse(subStr)
                                val autoSelect = !hasSavedSubChoice && idx == 0
                                if (parsed.scheme == "content") {
                                    player.addSubtitleUri(this, parsed, select = autoSelect)
                                } else {
                                    player.addSubtitlePathOrUrl(subStr, select = autoSelect)
                                }
                            }
                            if (currentSettings.externalSubtitleUri.isNotBlank()) {
                                val extUri = Uri.parse(currentSettings.externalSubtitleUri)
                                player.addSubtitleUri(this, extUri, select = !hasSavedSubChoice)
                            }
                            // Restore all saved per-video settings
                            player.setSpeed(currentSettings.playbackSpeed)
                            player.setAspectMode(currentSettings.aspectMode)
                            player.setSubScale(currentSettings.subScale)
                            player.setSubDelay(currentSettings.subDelaySec)
                            if (currentSettings.audioTrackId >= 0) {
                                player.selectAudioTrack(currentSettings.audioTrackId)
                            }
                            if (currentSettings.subtitleTrackId >= 0) {
                                player.selectSubtitleTrack(currentSettings.subtitleTrackId)
                            }
                            if (currentSettings.secondarySubtitleTrackId >= 0) {
                                player.selectSecondarySubtitleTrack(currentSettings.secondarySubtitleTrackId)
                            }
                            subtitleRefreshTick++
                        }
                        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
                        updateAutoPipParams()
                    },
                    onSettingsChanged = { updated ->
                        currentSettings = updated.copy(
                            externalSubtitleUri = currentSettings.externalSubtitleUri,
                            orientation = currentSettings.orientation,
                            rotationLocked = isRotationLocked
                        )
                        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
                    },
                    onSaveProgress = { pos, dur ->
                        saveWatchHistory(pos, dur)
                        updateAutoPipParams()
                    },
                    onPickExternalSubtitle = { forSecondary ->
                        pickingForSecondarySub = forSecondary
                        if (sourceType == MediaSourceType.NETWORK && serverId.isNotBlank()) {
                            openRemoteSubtitlePicker()
                        } else if (localFilePath.isNotBlank()) {
                            openLocalSameFolderSubtitlePicker()
                        } else {
                            launchLocalSubtitlePicker()
                        }
                    },
                    onRotateScreen = { toggleScreenOrientation() },
                    onToggleRotationLock = { toggleRotationLock() },
                    onEnterPip = { enterPipNow() },
                    onBack = { finish() }
                )

                if (showLocalSubPicker) {
                    val folderLabel = File(localFilePath).parentFile?.name ?: localFolderPath
                    AlertDialog(
                        onDismissRequest = { showLocalSubPicker = false },
                        title = {
                            Text(
                                if (pickingForSecondarySub) "同資料夾副字幕（$folderLabel）"
                                else "同資料夾主字幕（$folderLabel）"
                            )
                        },
                        text = {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                OutlinedButton(
                                    onClick = {
                                        showLocalSubPicker = false
                                        launchLocalSubtitlePicker()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("開啟系統檔案挑選器（同資料夾）")
                                }
                                Spacer(Modifier.height(10.dp))
                                if (localFolderSubtitles.isEmpty()) {
                                    Text(
                                        "此資料夾中未找到 .srt / .ass / .sup 字幕檔（若尚未授權「所有檔案存取權」，可點上方系統檔案挑選器或於主頁授權）。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    localFolderSubtitles.forEach { file ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    showLocalSubPicker = false
                                                    loadLocalSubtitleFile(file)
                                                }
                                                .padding(vertical = 8.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Subtitles,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showLocalSubPicker = false }) { Text("關閉") }
                        }
                    )
                }

                if (showRemoteSubPicker) {
                    AlertDialog(
                        onDismissRequest = { showRemoteSubPicker = false },
                        title = {
                            Text(if (pickingForSecondarySub) "選擇同資料夾 NAS 副字幕" else "選擇同資料夾 NAS 主字幕")
                        },
                        text = {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                OutlinedButton(
                                    onClick = {
                                        showRemoteSubPicker = false
                                        launchLocalSubtitlePicker()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("改從本機檔案挑選…")
                                }
                                Spacer(Modifier.height(10.dp))
                                when {
                                    isLoadingRemoteSubs -> {
                                        Text("正在讀取同資料夾字幕清單…", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    remoteFolderSubtitles.isEmpty() -> {
                                        Text(
                                            "此 NAS 資料夾中沒有找到 .srt / .ass / .sup 等字幕檔。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    else -> {
                                        remoteFolderSubtitles.forEach { entry ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        showRemoteSubPicker = false
                                                        loadRemoteSubtitle(entry)
                                                    }
                                                    .padding(vertical = 8.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Subtitles,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Text(entry.name, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showRemoteSubPicker = false }) { Text("關閉") }
                        }
                    )
                }
            }
        }
    }

    private fun resolveInitialSubtitleFolderUri(): Uri? {
        // 1. Best: exact filesystem path (handles BOTH internal /storage/emulated/0/... AND microSD /storage/XXXX-XXXX/...)
        if (localFilePath.isNotBlank()) {
            val parentPath = File(localFilePath).parent.orEmpty()
            val docId = when {
                parentPath.startsWith("/storage/emulated/0/") ->
                    "primary:${parentPath.removePrefix("/storage/emulated/0/")}"
                parentPath == "/storage/emulated/0" ->
                    "primary:"
                parentPath.startsWith("/storage/") -> {
                    val rest = parentPath.removePrefix("/storage/")
                    val volumeUuid = rest.substringBefore('/')
                    val rel = rest.substringAfter('/', "")
                    "$volumeUuid:$rel"
                }
                else -> null
            }
            if (docId != null) {
                return DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    docId
                )
            }
        }

        // 2. SAF document URI (strip filename from docId)
        val uri = mediaUri
        if (uri != null && uri.authority == "com.android.externalstorage.documents") {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            if (!docId.isNullOrBlank()) {
                val colonIdx = docId.indexOf(':')
                if (colonIdx > 0) {
                    val root = docId.substring(0, colonIdx)
                    val rel = docId.substring(colonIdx + 1)
                    val parentRel = if (rel.contains('/')) rel.substringBeforeLast('/') else ""
                    return DocumentsContract.buildDocumentUri(uri.authority, "$root:$parentRel")
                }
            }
            return uri
        }

        // 3. Fallback: relative folder path on primary storage
        val cleanFolder = localFolderPath.trim('/')
        if (cleanFolder.isNotEmpty()) {
            return DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:$cleanFolder"
            )
        }
        return uri
    }

    private fun openLocalSameFolderSubtitlePicker() {
        lifecycleScope.launch {
            val subs = VideoRepository.listAllLocalSubtitlesInSameFolder(localFilePath)
            if (subs.isNotEmpty()) {
                localFolderSubtitles = subs
                showLocalSubPicker = true
            } else {
                // Directly open system picker pre-positioned at the exact video folder (internal or microSD)
                launchLocalSubtitlePicker()
            }
        }
    }

    private fun loadLocalSubtitleFile(file: File) {
        val ok = if (pickingForSecondarySub) {
            val added = player.addSubtitlePathOrUrl(file.absolutePath, select = false)
            if (added) {
                val latestSubId = player.getTracks()
                    .filter { it.type == "sub" }
                    .maxOfOrNull { it.id } ?: 0
                if (latestSubId > 0) {
                    player.selectSecondarySubtitleTrack(latestSubId)
                }
            }
            added
        } else {
            player.addSubtitlePathOrUrl(file.absolutePath, select = true)
        }
        if (ok) {
            currentSettings = currentSettings.copy(
                subtitleTrackId = player.getSelectedSubtitleTrackId(),
                secondarySubtitleTrackId = player.getSelectedSecondarySubtitleTrackId()
            )
            saveWatchHistory(player.getPositionSec(), player.getDurationSec())
            subtitleRefreshTick++
            Toast.makeText(
                this,
                if (pickingForSecondarySub) "已載入副字幕：${file.name}" else "已載入主字幕：${file.name}",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "載入字幕失敗", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchLocalSubtitlePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                resolveInitialSubtitleFolderUri()?.let { initialUri ->
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
                }
            }
        }
        pickSubtitleLauncher.launch(intent)
    }

    private fun openRemoteSubtitlePicker() {
        val server = NetworkServerRepository.loadServers(this).firstOrNull { it.id == serverId }
        if (server == null) {
            launchLocalSubtitlePicker()
            return
        }
        showRemoteSubPicker = true
        isLoadingRemoteSubs = true
        remoteFolderSubtitles = emptyList()
        lifecycleScope.launch {
            remoteFolderSubtitles = when (server.protocol) {
                NetworkProtocol.SMB -> SmbClientHelper.listAllSubtitlesInSameFolder(server, remotePath)
                NetworkProtocol.WEBDAV -> WebDavClientHelper.listAllSubtitlesInSameFolder(server, remotePath)
            }
            isLoadingRemoteSubs = false
        }
    }

    private fun loadRemoteSubtitle(entry: RemoteEntry) {
        val server = NetworkServerRepository.loadServers(this).firstOrNull { it.id == serverId } ?: return
        val subUrl = LocalStreamServer.registerStream(server, entry.path, entry.name)
        val ok = if (pickingForSecondarySub) {
            val added = player.addSubtitlePathOrUrl(subUrl, select = false)
            if (added) {
                val latestSubId = player.getTracks()
                    .filter { it.type == "sub" }
                    .maxOfOrNull { it.id } ?: 0
                if (latestSubId > 0) {
                    player.selectSecondarySubtitleTrack(latestSubId)
                }
            }
            added
        } else {
            player.addSubtitlePathOrUrl(subUrl, select = true)
        }
        if (ok) {
            currentSettings = currentSettings.copy(
                subtitleTrackId = player.getSelectedSubtitleTrackId(),
                secondarySubtitleTrackId = player.getSelectedSecondarySubtitleTrackId()
            )
            saveWatchHistory(player.getPositionSec(), player.getDurationSec())
            subtitleRefreshTick++
            Toast.makeText(
                this,
                if (pickingForSecondarySub) "已載入 NAS 副字幕：${entry.name}" else "已載入 NAS 主字幕：${entry.name}",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "載入 NAS 字幕失敗", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
        if (!isInPictureInPictureMode) {
            hideSystemBars()
        }
    }

    override fun onPause() {
        super.onPause()
        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
        if (!isInPictureInPictureMode) {
            player.setPaused(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
        player.destroy()
    }

    private fun saveWatchHistory(posSec: Double, durSec: Double) {
        if (mediaKey.isBlank()) return
        val liveAid = player.getSelectedAudioTrackId()
        val liveSid = player.getSelectedSubtitleTrackId()
        val liveSecSid = player.getSelectedSecondarySubtitleTrackId()
        val finalSettings = currentSettings.copy(
            audioTrackId = if (liveAid >= 0) liveAid else currentSettings.audioTrackId,
            subtitleTrackId = if (liveSid >= 0) liveSid else currentSettings.subtitleTrackId,
            secondarySubtitleTrackId = if (liveSecSid >= 0) liveSecSid else currentSettings.secondarySubtitleTrackId
        )
        currentSettings = finalSettings
        PlaybackHistoryRepository.saveEntry(
            context = this,
            mediaKey = mediaKey,
            title = mediaTitle,
            sourceType = sourceType,
            sourceLabel = sourceLabel,
            localUri = if (sourceType == MediaSourceType.LOCAL) mediaUri?.toString().orEmpty() else "",
            serverId = serverId,
            remotePath = remotePath,
            positionSec = posSec,
            durationSec = durSec,
            settings = finalSettings
        )
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val w = player.getVideoWidth()
        val h = player.getVideoHeight()
        val builder = PictureInPictureParams.Builder()
        if (w > 0 && h > 0) {
            val ratio = w.toFloat() / h.toFloat()
            val clampedRatio = when {
                ratio < 0.5f -> Rational(1, 2)
                ratio > 2.35f -> Rational(235, 100)
                else -> Rational(w, h)
            }
            builder.setAspectRatio(clampedRatio)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(!player.isPaused() && player.getDurationSec() > 0.0)
        }
        return builder.build()
    }

    private fun updateAutoPipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            buildPipParams()?.let { params ->
                runCatching { setPictureInPictureParams(params) }
            }
        }
    }

    private fun enterPipNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            buildPipParams()?.let { params ->
                runCatching { enterPictureInPictureMode(params) }
            }
        } else {
            Toast.makeText(this, "畫中畫需要 Android 8.0 以上系統", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleScreenOrientation(): String {
        val isCurrentlyLandscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val nextOrientation: Int
        val msg: String
        if (isCurrentlyLandscape) {
            nextOrientation = if (isRotationLocked) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            msg = "已切換為直向"
        } else {
            nextOrientation = if (isRotationLocked) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            msg = "已切換為橫向"
        }
        requestedOrientation = nextOrientation
        currentSettings = currentSettings.copy(
            orientation = nextOrientation,
            rotationLocked = isRotationLocked
        )
        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
        return msg
    }

    private fun toggleRotationLock(): String {
        isRotationLocked = !isRotationLocked
        val nextOrientation = if (isRotationLocked) {
            // Persist explicit current orientation so reopening restores the exact locked side
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
            } else {
                ActivityInfo.SCREEN_ORIENTATION_LOCKED
            }
        } else {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
        val persistedOrientation = if (isRotationLocked) {
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        } else {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
        requestedOrientation = nextOrientation
        currentSettings = currentSettings.copy(
            orientation = persistedOrientation,
            rotationLocked = isRotationLocked
        )
        saveWatchHistory(player.getPositionSec(), player.getDurationSec())
        return if (isRotationLocked) "已鎖定螢幕旋轉" else "已解除旋轉鎖定"
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

private enum class DragMode {
    NONE,
    SEEK,
    BRIGHTNESS,
    VOLUME,
    SPEED
}

private data class GestureHudState(
    val mode: DragMode = DragMode.NONE,
    val progress: Float = 0f,
    val title: String = "",
    val subtitle: String = ""
)

private val SPEED_QUICK_PRESETS = listOf(0.5, 1.0, 1.5, 2.0)
private const val MIN_SPEED = 0.25
private const val MAX_SPEED = 3.0

@Composable
private fun PlayerScreen(
    title: String,
    window: Window,
    player: MpvPlayer,
    initialSettings: PlaybackSettings,
    isInPipMode: Boolean,
    isRotationLocked: Boolean,
    subtitleRefreshTick: Int,
    onSurfaceAvailable: (SurfaceHolder) -> Unit,
    onSurfaceChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onPlaybackReady: () -> Unit,
    onSettingsChanged: (PlaybackSettings) -> Unit,
    onSaveProgress: (Double, Double) -> Unit,
    onPickExternalSubtitle: (forSecondary: Boolean) -> Unit,
    onRotateScreen: () -> String,
    onToggleRotationLock: () -> String,
    onEnterPip: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val isCompact = LocalConfiguration.current.screenWidthDp < 600
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var isPaused by remember { mutableStateOf(false) }
    var positionSec by remember { mutableDoubleStateOf(0.0) }
    var durationSec by remember { mutableDoubleStateOf(0.0) }
    var hwdecLabel by remember { mutableStateOf("") }
    var audioCodecLabel by remember { mutableStateOf("") }
    var isSeeking by remember { mutableStateOf(false) }
    var sliderPreviewSec by remember { mutableDoubleStateOf(0.0) }

    var currentSpeed by remember { mutableDoubleStateOf(initialSettings.playbackSpeed) }
    var currentAspect by remember { mutableStateOf(initialSettings.aspectMode) }
    var subScale by remember { mutableDoubleStateOf(initialSettings.subScale) }
    var subDelaySec by remember { mutableDoubleStateOf(initialSettings.subDelaySec) }
    var selectedAudioId by remember { mutableIntStateOf(initialSettings.audioTrackId) }
    var selectedSubId by remember { mutableIntStateOf(initialSettings.subtitleTrackId) }
    var selectedSecondarySubId by remember { mutableIntStateOf(initialSettings.secondarySubtitleTrackId) }
    var editingSecondarySub by remember { mutableStateOf(false) }
    var savedBrightness by remember { mutableFloatStateOf(initialSettings.brightness) }
    var savedVolumePct by remember { mutableIntStateOf(initialSettings.volumePercent) }

    fun emitSettings() {
        onSettingsChanged(
            PlaybackSettings(
                audioTrackId = selectedAudioId,
                subtitleTrackId = selectedSubId,
                secondarySubtitleTrackId = selectedSecondarySubId,
                playbackSpeed = currentSpeed,
                aspectMode = currentAspect,
                subScale = subScale,
                subDelaySec = subDelaySec,
                brightness = savedBrightness,
                volumePercent = savedVolumePct
            )
        )
    }

    var activeDialog by remember { mutableStateOf<String?>(null) } // "audio", "sub", "speed", "aspect"
    var tracks by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }

    // Gesture states
    var hudState by remember { mutableStateOf(GestureHudState()) }
    var doubleTapHint by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var doubleTapTick by remember { mutableIntStateOf(0) }
    var isFastForwardHolding by remember { mutableStateOf(false) }
    var savedSpeedBeforeHold by remember { mutableDoubleStateOf(1.0) }
    var currentBrightness by remember {
        mutableFloatStateOf(readInitialBrightness(context, window))
    }

    LaunchedEffect(subtitleRefreshTick) {
        if (activeDialog == "sub") {
            delay(250)
            tracks = player.getTracks()
            selectedSubId = player.getSelectedSubtitleTrackId()
            selectedSecondarySubId = player.getSelectedSecondarySubtitleTrackId()
        }
    }

    LaunchedEffect(player) {
        var readyNotified = false
        var tickCount = 0
        while (true) {
            isPaused = player.isPaused()
            if (!isSeeking && hudState.mode != DragMode.SEEK) {
                positionSec = player.getPositionSec()
            }
            val dur = player.getDurationSec()
            durationSec = dur
            hwdecLabel = player.getHwdecCurrent()
            audioCodecLabel = player.getAudioCodec()

            if (!readyNotified && dur > 0.0) {
                readyNotified = true
                onPlaybackReady()
            }
            tickCount++
            if (tickCount % 14 == 0 && dur > 0.0) {
                onSaveProgress(positionSec, dur)
            }
            delay(350)
        }
    }

    LaunchedEffect(controlsVisible, isPaused, activeDialog, isInPipMode) {
        if (isInPipMode) {
            controlsVisible = false
            activeDialog = null
        } else if (controlsVisible && !isPaused && activeDialog == null) {
            delay(4000)
            controlsVisible = false
        }
    }

    LaunchedEffect(doubleTapTick) {
        if (doubleTapHint != null) {
            delay(750)
            doubleTapHint = null
        }
    }

    val edgeGuardPx = with(density) { 48.dp.toPx() }
    val touchSlopPx = with(density) { 18.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(player, isInPipMode) {
                if (isInPipMode) return@pointerInput
                detectTapGestures(
                    onTap = {
                        controlsVisible = !controlsVisible
                    },
                    onDoubleTap = { offset ->
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val ratio = offset.x / width
                        when {
                            ratio < 0.35f -> {
                                player.seekRelative(-10.0)
                                doubleTapHint = "倒轉 10 秒" to -1
                                doubleTapTick++
                            }
                            ratio > 0.65f -> {
                                player.seekRelative(10.0)
                                doubleTapHint = "快轉 10 秒" to 1
                                doubleTapTick++
                            }
                            else -> {
                                player.togglePause()
                                val nowPaused = player.isPaused()
                                isPaused = nowPaused
                                doubleTapHint = (if (nowPaused) "已暫停" else "繼續播放") to 0
                                doubleTapTick++
                            }
                        }
                    },
                    onLongPress = {
                        if (!player.isPaused()) {
                            savedSpeedBeforeHold = currentSpeed
                            player.setSpeed(2.0)
                            isFastForwardHolding = true
                        }
                    },
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (isFastForwardHolding) {
                                player.setSpeed(savedSpeedBeforeHold)
                                isFastForwardHolding = false
                            }
                        }
                    }
                )
            }
            .pointerInput(player, isInPipMode) {
                if (isInPipMode) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val height = size.height.toFloat().coerceAtLeast(1f)

                    val inVerticalEdgeGuard =
                        startPos.y < edgeGuardPx || startPos.y > (height - edgeGuardPx)

                    var mode = DragMode.NONE
                    var totalDx = 0f
                    var totalDy = 0f

                    val startSeekSec = player.getPositionSec()
                    val totalDurationSec = player.getDurationSec().coerceAtLeast(1.0)
                    var targetSeekSec = startSeekSec

                    val startBrightness = currentBrightness
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val startVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    var accumulatedVol = startVol

                    var twoFingerStartY = 0f
                    var speedAtTwoFingerStart = currentSpeed
                    var speedChangedByGesture = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.isEmpty()) break
                        if (isFastForwardHolding) continue

                        // Two-finger vertical drag -> adjust playback speed
                        if (pressedChanges.size >= 2) {
                            val avgY = (pressedChanges[0].position.y + pressedChanges[1].position.y) * 0.5f
                            if (mode != DragMode.SPEED) {
                                mode = DragMode.SPEED
                                twoFingerStartY = avgY
                                speedAtTwoFingerStart = currentSpeed
                            }
                            pressedChanges.forEach { it.consume() }
                            val dy = twoFingerStartY - avgY // swipe up = faster, down = slower
                            val rawSpeed = speedAtTwoFingerStart + (dy / (height * 0.45f)) * 2.0
                            val steppedSpeed = (rawSpeed * 20.0).roundToInt() / 20.0
                            val clampedSpeed = steppedSpeed.coerceIn(MIN_SPEED, MAX_SPEED)
                            if (abs(clampedSpeed - currentSpeed) >= 0.01) {
                                currentSpeed = clampedSpeed
                                player.setSpeed(clampedSpeed)
                                speedChangedByGesture = true
                            }
                            val frac = ((clampedSpeed - MIN_SPEED) / (MAX_SPEED - MIN_SPEED)).toFloat().coerceIn(0f, 1f)
                            hudState = GestureHudState(
                                mode = DragMode.SPEED,
                                progress = frac,
                                title = "播放速度 ${formatSpeed(clampedSpeed)}x",
                                subtitle = "雙指上下滑動調整"
                            )
                            continue
                        }

                        // Once in SPEED mode, stay locked until all fingers lift
                        if (mode == DragMode.SPEED) {
                            pressedChanges.forEach { it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y

                        if (mode == DragMode.NONE) {
                            if (abs(totalDx) > touchSlopPx || abs(totalDy) > touchSlopPx) {
                                mode = if (abs(totalDx) > abs(totalDy)) {
                                    DragMode.SEEK
                                } else if (!inVerticalEdgeGuard) {
                                    if (startPos.x < width * 0.5f) DragMode.BRIGHTNESS else DragMode.VOLUME
                                } else {
                                    DragMode.NONE
                                }
                            }
                        }

                        when (mode) {
                            DragMode.SEEK -> {
                                change.consume()
                                val deltaSec = (totalDx / width) * 90.0
                                targetSeekSec = (startSeekSec + deltaSec).coerceIn(0.0, totalDurationSec)
                                val signedDelta = (targetSeekSec - startSeekSec).roundToInt()
                                val deltaLabel = if (signedDelta >= 0) "+${signedDelta} 秒" else "${signedDelta} 秒"
                                hudState = GestureHudState(
                                    mode = DragMode.SEEK,
                                    progress = (targetSeekSec / totalDurationSec).toFloat().coerceIn(0f, 1f),
                                    title = "${formatSec(targetSeekSec)} / ${formatSec(totalDurationSec)}",
                                    subtitle = deltaLabel
                                )
                            }

                            DragMode.BRIGHTNESS -> {
                                change.consume()
                                val deltaFraction = -totalDy / (height * 0.6f)
                                val newBrightness = (startBrightness + deltaFraction).coerceIn(0.01f, 1.0f)
                                currentBrightness = newBrightness
                                applyWindowBrightness(window, newBrightness)
                                val pct = (newBrightness * 100f).roundToInt()
                                hudState = GestureHudState(
                                    mode = DragMode.BRIGHTNESS,
                                    progress = newBrightness,
                                    title = "亮度 $pct%"
                                )
                            }

                            DragMode.VOLUME -> {
                                change.consume()
                                val deltaVol = (-totalDy / (height * 0.6f)) * maxVol
                                accumulatedVol = (startVol + deltaVol).coerceIn(0f, maxVol.toFloat())
                                val targetIntVol = accumulatedVol.roundToInt()
                                if (targetIntVol != audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIntVol, 0)
                                }
                                val fraction = accumulatedVol / maxVol.toFloat()
                                val pct = (fraction * 100f).roundToInt()
                                hudState = GestureHudState(
                                    mode = DragMode.VOLUME,
                                    progress = fraction,
                                    title = "音量 $pct%"
                                )
                            }

                            DragMode.SPEED, DragMode.NONE -> Unit
                        }
                    }

                    if (mode == DragMode.SEEK) {
                        player.seekAbsolute(targetSeekSec)
                        positionSec = targetSeekSec
                    }
                    if (mode == DragMode.BRIGHTNESS) {
                        savedBrightness = currentBrightness
                        emitSettings()
                    }
                    if (mode == DragMode.VOLUME) {
                        val finalVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        savedVolumePct = ((finalVol.toFloat() / maxVol.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
                        emitSettings()
                    }
                    if (speedChangedByGesture) {
                        emitSettings()
                    }
                    if (mode != DragMode.NONE) {
                        hudState = GestureHudState()
                    }
                }
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            onSurfaceAvailable(holder)
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            onSurfaceChanged(width, height)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onSurfaceDestroyed()
                        }
                    })
                }
            }
        )

        if (!isInPipMode) {
            // Long-press 2.0x speed indicator
            AnimatedVisibility(
                visible = isFastForwardHolding,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xCC161920))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Icon(
                        Icons.Default.FastForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "2.0x 快轉中",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Central gesture HUD
            AnimatedVisibility(
                visible = hudState.mode != DragMode.NONE,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xCC161920))
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    when (hudState.mode) {
                        DragMode.BRIGHTNESS -> Icon(
                            Icons.Default.Brightness6,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                        DragMode.VOLUME -> Icon(
                            if (hudState.progress <= 0.01f) Icons.AutoMirrored.Filled.VolumeOff
                            else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                        DragMode.SPEED -> Icon(
                            Icons.Default.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        else -> Unit
                    }
                    if (hudState.mode != DragMode.SEEK) Spacer(Modifier.height(8.dp))
                    Text(
                        text = hudState.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (hudState.subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = hudState.subtitle,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { hudState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            // Double-tap feedback pill
            val tapHint = doubleTapHint
            AnimatedVisibility(
                visible = tapHint != null && hudState.mode == DragMode.NONE,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(
                        when (tapHint?.second) {
                            -1 -> Alignment.CenterStart
                            1 -> Alignment.CenterEnd
                            else -> Alignment.Center
                        }
                    )
                    .padding(horizontal = 64.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xCC161920))
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = tapHint?.first.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Top bar
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                        .padding(
                            horizontal = if (isCompact) 8.dp else 20.dp,
                            vertical = if (isCompact) 10.dp else 16.dp
                        )
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = Color.White
                        )
                    }
                    Spacer(Modifier.width(if (isCompact) 4.dp else 8.dp))
                    Text(
                        text = title,
                        color = Color.White,
                        style = if (isCompact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isCompact && hwdecLabel.isNotBlank()) {
                        InfoBadge(text = "硬解：$hwdecLabel")
                    }
                    if (!isCompact && audioCodecLabel.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        InfoBadge(text = audioCodecLabel.uppercase())
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = {
                            val msg = onRotateScreen()
                            doubleTapHint = msg to 0
                            doubleTapTick++
                        }
                    ) {
                        Icon(
                            Icons.Default.ScreenRotation,
                            contentDescription = "旋轉螢幕",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            val msg = onToggleRotationLock()
                            doubleTapHint = msg to 0
                            doubleTapTick++
                        }
                    ) {
                        Icon(
                            Icons.Default.ScreenLockRotation,
                            contentDescription = if (isRotationLocked) "解除旋轉鎖定" else "鎖定旋轉",
                            tint = if (isRotationLocked) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                    if (supportsPip) {
                        IconButton(onClick = onEnterPip) {
                            Icon(
                                Icons.Default.PictureInPictureAlt,
                                contentDescription = "畫中畫",
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            // Bottom floating OSC
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        horizontal = if (isCompact) 12.dp else 32.dp,
                        vertical = if (isCompact) 14.dp else 24.dp
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xCC161920))
                        .padding(
                            horizontal = if (isCompact) 12.dp else 20.dp,
                            vertical = if (isCompact) 8.dp else 12.dp
                        )
                ) {
                    val safeDuration = durationSec.coerceAtLeast(1.0)
                    val displayPos = if (isSeeking) sliderPreviewSec else positionSec

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = formatSec(displayPos),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = (displayPos / safeDuration).toFloat().coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                isSeeking = true
                                sliderPreviewSec = frac * safeDuration
                            },
                            onValueChangeFinished = {
                                player.seekAbsolute(sliderPreviewSec)
                                positionSec = sliderPreviewSec
                                isSeeking = false
                            },
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = if (isCompact) 8.dp else 12.dp)
                        )
                        Text(
                            text = formatSec(durationSec),
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    if (isCompact) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(onClick = { player.seekRelative(-10.0) }) {
                                Icon(Icons.Default.Replay10, contentDescription = "倒轉 10 秒", tint = Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            IconButton(
                                onClick = {
                                    player.togglePause()
                                    isPaused = player.isPaused()
                                }
                            ) {
                                Icon(
                                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = if (isPaused) "播放" else "暫停",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            IconButton(onClick = { player.seekRelative(10.0) }) {
                                Icon(Icons.Default.Forward10, contentDescription = "快轉 10 秒", tint = Color.White)
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            TextButton(onClick = { activeDialog = "speed" }) {
                                Text(
                                    text = "${formatSpeed(currentSpeed)}x",
                                    color = if (currentSpeed != 1.0) MaterialTheme.colorScheme.primary else Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            TextButton(
                                onClick = {
                                    val modes = AspectMode.entries
                                    val next = modes[(modes.indexOf(currentAspect) + 1) % modes.size]
                                    currentAspect = next
                                    player.setAspectMode(next)
                                    emitSettings()
                                    doubleTapHint = "畫面比例：${next.label}" to 0
                                    doubleTapTick++
                                }
                            ) {
                                Icon(
                                    Icons.Default.AspectRatio,
                                    contentDescription = "畫面比例",
                                    tint = if (currentAspect != AspectMode.FIT) MaterialTheme.colorScheme.primary else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = currentAspect.label,
                                    color = if (currentAspect != AspectMode.FIT) MaterialTheme.colorScheme.primary else Color.White,
                                    maxLines = 1
                                )
                            }
                            IconButton(onClick = {
                                tracks = player.getTracks()
                                activeDialog = "audio"
                            }) {
                                Icon(Icons.Default.Audiotrack, contentDescription = "音軌", tint = Color.White)
                            }
                            IconButton(onClick = {
                                tracks = player.getTracks()
                                selectedSubId = player.getSelectedSubtitleTrackId()
                                selectedSecondarySubId = player.getSelectedSecondarySubtitleTrackId()
                                subScale = player.getSubScale()
                                subDelaySec = player.getSubDelay()
                                activeDialog = "sub"
                            }) {
                                Icon(Icons.Default.Subtitles, contentDescription = "字幕", tint = Color.White)
                            }
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { player.seekRelative(-10.0) }) {
                                    Icon(Icons.Default.Replay10, contentDescription = "倒轉 10 秒", tint = Color.White)
                                }
                                IconButton(
                                    onClick = {
                                        player.togglePause()
                                        isPaused = player.isPaused()
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = if (isPaused) "播放" else "暫停",
                                        tint = Color.White,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                                IconButton(onClick = { player.seekRelative(10.0) }) {
                                    Icon(Icons.Default.Forward10, contentDescription = "快轉 10 秒", tint = Color.White)
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TextButton(onClick = { activeDialog = "speed" }) {
                                    Text(
                                        text = "${formatSpeed(currentSpeed)}x",
                                        color = if (currentSpeed != 1.0) MaterialTheme.colorScheme.primary else Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        val modes = AspectMode.entries
                                        val next = modes[(modes.indexOf(currentAspect) + 1) % modes.size]
                                        currentAspect = next
                                        player.setAspectMode(next)
                                        emitSettings()
                                        doubleTapHint = "畫面比例：${next.label}" to 0
                                        doubleTapTick++
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.AspectRatio,
                                        contentDescription = "畫面比例",
                                        tint = if (currentAspect != AspectMode.FIT) MaterialTheme.colorScheme.primary else Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = currentAspect.label,
                                        color = if (currentAspect != AspectMode.FIT) MaterialTheme.colorScheme.primary else Color.White
                                    )
                                }
                                IconButton(onClick = {
                                    tracks = player.getTracks()
                                    activeDialog = "audio"
                                }) {
                                    Icon(Icons.Default.Audiotrack, contentDescription = "音軌", tint = Color.White)
                                }
                                IconButton(onClick = {
                                    tracks = player.getTracks()
                                    selectedSubId = player.getSelectedSubtitleTrackId()
                                    selectedSecondarySubId = player.getSelectedSecondarySubtitleTrackId()
                                    subScale = player.getSubScale()
                                    subDelaySec = player.getSubDelay()
                                    activeDialog = "sub"
                                }) {
                                    Icon(Icons.Default.Subtitles, contentDescription = "字幕", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Dialogs
        when (activeDialog) {
            "audio" -> {
                val filtered = tracks.filter { it.type == "audio" }
                val anySelected = filtered.any { it.selected }
                AlertDialog(
                    onDismissRequest = { activeDialog = null },
                    title = { Text("選擇音軌") },
                    text = {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedAudioId = 0
                                        player.selectAudioTrack(0)
                                        emitSettings()
                                        activeDialog = null
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                RadioButton(selected = !anySelected, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text("靜音 / 關閉音軌")
                            }
                            filtered.forEach { track ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedAudioId = track.id
                                            player.selectAudioTrack(track.id)
                                            emitSettings()
                                            activeDialog = null
                                        }
                                        .padding(vertical = 6.dp)
                                ) {
                                    RadioButton(selected = track.selected, onClick = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(track.displayName())
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { activeDialog = null }) { Text("關閉") }
                    }
                )
            }

            "sub" -> {
                val filtered = tracks.filter { it.type == "sub" }
                val activeId = if (editingSecondarySub) selectedSecondarySubId else selectedSubId
                AlertDialog(
                    onDismissRequest = { activeDialog = null },
                    title = { Text("字幕設定（雙字幕）") },
                    text = {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FilterChip(
                                    selected = !editingSecondarySub,
                                    onClick = { editingSecondarySub = false },
                                    label = { Text("主字幕（底部）") },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = editingSecondarySub,
                                    onClick = { editingSecondarySub = true },
                                    label = { Text("副字幕（頂部）") },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Spacer(Modifier.height(8.dp))

                            OutlinedButton(
                                onClick = { onPickExternalSubtitle(editingSecondarySub) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (editingSecondarySub) "載入外掛副字幕（.srt / .ass / .sup）"
                                    else "載入外掛主字幕（.srt / .ass / .sup）"
                                )
                            }

                            Spacer(Modifier.height(10.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (editingSecondarySub) {
                                            selectedSecondarySubId = 0
                                            player.selectSecondarySubtitleTrack(0)
                                        } else {
                                            selectedSubId = 0
                                            player.selectSubtitleTrack(0)
                                        }
                                        emitSettings()
                                        tracks = player.getTracks()
                                    }
                                    .padding(vertical = 4.dp)
                            ) {
                                RadioButton(selected = activeId <= 0, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (editingSecondarySub) "關閉副字幕" else "關閉主字幕")
                            }
                            filtered.forEach { track ->
                                val isSelectedHere = activeId == track.id
                                val otherTag = when {
                                    !editingSecondarySub && selectedSecondarySubId == track.id -> "（副字幕）"
                                    editingSecondarySub && selectedSubId == track.id -> "（主字幕）"
                                    else -> ""
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (editingSecondarySub) {
                                                if (selectedSubId == track.id) {
                                                    selectedSubId = 0
                                                    player.selectSubtitleTrack(0)
                                                }
                                                selectedSecondarySubId = track.id
                                                player.selectSecondarySubtitleTrack(track.id)
                                            } else {
                                                if (selectedSecondarySubId == track.id) {
                                                    selectedSecondarySubId = 0
                                                    player.selectSecondarySubtitleTrack(0)
                                                }
                                                selectedSubId = track.id
                                                player.selectSubtitleTrack(track.id)
                                            }
                                            emitSettings()
                                            tracks = player.getTracks()
                                        }
                                        .padding(vertical = 4.dp)
                                ) {
                                    RadioButton(selected = isSelectedHere, onClick = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("${track.displayName()}$otherTag")
                                }
                            }

                            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                            // Subtitle scale
                            Text(
                                text = "字體大小：${(subScale * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Slider(
                                value = subScale.toFloat().coerceIn(0.5f, 2.2f),
                                valueRange = 0.5f..2.2f,
                                onValueChange = { v ->
                                    subScale = v.toDouble()
                                    player.setSubScale(subScale)
                                },
                                onValueChangeFinished = { emitSettings() }
                            )

                            Spacer(Modifier.height(6.dp))

                            // Subtitle delay
                            Text(
                                text = String.format(Locale.US, "字幕延遲：%+.1f 秒", subDelaySec),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                listOf(-0.5 to "-0.5s", -0.1 to "-0.1s", 0.0 to "重設", 0.1 to "+0.1s", 0.5 to "+0.5s")
                                    .forEach { (delta, label) ->
                                        TextButton(
                                            onClick = {
                                                subDelaySec = if (delta == 0.0) 0.0 else subDelaySec + delta
                                                player.setSubDelay(subDelaySec)
                                                emitSettings()
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(label, maxLines = 1)
                                        }
                                    }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { activeDialog = null }) { Text("完成") }
                    }
                )
            }

            "speed" -> {
                AlertDialog(
                    onDismissRequest = { activeDialog = null },
                    title = { Text("播放速度") },
                    text = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${formatSpeed(currentSpeed)}x",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(10.dp))
                            Slider(
                                value = currentSpeed.toFloat().coerceIn(MIN_SPEED.toFloat(), MAX_SPEED.toFloat()),
                                valueRange = MIN_SPEED.toFloat()..MAX_SPEED.toFloat(),
                                steps = ((MAX_SPEED - MIN_SPEED) / 0.05).roundToInt() - 1,
                                onValueChange = { v ->
                                    val stepped = (v.toDouble() * 20.0).roundToInt() / 20.0
                                    currentSpeed = stepped.coerceIn(MIN_SPEED, MAX_SPEED)
                                    player.setSpeed(currentSpeed)
                                },
                                onValueChangeFinished = { emitSettings() },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("0.25x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("1.0x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("3.0x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SPEED_QUICK_PRESETS.forEach { preset ->
                                    TextButton(
                                        onClick = {
                                            currentSpeed = preset
                                            player.setSpeed(preset)
                                            emitSettings()
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = if (preset == 1.0) "1.0x 重設" else "${formatSpeed(preset)}x",
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "提示：播放時也可以用雙指上下滑動即時調整倍速",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { activeDialog = null }) { Text("完成") }
                    }
                )
            }
        }
    }
}

private fun readInitialBrightness(context: Context, window: Window): Float {
    val winVal = window.attributes.screenBrightness
    if (winVal in 0.01f..1.0f) return winVal
    return try {
        val sys = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        (sys / 255f).coerceIn(0.05f, 1.0f)
    } catch (_: Exception) {
        0.5f
    }
}

private fun applyWindowBrightness(window: Window, brightness: Float) {
    val lp = window.attributes
    lp.screenBrightness = brightness.coerceIn(0.01f, 1.0f)
    window.attributes = lp
}

@Composable
private fun InfoBadge(text: String) {
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

private fun formatSpeed(speed: Double): String {
    val rounded = (speed * 100.0).roundToInt() / 100.0
    return when {
        rounded % 1.0 == 0.0 -> String.format(Locale.US, "%.1f", rounded)
        (rounded * 10.0) % 1.0 == 0.0 -> String.format(Locale.US, "%.1f", rounded)
        else -> String.format(Locale.US, "%.2f", rounded)
    }
}

private fun formatSec(sec: Double): String {
    val total = sec.toLong().coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
