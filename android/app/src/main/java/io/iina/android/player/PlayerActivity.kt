package io.iina.android.player

import android.net.Uri
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import io.iina.android.mpv.MediaTrack
import io.iina.android.mpv.MpvPlayer
import io.iina.android.ui.theme.IinaTheme
import kotlinx.coroutines.delay
import java.util.Locale

class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TITLE = "extra_title"
    }

    private val player = MpvPlayer()
    private var mediaUri: Uri? = null
    private var mediaLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        mediaUri = intent?.data
        val title = intent?.getStringExtra(EXTRA_TITLE)
            ?: mediaUri?.let { DocumentFile.fromSingleUri(this, it)?.name }
            ?: mediaUri?.lastPathSegment
            ?: "IINA"

        val initialized = try {
            player.createAndInitialize()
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

        setContent {
            IinaTheme {
                PlayerScreen(
                    title = title,
                    player = player,
                    onSurfaceAvailable = { holder ->
                        player.attachSurface(holder.surface)
                        val frame = holder.surfaceFrame
                        if (frame != null && frame.width() > 0 && frame.height() > 0) {
                            player.setSurfaceSize(frame.width(), frame.height())
                        }
                        if (!mediaLoaded) {
                            mediaUri?.let { uri ->
                                try {
                                    mediaLoaded = player.loadUri(this, uri)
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
                    onBack = { finish() }
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isInPictureInPictureMode) {
            player.setPaused(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        player.destroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun PlayerScreen(
    title: String,
    player: MpvPlayer,
    onSurfaceAvailable: (SurfaceHolder) -> Unit,
    onSurfaceChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onBack: () -> Unit
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var isPaused by remember { mutableStateOf(false) }
    var positionSec by remember { mutableDoubleStateOf(0.0) }
    var durationSec by remember { mutableDoubleStateOf(0.0) }
    var hwdecLabel by remember { mutableStateOf("") }
    var audioCodecLabel by remember { mutableStateOf("") }
    var isSeeking by remember { mutableStateOf(false) }
    var sliderPreviewSec by remember { mutableDoubleStateOf(0.0) }

    var trackDialogType by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }

    LaunchedEffect(player) {
        while (true) {
            isPaused = player.isPaused()
            if (!isSeeking) {
                positionSec = player.getPositionSec()
            }
            durationSec = player.getDurationSec()
            hwdecLabel = player.getHwdecCurrent()
            audioCodecLabel = player.getAudioCodec()
            delay(350)
        }
    }

    LaunchedEffect(controlsVisible, isPaused, trackDialogType) {
        if (controlsVisible && !isPaused && trackDialogType == null) {
            delay(4000)
            controlsVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                controlsVisible = !controlsVisible
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SurfaceView(context).apply {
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
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hwdecLabel.isNotBlank()) {
                    InfoBadge(text = "硬解：$hwdecLabel")
                }
                if (audioCodecLabel.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    InfoBadge(text = audioCodecLabel.uppercase())
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 32.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xCC161920))
                    .padding(horizontal = 20.dp, vertical = 12.dp)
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
                            .padding(horizontal = 12.dp)
                    )
                    Text(
                        text = formatSec(durationSec),
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }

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

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            tracks = player.getTracks()
                            trackDialogType = "audio"
                        }) {
                            Icon(Icons.Default.Audiotrack, contentDescription = "音軌", tint = Color.White)
                        }
                        IconButton(onClick = {
                            tracks = player.getTracks()
                            trackDialogType = "sub"
                        }) {
                            Icon(Icons.Default.Subtitles, contentDescription = "字幕", tint = Color.White)
                        }
                    }
                }
            }
        }

        val dialogType = trackDialogType
        if (dialogType != null) {
            val filtered = tracks.filter { it.type == dialogType }
            val anySelected = filtered.any { it.selected }
            AlertDialog(
                onDismissRequest = { trackDialogType = null },
                title = { Text(if (dialogType == "audio") "選擇音軌" else "選擇字幕") },
                text = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (dialogType == "audio") player.selectAudioTrack(0)
                                    else player.selectSubtitleTrack(0)
                                    trackDialogType = null
                                }
                                .padding(vertical = 6.dp)
                        ) {
                            RadioButton(selected = !anySelected, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text("關閉 / 無")
                        }
                        filtered.forEach { track ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (dialogType == "audio") player.selectAudioTrack(track.id)
                                        else player.selectSubtitleTrack(track.id)
                                        trackDialogType = null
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
                    TextButton(onClick = { trackDialogType = null }) {
                        Text("關閉")
                    }
                }
            )
        }
    }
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
