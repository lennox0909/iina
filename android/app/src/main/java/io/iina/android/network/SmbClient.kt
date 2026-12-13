package io.iina.android.network

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.EnumSet
import java.util.concurrent.TimeUnit

object SmbClientHelper {

    private fun createConfig(): SmbConfig = SmbConfig.builder()
        .withSecurityProvider(BCSecurityProvider())
        .withMultiProtocolNegotiate(true)
        .withTimeout(15, TimeUnit.SECONDS)
        .withSoTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun authenticateSession(conn: Connection, server: NetworkServer): Session {
        if (server.username.isBlank()) {
            return try {
                conn.authenticate(AuthenticationContext.guest())
            } catch (_: Exception) {
                conn.authenticate(AuthenticationContext.anonymous())
            }
        }
        return conn.authenticate(
            AuthenticationContext(server.username, server.password.toCharArray(), "")
        )
    }

    private fun normalizeSmbPath(path: String): String {
        return path.trim('/', '\\').replace('/', '\\')
    }

    /**
     * Resolves (shareName, innerPath) for both explicit-share servers and shareless servers.
     * When server.shareName is blank, the first segment of remotePath is treated as the share name.
     */
    private fun resolveShareAndInnerPath(server: NetworkServer, remotePath: String): Pair<String, String> {
        val configuredShare = server.shareName.trim('/', '\\')
        val cleanRemote = remotePath.trim('/', '\\')
        if (configuredShare.isNotEmpty()) {
            return configuredShare to cleanRemote
        }
        if (cleanRemote.isEmpty()) {
            return "" to ""
        }
        val share = cleanRemote.substringBefore('/')
        val inner = cleanRemote.substringAfter('/', "")
        return share to inner
    }

    suspend fun listDirectory(server: NetworkServer, remotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val (shareName, innerPath) = resolveShareAndInnerPath(server, remotePath)

            val client = SMBClient(createConfig())
            client.use { smb ->
                val connection = smb.connect(server.host, server.port)
                connection.use { conn ->
                    val session = authenticateSession(conn, server)
                    session.use { sess ->
                        // No share specified yet -> enumerate all visible SMB shares via SRVSVC RPC
                        if (shareName.isEmpty()) {
                            val transport = SMBTransportFactories.SRVSVC.getTransport(sess)
                            val srvsvc = ServerService(transport)
                            val shares = srvsvc.shares0
                            return@withContext shares
                                .mapNotNull { it.netName?.trim() }
                                .filter { it.isNotEmpty() && !it.endsWith("$") }
                                .distinct()
                                .sortedBy { it.lowercase() }
                                .map { name ->
                                    RemoteEntry(
                                        name = name,
                                        path = name,
                                        isDirectory = true,
                                        sizeBytes = 0L
                                    )
                                }
                        }

                        val share = sess.connectShare(shareName) as? DiskShare
                            ?: error("無法連線至共用資料夾：$shareName")
                        share.use { disk ->
                            val cleanInner = normalizeSmbPath(innerPath)
                            val items = disk.list(cleanInner)
                            val entries = mutableListOf<RemoteEntry>()

                            for (info in items) {
                                val name = info.fileName ?: continue
                                if (name == "." || name == ".." || name.startsWith(".")) continue
                                val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                                if (!isDir && !NetworkServerRepository.isVideoFileName(name)) continue
                                val childPath = if (remotePath.trim('/').isEmpty()) {
                                    name
                                } else {
                                    "${remotePath.trim('/')}/$name"
                                }
                                entries.add(
                                    RemoteEntry(
                                        name = name,
                                        path = childPath,
                                        isDirectory = isDir,
                                        sizeBytes = info.endOfFile
                                    )
                                )
                            }

                            entries.sortedWith(
                                compareByDescending<RemoteEntry> { it.isDirectory }
                                    .thenBy { it.name.lowercase() }
                            )
                        }
                    }
                }
            }
        }

