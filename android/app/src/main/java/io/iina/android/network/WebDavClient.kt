package io.iina.android.network

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebDavClientHelper {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val PROPFIND_BODY = """
        <?xml version="1.0" encoding="utf-8" ?>
        <D:propfind xmlns:D="DAV:">
            <D:prop>
                <D:displayname/>
                <D:resourcetype/>
                <D:getcontentlength/>
            </D:prop>
        </D:propfind>
    """.trimIndent().toRequestBody("application/xml; charset=utf-8".toMediaType())

    fun buildUrl(server: NetworkServer, remotePath: String, trailingSlash: Boolean = false): String {
        val scheme = if (server.useHttps) "https" else "http"
        val defaultPort = if (server.useHttps) 443 else 80
        val portSuffix = if (server.port != defaultPort) ":${server.port}" else ""

        val segments = mutableListOf<String>()
        server.basePath.split('/').filter { it.isNotBlank() }.forEach { segments.add(it) }
        remotePath.split('/').filter { it.isNotBlank() }.forEach { segments.add(it) }

        val encodedPath = segments.joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
        val pathPart = if (encodedPath.isEmpty()) "/" else "/$encodedPath" + if (trailingSlash) "/" else ""
        return "$scheme://${server.host}$portSuffix$pathPart"
    }

    private fun Request.Builder.applyAuth(server: NetworkServer): Request.Builder {
        if (server.username.isNotBlank()) {
            header("Authorization", Credentials.basic(server.username, server.password))
        }
        return this
    }

    suspend fun listDirectory(server: NetworkServer, remotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val url = buildUrl(server, remotePath, trailingSlash = true)
            val request = Request.Builder()
                .url(url)
                .method("PROPFIND", PROPFIND_BODY)
                .header("Depth", "1")
                .applyAuth(server)
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 207) {
                    error("WebDAV 請求失敗 (HTTP ${resp.code})")
                }
                val xml = resp.body?.string().orEmpty()
                parsePropfindXml(xml, url, remotePath)
            }
        }

    fun executeRangeRequest(
        server: NetworkServer,
        remotePath: String,
        rangeHeader: String?,
        headOnly: Boolean = false
    ): Response {
        val url = buildUrl(server, remotePath, trailingSlash = false)
        val builder = Request.Builder()
            .url(url)
            .applyAuth(server)
        if (headOnly) {
            builder.head()
        } else {
            builder.get()
            if (!rangeHeader.isNullOrBlank()) {
                builder.header("Range", rangeHeader)
            }
        }
        return httpClient.newCall(builder.build()).execute()
    }

    suspend fun findMatchingSubtitles(server: NetworkServer, videoRemotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val cleanVideo = videoRemotePath.trim('/')
            val parentPath = cleanVideo.substringBeforeLast('/', "")
            val videoName = cleanVideo.substringAfterLast('/')
            try {
                val url = buildUrl(server, parentPath, trailingSlash = true)
                val request = Request.Builder()
                    .url(url)
                    .method("PROPFIND", PROPFIND_BODY)
                    .header("Depth", "1")
                    .applyAuth(server)
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 207) return@withContext emptyList()
                    val xml = resp.body?.string().orEmpty()
                    parsePropfindXml(xml, url, parentPath, includeSubtitlesOnlyFor = videoName)
                        .sortedWith(
                            compareByDescending<RemoteEntry> {
                                NetworkServerRepository.subtitleMatchScore(videoName, it.name)
                            }.thenBy { it.name.lowercase() }
                        )
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

    suspend fun listAllSubtitlesInSameFolder(server: NetworkServer, videoRemotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val cleanVideo = videoRemotePath.trim('/')
            val parentPath = cleanVideo.substringBeforeLast('/', "")
            try {
                val url = buildUrl(server, parentPath, trailingSlash = true)
                val request = Request.Builder()
                    .url(url)
                    .method("PROPFIND", PROPFIND_BODY)
                    .header("Depth", "1")
                    .applyAuth(server)
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 207) return@withContext emptyList()
                    val xml = resp.body?.string().orEmpty()
                    parsePropfindXml(xml, url, parentPath, allSubtitlesOnly = true)
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

    private fun parsePropfindXml(
        xml: String,
        requestedUrl: String,
        currentRelPath: String,
        includeSubtitlesOnlyFor: String? = null,
        allSubtitlesOnly: Boolean = false
    ): List<RemoteEntry> {
        val reqUriPath = runCatching { URI(requestedUrl).path }.getOrDefault("/").trimEnd('/')
        val entries = mutableListOf<RemoteEntry>()

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(StringReader(xml))

        var inResponse = false
        var href = ""
        var isCollection = false
        var contentLength = 0L

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase()
                    when (tag) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            isCollection = false
                            contentLength = 0L
                        }
                        "href" -> if (inResponse) {
                            href = parser.nextText().trim()
                        }
                        "collection" -> if (inResponse) {
                            isCollection = true
                        }
                        "getcontentlength" -> if (inResponse) {
                            contentLength = parser.nextText().trim().toLongOrNull() ?: 0L
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name?.lowercase() == "response" && inResponse) {
                        inResponse = false
                        val itemPath = runCatching {
                            if (href.startsWith("http://") || href.startsWith("https://")) {
                                URI(href).path
                            } else {
                                href
                            }
                        }.getOrDefault(href).trimEnd('/')

                        // Skip the directory itself
                        if (itemPath != reqUriPath && itemPath.isNotEmpty()) {
                            val rawName = itemPath.substringAfterLast('/')
                            val decodedName = runCatching {
                                URLDecoder.decode(rawName, "UTF-8")
                            }.getOrDefault(rawName)

                            if (decodedName.isNotBlank() && !decodedName.startsWith(".")) {
                                val include = when {
                                    allSubtitlesOnly ->
                                        !isCollection && NetworkServerRepository.isSubtitleFileName(decodedName)
                                    includeSubtitlesOnlyFor != null ->
                                        !isCollection && NetworkServerRepository.matchesVideoSubtitle(
                                            includeSubtitlesOnlyFor,
                                            decodedName
                                        )
                                    else ->
                                        isCollection || NetworkServerRepository.isVideoFileName(decodedName)
                                }
                                if (include) {
                                    val relChild = if (currentRelPath.isBlank()) {
                                        decodedName
                                    } else {
                                        "${currentRelPath.trim('/')}/$decodedName"
                                    }
                                    entries.add(
                                        RemoteEntry(
                                            name = decodedName,
                                            path = relChild,
                                            isDirectory = isCollection,
                                            sizeBytes = contentLength
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        return entries.sortedWith(
            compareByDescending<RemoteEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }
}
