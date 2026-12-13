package io.iina.android.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class NetworkProtocol(val label: String) {
    SMB("SMB"),
    WEBDAV("WebDAV")
}

data class NetworkServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: NetworkProtocol,
    val host: String,
    val port: Int,
    val shareName: String = "",   // SMB share name (e.g. "Movies" / "video")
    val basePath: String = "",    // Initial subfolder (SMB) or WebDAV base path (e.g. "/dav")
    val useHttps: Boolean = false,
    val username: String = "",
    val password: String = ""
) {
    fun displayAddress(): String = when (protocol) {
        NetworkProtocol.SMB -> {
            val portSuffix = if (port != 445) ":$port" else ""
            val share = shareName.trim('/')
            if (share.isEmpty()) "smb://$host$portSuffix" else "smb://$host$portSuffix/$share"
        }
        NetworkProtocol.WEBDAV -> {
            val scheme = if (useHttps) "https" else "http"
            val defaultPort = if (useHttps) 443 else 80
            val portSuffix = if (port != defaultPort) ":$port" else ""
            val path = basePath.trim('/').let { if (it.isEmpty()) "" else "/$it" }
            "$scheme://$host$portSuffix$path"
        }
    }
}

data class RemoteEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

object NetworkServerRepository {
    private const val PREFS_NAME = "iina_network_servers"
    private const val KEY_SERVERS = "servers_json"

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "m2ts", "mts",
        "flv", "wmv", "mpg", "mpeg", "vob", "3gp", "ogv", "rmvb", "asf", "divx", "iso"
    )

    private val SUBTITLE_EXTENSIONS = setOf(
        "srt", "ass", "ssa", "vtt", "sub", "sup", "idx", "smi"
    )

    private val NOISE_TOKENS = setOf(
        "1080p", "2160p", "720p", "480p", "4k", "uhd", "hd", "fhd",
        "bluray", "bdrip", "brrip", "remux", "webrip", "webdl", "web", "dl", "hdtv", "dvdrip",
        "x264", "x265", "h264", "h265", "hevc", "avc", "av1", "vp9", "10bit", "8bit",
        "hdr", "hdr10", "hdr10plus", "dv", "dovi", "sdr",
        "aac", "ac3", "eac3", "ddp", "ddp5", "dts", "dtshd", "truehd", "atmos", "flac", "opus",
        "cht", "chs", "zh", "tc", "sc", "tw", "hk", "cn", "eng", "en", "jpn", "jp", "ja", "kor", "ko",
        "sub", "subs", "srt", "ass", "ssa", "default", "forced", "sdh", "hi", "bilingual", "dual",
        "big5", "gb", "utf8", "繁", "簡", "繁體", "簡體", "中文", "雙語", "中英", "特效"
    )

    private val EPISODE_REGEX = Regex(
        """(?i)(?:s(\d{1,2})\s*e(\d{1,3})|\bep?\.?\s*(\d{1,3})\b|第\s*(\d{1,3})\s*[集話话])"""
    )

    fun isVideoFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTENSIONS
    }

    fun isSubtitleFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in SUBTITLE_EXTENSIONS
    }

    /**
     * Fuzzy partial-name subtitle matcher for files in the same folder.
     * Matches exact prefixes, containment (e.g. "Movie.2024.cht.srt" for "Movie.2024.2160p.REMUX.mkv"),
     * and significant partial token overlap while preventing cross-episode mismatches (e.g. S01E01 vs S01E02).
     */
    fun matchesVideoSubtitle(videoFileName: String, candidateFileName: String): Boolean {
        return subtitleMatchScore(videoFileName, candidateFileName) > 0
    }

    fun subtitleMatchScore(videoFileName: String, candidateFileName: String): Int {
        if (!isSubtitleFileName(candidateFileName)) return 0
        val videoStem = videoFileName.substringBeforeLast('.').lowercase().trim()
        val subStem = candidateFileName.substringBeforeLast('.').lowercase().trim()
        if (videoStem.isEmpty() || subStem.isEmpty()) return 0

        // Prevent mismatched episodes in the same season folder (e.g. S01E01 vs S01E02)
        val vidEp = extractEpisodeKey(videoStem)
        val subEp = extractEpisodeKey(subStem)
        if (vidEp != null && subEp != null && vidEp != subEp) return 0

        val langBonus = if (isTraditionalChineseHint(subStem)) 5 else 0

        // 1. Exact or prefix match
        if (subStem == videoStem ||
            subStem.startsWith("$videoStem.") ||
            subStem.startsWith("${videoStem}_") ||
            subStem.startsWith("$videoStem-") ||
            subStem.startsWith("$videoStem ")
        ) {
            return 100 + langBonus
        }

        // 2. Normalized containment match (handles release tags or shorter subtitle stems)
        val normVideo = normalizeStem(videoStem)
        val normSub = normalizeStem(subStem)
        val cleanSub = stripTrailingLangTags(normSub)
        if (cleanSub.length >= 3 && (normVideo.contains(cleanSub) || cleanSub.contains(normVideo))) {
            return 80 + langBonus
        }

        // 3. Partial token overlap match
        val vidTokens = tokenizeMeaningful(normVideo)
        val subTokens = tokenizeMeaningful(cleanSub)
        if (vidTokens.isEmpty() || subTokens.isEmpty()) return 0

        val shared = vidTokens.intersect(subTokens)
        if (shared.isEmpty()) {
            // Check CJK substring overlap (e.g. Chinese title without spaces)
            val vidCjk = extractCjkRuns(videoStem)
            val subCjk = extractCjkRuns(subStem)
            val cjkMatch = vidCjk.any { vc ->
                subCjk.any { sc ->
                    (vc.length >= 2 && sc.length >= 2) && (vc.contains(sc) || sc.contains(vc))
                }
            }
            return if (cjkMatch) 50 + langBonus else 0
        }

        val overlapRatio = shared.size.toDouble() / minOf(vidTokens.size, subTokens.size).toDouble()
        val hasStrongSingleToken = shared.any { it.length >= 3 }
        return if (shared.size >= 2 || overlapRatio >= 0.5 || (vidEp != null && vidEp == subEp) || hasStrongSingleToken) {
            30 + (shared.size * 10) + langBonus
        } else {
            0
        }
    }

    private fun normalizeStem(stem: String): String {
        return stem.replace(Regex("""[._\-\[\]()（）【】]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun stripTrailingLangTags(norm: String): String {
        val parts = norm.split(' ').toMutableList()
        while (parts.size > 1 && parts.last() in NOISE_TOKENS) {
            parts.removeAt(parts.lastIndex)
        }
        return parts.joinToString(" ")
    }

    private fun tokenizeMeaningful(norm: String): Set<String> {
        return norm.split(' ')
            .map { it.trim() }
            .filter { it.length >= 2 && it !in NOISE_TOKENS }
            .toSet()
    }

    private fun extractEpisodeKey(stem: String): String? {
        val m = EPISODE_REGEX.find(stem) ?: return null
        val s = m.groupValues[1].toIntOrNull()
        val e = m.groupValues[2].toIntOrNull()
            ?: m.groupValues[3].toIntOrNull()
            ?: m.groupValues[4].toIntOrNull()
            ?: return null
        return if (s != null) "s${s}e$e" else "e$e"
    }

    private fun extractCjkRuns(text: String): List<String> {
        return Regex("""[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]{2,}""")
            .findAll(text)
            .map { it.value }
            .toList()
    }

    private fun isTraditionalChineseHint(stem: String): Boolean {
        return stem.contains("cht") || stem.contains("zh-tw") || stem.contains("zh_tw") ||
            stem.contains(".tc") || stem.contains("繁") || stem.contains("big5") || stem.contains("hk")
    }

    fun loadServers(context: Context): List<NetworkServer> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SERVERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val proto = runCatching {
                        NetworkProtocol.valueOf(o.getString("protocol"))
                    }.getOrDefault(NetworkProtocol.SMB)
                    add(
                        NetworkServer(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            name = o.optString("name", o.optString("host")),
                            protocol = proto,
                            host = o.optString("host"),
                            port = o.optInt("port", if (proto == NetworkProtocol.SMB) 445 else 80),
                            shareName = o.optString("shareName"),
                            basePath = o.optString("basePath"),
                            useHttps = o.optBoolean("useHttps", false),
                            username = o.optString("username"),
                            password = o.optString("password")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveServers(context: Context, servers: List<NetworkServer>) {
        val arr = JSONArray()
        for (s in servers) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("protocol", s.protocol.name)
                    put("host", s.host)
                    put("port", s.port)
                    put("shareName", s.shareName)
                    put("basePath", s.basePath)
                    put("useHttps", s.useHttps)
                    put("username", s.username)
                    put("password", s.password)
                }
            )
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SERVERS, arr.toString()).apply()
    }

    fun addOrUpdate(context: Context, server: NetworkServer): List<NetworkServer> {
        val list = loadServers(context).toMutableList()
        val idx = list.indexOfFirst { it.id == server.id }
        if (idx >= 0) list[idx] = server else list.add(server)
        saveServers(context, list)
        return list
    }

    fun delete(context: Context, serverId: String): List<NetworkServer> {
        val list = loadServers(context).filterNot { it.id == serverId }
        saveServers(context, list)
        return list
    }
}
