package io.iina.android.mpv

import android.view.Surface

object MpvNative {
    init {
        System.loadLibrary("c++_shared")
        System.loadLibrary("avutil")
        System.loadLibrary("swresample")
        System.loadLibrary("swscale")
        System.loadLibrary("avcodec")
        System.loadLibrary("avformat")
        System.loadLibrary("avfilter")
        System.loadLibrary("mpv")
        System.loadLibrary("iina_mpv")
    }

    external fun nativeCreate(configDir: String): Long
    external fun nativeInitialize(handle: Long): Int
    external fun nativeDestroy(handle: Long)
    external fun nativeAttachSurface(handle: Long, surface: Surface)
    external fun nativeDetachSurface(handle: Long)
    external fun nativeSetSurfaceSize(handle: Long, width: Int, height: Int)
    external fun nativeCommand(handle: Long, args: Array<String>): Int
    external fun nativeSetPropertyString(handle: Long, name: String, value: String): Int
    external fun nativeGetPropertyString(handle: Long, name: String): String?
    external fun nativeGetPropertyDouble(handle: Long, name: String): Double
    external fun nativeSetPropertyDouble(handle: Long, name: String, value: Double): Int
    external fun nativeGetPropertyBoolean(handle: Long, name: String): Boolean
    external fun nativeSetPropertyBoolean(handle: Long, name: String, value: Boolean): Int
    external fun nativeGetPropertyInt(handle: Long, name: String): Int
    external fun nativeGetMpvVersion(): String
}
