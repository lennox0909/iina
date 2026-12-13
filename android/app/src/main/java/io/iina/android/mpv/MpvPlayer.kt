package io.iina.android.mpv

import android.content.Context
import android.net.Uri
import android.system.Os
import android.view.Surface
import androidx.documentfile.provider.DocumentFile
import java.io.File

enum class AspectMode(val label: String) {
    FIT("自動適應"),
    FILL("滿版裁切"),
    RATIO_16_10("16:10"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3")
}

data class MediaTrack(
    val id: Int,
    val type: String, // "video", "audio", "sub"
    val title: String?,
    val lang: String?,
    val codec: String?,
    val selected: Boolean
) {
    fun displayName(): String {
        val parts = mutableListOf<String>()
        if (!title.isNullOrBlank()) parts.add(title)
        if (!lang.isNullOrBlank()) parts.add(lang.uppercase())
        if (!codec.isNullOrBlank()) parts.add(codec.uppercase())
        return if (parts.isEmpty()) "Track #$id" else parts.joinToString(" · ")
    }
}

class MpvPlayer {
    @Volatile
    private var handle: Long = 0L

    fun createAndInitialize(context: Context): Boolean {
        if (handle != 0L) return true
        val configDir = ensureConfigDirWithCjkFont(context)
        val h = MpvNative.nativeCreate(configDir.absolutePath)
        if (h == 0L) return false
        val res = MpvNative.nativeInitialize(h)
        if (res < 0) {
            MpvNative.nativeDestroy(h)
            return false
        }
        handle = h
        return true
    }

    private fun ensureConfigDirWithCjkFont(context: Context): File {
        val dir = File(context.filesDir, "mpv")
        if (!dir.exists()) dir.mkdirs()

        val subfont = File(dir, "subfont.ttf")
        if (!subfont.exists()) {
            val candidates = listOf(
                "/system/fonts/NotoSansCJK-Regular.ttc",
                "/system/fonts/SECCJK-Regular.ttc",
                "/system/fonts/DroidSansFallback.ttf",
                "/system/fonts/Roboto-Regular.ttf"
            )
            val fontPath = candidates.firstOrNull { File(it).exists() }
            if (fontPath != null) {
                try {
                    Os.symlink(fontPath, subfont.absolutePath)
                } catch (_: Throwable) {
                    runCatching { File(fontPath).copyTo(subfont, overwrite = true) }
                }
            }
        }
        return dir
    }

    fun attachSurface(surface: Surface) {
        val h = handle
        if (h != 0L) MpvNative.nativeAttachSurface(h, surface)
    }

    fun detachSurface() {
        val h = handle
        if (h != 0L) MpvNative.nativeDetachSurface(h)
    }

    fun setSurfaceSize(width: Int, height: Int) {
        val h = handle
        if (h != 0L) MpvNative.nativeSetSurfaceSize(h, width, height)
    }

    fun loadUri(context: Context, uri: Uri, startPositionSec: Double = 0.0): Boolean {
        val h = handle
        if (h == 0L) return false
        if (startPositionSec > 1.0) {
            MpvNative.nativeSetPropertyString(h, "start", startPositionSec.toString())
        } else {
            MpvNative.nativeSetPropertyString(h, "start", "none")
        }
        return when (uri.scheme) {
            "file" -> {
                val path = uri.path ?: return false
                if (!File(path).exists()) return false
                MpvNative.nativeCommand(h, arrayOf("loadfile", path, "replace")) >= 0
            }
            "content" -> {
                val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return false
                val fd = pfd.detachFd()
                MpvNative.nativeCommand(h, arrayOf("loadfile", "fdclose://$fd", "replace")) >= 0
            }
            else -> {
                MpvNative.nativeCommand(h, arrayOf("loadfile", uri.toString(), "replace")) >= 0
            }
        }
    }

    fun addSubtitlePathOrUrl(pathOrUrl: String, select: Boolean = false): Boolean {
        val h = handle
        if (h == 0L) return false
        val flag = if (select) "select" else "auto"
        return MpvNative.nativeCommand(h, arrayOf("sub-add", pathOrUrl, flag)) >= 0
    }

    fun addSubtitleUri(context: Context, uri: Uri, select: Boolean = true): Boolean {
        val subDir = File(context.cacheDir, "subs").apply { if (!exists()) mkdirs() }
        val fileName = DocumentFile.fromSingleUri(context, uri)?.name
            ?: "sub_${System.currentTimeMillis()}.srt"
        val outFile = File(subDir, fileName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return false
            addSubtitlePathOrUrl(outFile.absolutePath, select = select)
        } catch (_: Throwable) {
            false
        }
    }

    fun isPaused(): Boolean = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyBoolean(it, "pause")
    } ?: true

    fun setPaused(paused: Boolean) {
        val h = handle
        if (h != 0L) MpvNative.nativeSetPropertyBoolean(h, "pause", paused)
    }

    fun togglePause() {
        setPaused(!isPaused())
    }

