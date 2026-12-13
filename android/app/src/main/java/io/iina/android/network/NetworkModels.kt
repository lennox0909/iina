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

    fun isVideoFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTENSIONS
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
