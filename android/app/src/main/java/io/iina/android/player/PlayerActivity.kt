package io.iina.android.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import io.iina.android.mpv.MediaTrack
import io.iina.android.mpv.MpvPlayer
import io.iina.android.ui.theme.IinaTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
                    window = window,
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

private enum class DragMode {
    NONE,
    SEEK,
    BRIGHTNESS,
    VOLUME
}

private data class GestureHudState(
    val mode: DragMode = DragMode.NONE,
    val progress: Float = 0f,
    val title: String = "",
    val subtitle: String = ""
)

@Composable
private fun PlayerScreen(
    title: String,
    window: Window,
    player: MpvPlayer,
    onSurfaceAvailable: (SurfaceHolder) -> Unit,
    onSurfaceChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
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

    var trackDialogType by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf<List<MediaTrack>>(emptyList()) }

    // Gesture states
    var hudState by remember { mutableStateOf(GestureHudState()) }
    var doubleTapHint by remember { mutableStateOf<Pair<String, Int>?>(null) } // (text, alignment: -1 left, 0 center, 1 right)
    var doubleTapTick by remember { mutableIntStateOf(0) }
    var isFastForwardHolding by remember { mutableStateOf(false) }
    var savedSpeedBeforeHold by remember { mutableDoubleStateOf(1.0) }

    var currentBrightness by remember {
        mutableFloatStateOf(readInitialBrightness(context, window))
    }

    LaunchedEffect(player) {
        while (true) {
            isPaused = player.isPaused()
            if (!isSeeking && hudState.mode != DragMode.SEEK) {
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
            // Tap, double-tap, and long-press (2x speed) gestures
            .pointerInput(player) {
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
                            savedSpeedBeforeHold = player.getSpeed().takeIf { it > 0.1 } ?: 1.0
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
            // Horizontal (seek) and vertical (left=brightness, right=volume) drag gestures
            .pointerInput(player) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val height = size.height.toFloat().coerceAtLeast(1f)

                    // Ignore drags starting too close to system top/bottom gesture bars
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

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        // Do not start drag while long-press 2x speed is active
                        if (isFastForwardHolding) continue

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
                                // Full tablet width swipe ≈ 90 seconds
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
                                // 60% screen height = full 0..100% brightness sweep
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

                            DragMode.NONE -> Unit
                        }
                    }

                    if (mode == DragMode.SEEK) {
                        player.seekAbsolute(targetSeekSec)
                        positionSec = targetSeekSec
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

        // Long-press 2.0x speed indicator (top-center)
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

        // Central gesture HUD (Brightness / Volume / Horizontal Seek)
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
                    DragMode.BRIGHTNESS -> {
                        Icon(
                            Icons.Default.Brightness6,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    DragMode.VOLUME -> {
                        Icon(
                            if (hudState.progress <= 0.01f) Icons.AutoMirrored.Filled.VolumeOff
                            else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    else -> Unit
                }
                if (hudState.mode != DragMode.SEEK) {
                    Spacer(Modifier.height(8.dp))
                }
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

        // Bottom floating OSC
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