    fun getPositionSec(): Double = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyDouble(it, "time-pos")
    } ?: 0.0

    fun getDurationSec(): Double = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyDouble(it, "duration")
    } ?: 0.0

    fun getVideoWidth(): Int = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyInt(it, "video-params/w")
    } ?: 0

    fun getVideoHeight(): Int = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyInt(it, "video-params/h")
    } ?: 0

    fun seekAbsolute(seconds: Double) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeCommand(h, arrayOf("seek", seconds.coerceAtLeast(0.0).toString(), "absolute"))
        }
    }

    fun seekRelative(deltaSeconds: Double) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeCommand(h, arrayOf("seek", deltaSeconds.toString(), "relative"))
        }
    }

    fun getSpeed(): Double = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyDouble(it, "speed")
    } ?: 1.0

    fun setSpeed(speed: Double) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyDouble(h, "speed", speed.coerceIn(0.25, 4.0))
        }
    }

    fun setAspectMode(mode: AspectMode) {
        val h = handle
        if (h == 0L) return
        when (mode) {
            AspectMode.FIT -> {
                MpvNative.nativeSetPropertyString(h, "video-aspect-override", "-1")
                MpvNative.nativeSetPropertyDouble(h, "panscan", 0.0)
            }
            AspectMode.FILL -> {
                MpvNative.nativeSetPropertyString(h, "video-aspect-override", "-1")
                MpvNative.nativeSetPropertyDouble(h, "panscan", 1.0)
            }
            AspectMode.RATIO_16_10 -> {
                MpvNative.nativeSetPropertyString(h, "video-aspect-override", "16:10")
                MpvNative.nativeSetPropertyDouble(h, "panscan", 0.0)
            }
            AspectMode.RATIO_16_9 -> {
                MpvNative.nativeSetPropertyString(h, "video-aspect-override", "16:9")
                MpvNative.nativeSetPropertyDouble(h, "panscan", 0.0)
            }
            AspectMode.RATIO_4_3 -> {
                MpvNative.nativeSetPropertyString(h, "video-aspect-override", "4:3")
                MpvNative.nativeSetPropertyDouble(h, "panscan", 0.0)
            }
        }
    }

    fun getSubScale(): Double = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyDouble(it, "sub-scale").takeIf { v -> v > 0.0 }
    } ?: 1.0

    fun setSubScale(scale: Double) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyDouble(h, "sub-scale", scale.coerceIn(0.5, 2.5))
        }
    }

    fun getSubDelay(): Double = handle.takeIf { it != 0L }?.let {
        MpvNative.nativeGetPropertyDouble(it, "sub-delay")
    } ?: 0.0

    fun setSubDelay(delaySec: Double) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyDouble(h, "sub-delay", delaySec)
        }
    }

    fun getHwdecCurrent(): String {
        val h = handle
        if (h == 0L) return ""
        return MpvNative.nativeGetPropertyString(h, "hwdec-current") ?: "sw"
    }

    fun getAudioCodec(): String {
        val h = handle
        if (h == 0L) return ""
        return MpvNative.nativeGetPropertyString(h, "audio-codec-name") ?: ""
    }

    fun getTracks(): List<MediaTrack> {
        val h = handle
        if (h == 0L) return emptyList()
        val count = MpvNative.nativeGetPropertyInt(h, "track-list/count")
        if (count <= 0) return emptyList()
        val result = ArrayList<MediaTrack>(count)
        for (i in 0 until count) {
            val type = MpvNative.nativeGetPropertyString(h, "track-list/$i/type") ?: continue
            val id = MpvNative.nativeGetPropertyInt(h, "track-list/$i/id")
            val title = MpvNative.nativeGetPropertyString(h, "track-list/$i/title")
            val lang = MpvNative.nativeGetPropertyString(h, "track-list/$i/lang")
            val codec = MpvNative.nativeGetPropertyString(h, "track-list/$i/codec")
            val selected = MpvNative.nativeGetPropertyBoolean(h, "track-list/$i/selected")
            result.add(MediaTrack(id, type, title, lang, codec, selected))
        }
        return result
    }

    fun selectAudioTrack(trackId: Int) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyString(h, "aid", if (trackId <= 0) "no" else trackId.toString())
        }
    }

    fun getSelectedAudioTrackId(): Int {
        val h = handle
        if (h == 0L) return -1
        val raw = MpvNative.nativeGetPropertyString(h, "aid") ?: return -1
        return if (raw == "no") 0 else raw.toIntOrNull() ?: -1
    }

    fun selectSubtitleTrack(trackId: Int) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyString(h, "sid", if (trackId <= 0) "no" else trackId.toString())
        }
    }

    fun getSelectedSubtitleTrackId(): Int {
        val h = handle
        if (h == 0L) return -1
        val raw = MpvNative.nativeGetPropertyString(h, "sid") ?: return -1
        return if (raw == "no") 0 else raw.toIntOrNull() ?: -1
    }

    fun selectSecondarySubtitleTrack(trackId: Int) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyString(
                h,
                "secondary-sid",
                if (trackId <= 0) "no" else trackId.toString()
            )
        }
    }

    fun getSelectedSecondarySubtitleTrackId(): Int {
        val h = handle
        if (h == 0L) return -1
        val raw = MpvNative.nativeGetPropertyString(h, "secondary-sid") ?: return -1
        return if (raw == "no") 0 else raw.toIntOrNull() ?: -1
    }

    fun destroy() {
        val h = handle
        handle = 0L
        if (h != 0L) {
            MpvNative.nativeDestroy(h)
        }
    }
}
