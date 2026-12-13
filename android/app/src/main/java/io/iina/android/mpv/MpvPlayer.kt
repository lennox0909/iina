package io.iina.android.mpv

import android.content.Context
import android.net.Uri
import android.view.Surface
import java.io.File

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

    fun createAndInitialize(): Boolean {
        if (handle != 0L) return true
        val h = MpvNative.nativeCreate()
        if (h == 0L) return false
        val res = MpvNative.nativeInitialize(h)
        if (res < 0) {
            MpvNative.nativeDestroy(h)
            return false
        }
        handle = h
        return true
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

    fun loadUri(context: Context, uri: Uri): Boolean {
        val h = handle
        if (h == 0L) return false
        return when (uri.scheme) {
            "file" -> {
                val path = uri.path ?: return false
                if (!File(path).exists()) return false
                MpvNative.nativeCommand(h, arrayOf("loadfile", path, "replace")) >= 0
            }
            "content" -> {
                val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return false
                val fd = pfd.detachFd()
                // fdclose:// instructs libmpv to close the file descriptor when playback ends
                MpvNative.nativeCommand(h, arrayOf("loadfile", "fdclose://$fd", "replace")) >= 0
            }
            else -> {
                MpvNative.nativeCommand(h, arrayOf("loadfile", uri.toString(), "replace")) >= 0
            }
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

    fun selectSubtitleTrack(trackId: Int) {
        val h = handle
        if (h != 0L) {
            MpvNative.nativeSetPropertyString(h, "sid", if (trackId <= 0) "no" else trackId.toString())
        }
    }

    fun destroy() {
        val h = handle
        handle = 0L
        if (h != 0L) {
            MpvNative.nativeDestroy(h)
        }
    }
}
