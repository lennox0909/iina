package io.iina.android.data

import android.content.Context
import android.content.pm.ActivityInfo
import io.iina.android.mpv.AspectMode
import org.json.JSONObject

enum class MediaSourceType {
    LOCAL,
    NETWORK
}

data class PlaybackSettings(
    val audioTrackId: Int = -1,       // -1 = auto/default, 0 = off/mute, >0 = specific aid
    val subtitleTrackId: Int = -1,    // -1 = auto/default, 0 = off, >0 = specific sid
    val secondarySubtitleTrackId: Int = -1, // -1 = auto/none, 0 = off, >0 = specific secondary-sid
    val playbackSpeed: Double = 1.0,
    val aspectMode: AspectMode = AspectMode.FIT,
    val subScale: Double = 1.0,
    val subDelaySec: Double = 0.0,
    val externalSubtitleUri: String = "",
    val brightness: Float = -1f,      // -1f = follow system, 0.01f..1.0f = custom brightness
    val volumePercent: Int = -1,      // -1 = follow system, 0..100 = saved media volume %
    val orientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
    val rotationLocked: Boolean = false
)

data class WatchHistoryEntry(
    val mediaKey: String,
    val title: String,
    val sourceType: MediaSourceType,
    val sourceLabel: String,      // e.g. "本機" / "microSD" / "SMB · leno-ovm"
    val localUri: String = "",    // content:// or file:// for LOCAL
    val serverId: String = "",    // NetworkServer.id for NETWORK
    val remotePath: String = "",  // Remote file path for NETWORK
    val positionSec: Double,
    val durationSec: Double,
    val updatedAtMs: Long,
    val settings: PlaybackSettings = PlaybackSettings()
) {
    val progressFraction: Float
        get() = if (durationSec > 0.0) (positionSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f

    val isCompleted: Boolean
        get() = durationSec > 10.0 && (positionSec / durationSec) >= 0.95
}

object PlaybackHistoryRepository {
    private const val PREFS_NAME = "iina_playback_history"
    private const val MAX_HISTORY_ITEMS = 100

    fun saveEntry(
        context: Context,
        mediaKey: String,
        title: String,
        sourceType: MediaSourceType,
        sourceLabel: String,
        localUri: String = "",
        serverId: String = "",
        remotePath: String = "",
        positionSec: Double,
        durationSec: Double,
        settings: PlaybackSettings = PlaybackSettings()
    ) {
        if (mediaKey.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = JSONObject().apply {
            put("key", mediaKey)
            put("title", title)
            put("sourceType", sourceType.name)
            put("sourceLabel", sourceLabel)
            put("localUri", localUri)
            put("serverId", serverId)
            put("remotePath", remotePath)
            put("pos", positionSec.coerceAtLeast(0.0))
            put("dur", durationSec.coerceAtLeast(0.0))
            put("ts", System.currentTimeMillis())
            put("aid", settings.audioTrackId)
            put("sid", settings.subtitleTrackId)
            put("secSid", settings.secondarySubtitleTrackId)
            put("speed", settings.playbackSpeed)
            put("aspect", settings.aspectMode.name)
            put("subScale", settings.subScale)
            put("subDelay", settings.subDelaySec)
            put("extSubUri", settings.externalSubtitleUri)
            put("brightness", settings.brightness.toDouble())
            put("volPct", settings.volumePercent)
            put("orientation", settings.orientation)
            put("rotLocked", settings.rotationLocked)
        }
        prefs.edit().putString(mediaKey, json.toString()).apply()
        pruneOldEntries(context)
    }

    fun getResumePositionSec(context: Context, mediaKey: String): Double {
        val entry = getEntry(context, mediaKey) ?: return 0.0
        return if (entry.positionSec >= 5.0 && !entry.isCompleted) entry.positionSec else 0.0
    }

    fun getEntry(context: Context, mediaKey: String): WatchHistoryEntry? {
        if (mediaKey.isBlank()) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(mediaKey, null) ?: return null
        return parseEntry(mediaKey, raw)
    }

    fun getAllHistory(context: Context): List<WatchHistoryEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.all.entries.mapNotNull { (k, v) ->
            val raw = v as? String ?: return@mapNotNull null
            parseEntry(k, raw)
        }.sortedByDescending { it.updatedAtMs }
    }

    fun removeEntry(context: Context, mediaKey: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(mediaKey).apply()
    }

    fun clearAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }

    private fun pruneOldEntries(context: Context) {
        val all = getAllHistory(context)
        if (all.size <= MAX_HISTORY_ITEMS) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        all.drop(MAX_HISTORY_ITEMS).forEach { editor.remove(it.mediaKey) }
        editor.apply()
    }

    private fun parseEntry(key: String, raw: String): WatchHistoryEntry? {
        return try {
            val o = JSONObject(raw)
            val title = o.optString("title").ifBlank { key.substringAfterLast('/') }
            val sourceType = runCatching {
                MediaSourceType.valueOf(o.optString("sourceType", MediaSourceType.LOCAL.name))
            }.getOrDefault(MediaSourceType.LOCAL)
            val sourceLabel = o.optString("sourceLabel").ifBlank {
                if (sourceType == MediaSourceType.NETWORK) "NAS" else "本機"
            }
            val aspect = runCatching {
                AspectMode.valueOf(o.optString("aspect", AspectMode.FIT.name))
            }.getOrDefault(AspectMode.FIT)
            val settings = PlaybackSettings(
                audioTrackId = o.optInt("aid", -1),
                subtitleTrackId = o.optInt("sid", -1),
                secondarySubtitleTrackId = o.optInt("secSid", -1),
                playbackSpeed = o.optDouble("speed", 1.0).takeIf { it in 0.25..4.0 } ?: 1.0,
                aspectMode = aspect,
                subScale = o.optDouble("subScale", 1.0).takeIf { it in 0.5..2.5 } ?: 1.0,
                subDelaySec = o.optDouble("subDelay", 0.0),
                externalSubtitleUri = o.optString("extSubUri", ""),
                brightness = o.optDouble("brightness", -1.0).toFloat(),
                volumePercent = o.optInt("volPct", -1),
                orientation = o.optInt("orientation", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED),
                rotationLocked = o.optBoolean("rotLocked", false)
            )
            WatchHistoryEntry(
                mediaKey = o.optString("key", key),
                title = title,
                sourceType = sourceType,
                sourceLabel = sourceLabel,
                localUri = o.optString("localUri", if (sourceType == MediaSourceType.LOCAL) key else ""),
                serverId = o.optString("serverId"),
                remotePath = o.optString("remotePath"),
                positionSec = o.optDouble("pos", 0.0),
                durationSec = o.optDouble("dur", 0.0),
                updatedAtMs = o.optLong("ts", 0L),
                settings = settings
            )
        } catch (_: Exception) {
            null
        }
    }
}