    suspend fun findMatchingSubtitles(server: NetworkServer, videoRemotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val cleanVideo = videoRemotePath.trim('/', '\\')
            val parentPath = cleanVideo.substringBeforeLast('/', "")
            val videoName = cleanVideo.substringAfterLast('/')
            val (shareName, innerParent) = resolveShareAndInnerPath(server, parentPath)
            if (shareName.isEmpty()) return@withContext emptyList()

            try {
                SMBClient(createConfig()).use { smb ->
                    smb.connect(server.host, server.port).use { conn ->
                        authenticateSession(conn, server).use { sess ->
                            val share = sess.connectShare(shareName) as? DiskShare
                                ?: return@withContext emptyList()
                            share.use { disk ->
                                val items = disk.list(normalizeSmbPath(innerParent))
                                items.mapNotNull { info ->
                                    val name = info.fileName ?: return@mapNotNull null
                                    val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                                    if (isDir) return@mapNotNull null
                                    val score = NetworkServerRepository.subtitleMatchScore(videoName, name)
                                    if (score <= 0) return@mapNotNull null
                                    val childPath = if (parentPath.isEmpty()) name else "$parentPath/$name"
                                    score to RemoteEntry(name, childPath, false, info.endOfFile)
                                }.sortedWith(
                                    compareByDescending<Pair<Int, RemoteEntry>> { it.first }
                                        .thenBy { it.second.name.lowercase() }
                                ).map { it.second }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

    suspend fun listAllSubtitlesInSameFolder(server: NetworkServer, videoRemotePath: String): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val cleanVideo = videoRemotePath.trim('/', '\\')
            val parentPath = cleanVideo.substringBeforeLast('/', "")
            val (shareName, innerParent) = resolveShareAndInnerPath(server, parentPath)
            if (shareName.isEmpty()) return@withContext emptyList()

            try {
                SMBClient(createConfig()).use { smb ->
                    smb.connect(server.host, server.port).use { conn ->
                        authenticateSession(conn, server).use { sess ->
                            val share = sess.connectShare(shareName) as? DiskShare
                                ?: return@withContext emptyList()
                            share.use { disk ->
                                val items = disk.list(normalizeSmbPath(innerParent))
                                items.mapNotNull { info ->
                                    val name = info.fileName ?: return@mapNotNull null
                                    val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                                    if (isDir || !NetworkServerRepository.isSubtitleFileName(name)) {
                                        return@mapNotNull null
                                    }
                                    val childPath = if (parentPath.isEmpty()) name else "$parentPath/$name"
                                    RemoteEntry(name, childPath, false, info.endOfFile)
                                }.sortedBy { it.name.lowercase() }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

    class OpenSmbFile(
        private val client: SMBClient,
        private val connection: Connection,
        private val session: Session,
        private val share: DiskShare,
        val file: SmbFile,
        val sizeBytes: Long
    ) : Closeable {
        override fun close() {
            runCatching { file.close() }
            runCatching { share.close() }
            runCatching { session.close() }
            runCatching { connection.close() }
            runCatching { client.close() }
        }
    }

    fun openForStreaming(server: NetworkServer, remotePath: String): OpenSmbFile {
        val (shareName, innerPath) = resolveShareAndInnerPath(server, remotePath)
        require(shareName.isNotEmpty()) { "缺少 SMB 共用資料夾名稱" }

        val client = SMBClient(createConfig())
        var connection: Connection? = null
        var session: Session? = null
        var share: DiskShare? = null
        var file: SmbFile? = null
        try {
            connection = client.connect(server.host, server.port)
            session = authenticateSession(connection, server)
            share = session.connectShare(shareName) as? DiskShare
                ?: error("無法連線至共用資料夾：$shareName")
            val smbPath = normalizeSmbPath(innerPath)
            file = share.openFile(
                smbPath,
                EnumSet.of(AccessMask.GENERIC_READ),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN,
                null
            )
            val size = file.fileInformation.standardInformation.endOfFile
            return OpenSmbFile(client, connection, session, share, file, size)
        } catch (e: Throwable) {
            runCatching { file?.close() }
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
            throw e
        }
    }
}
