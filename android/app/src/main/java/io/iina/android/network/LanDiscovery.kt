package io.iina.android.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredServer(
    val name: String,
    val host: String,
    val port: Int,
    val protocol: NetworkProtocol,
    val useHttps: Boolean = false,
    val basePath: String = "",
    val source: String // "mDNS" or "區網掃描"
) {
    val key: String get() = "${protocol.name}:$host:$port"
}

object LanDiscovery {

    private data class ServiceTypeSpec(
        val type: String,
        val protocol: NetworkProtocol,
        val useHttps: Boolean,
        val defaultPort: Int
    )

    private val MDNS_SERVICES = listOf(
        ServiceTypeSpec("_smb._tcp.", NetworkProtocol.SMB, false, 445),
        ServiceTypeSpec("_webdav._tcp.", NetworkProtocol.WEBDAV, false, 80),
        ServiceTypeSpec("_webdavs._tcp.", NetworkProtocol.WEBDAV, true, 443)
    )

    private data class ProbePort(
        val port: Int,
        val protocol: NetworkProtocol,
        val useHttps: Boolean,
        val label: String,
        val basePath: String = ""
    )

    private val SUBNET_PROBE_PORTS = listOf(
        ProbePort(445, NetworkProtocol.SMB, false, "SMB 伺服器"),
        ProbePort(5005, NetworkProtocol.WEBDAV, false, "WebDAV (5005)"),
        ProbePort(5006, NetworkProtocol.WEBDAV, true, "WebDAV HTTPS (5006)"),
        ProbePort(5244, NetworkProtocol.WEBDAV, false, "Alist / WebDAV (5244)", "/dav")
    )

    private val nsdExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "IINA-NsdCallback").apply { isDaemon = true }
    }

    /**
     * Runs mDNS (Bonjour) discovery and a fast parallel /24 LAN port scan simultaneously.
     * Emits updated deduplicated lists as servers are found.
     */
    fun discoverServers(context: Context): Flow<List<DiscoveredServer>> = channelFlow {
        val closed = AtomicBoolean(false)
        val found = ConcurrentHashMap<String, DiscoveredServer>()

        fun publish(item: DiscoveredServer) {
            if (closed.get()) return
            val existing = found[item.key]
            // Prefer mDNS entry (has friendly hostname) over raw subnet scan entry
            if (existing == null || (existing.source != "mDNS" && item.source == "mDNS")) {
                found[item.key] = item
                val sorted = found.values.sortedWith(
                    compareBy<DiscoveredServer> { it.protocol.ordinal }
                        .thenBy { it.name.lowercase() }
                        .thenBy { it.host }
                )
                trySend(sorted)
            }
        }

        // 1. Fast /24 subnet port scan (finds Windows SMB, Alist/OpenList, Synology without mDNS)
        val scanJob = launch(Dispatchers.IO) {
            scanLocalSubnet { publish(it) }
        }

        // 2. Android NsdManager (mDNS / Bonjour) for macOS, Synology, QNAP, TrueNAS, Linux Avahi
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val activeCallbacks = mutableListOf<NsdManager.ServiceInfoCallback>()
        // Never shut down the executor passed to NsdManager; Android dispatches
        // onServiceInfoCallbackUnregistered asynchronously after unregister().
        val safeExecutor = Executor { task ->
            if (!closed.get()) {
                runCatching { nsdExecutor.execute(task) }
            }
        }

        if (nsdManager != null) {
            for (spec in MDNS_SERVICES) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                    override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                    override fun onDiscoveryStarted(serviceType: String?) {}
                    override fun onDiscoveryStopped(serviceType: String?) {}
                    override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        if (closed.get()) return
                        resolveNsdService(
                            nsdManager = nsdManager,
                            serviceInfo = serviceInfo,
                            spec = spec,
                            executor = safeExecutor,
                            activeCallbacks = activeCallbacks,
                            onResolved = { publish(it) }
                        )
                    }
                }
                try {
                    nsdManager.discoverServices(spec.type, NsdManager.PROTOCOL_DNS_SD, listener)
                    activeListeners.add(listener)
                } catch (_: Exception) {
                }
            }
        }

        awaitClose {
            closed.set(true)
            scanJob.cancel()
            if (nsdManager != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val snapshot = synchronized(activeCallbacks) { activeCallbacks.toList() }
                    snapshot.forEach { cb ->
                        runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                    }
                }
                activeListeners.forEach { listener ->
                    runCatching { nsdManager.stopServiceDiscovery(listener) }
                }
            }
        }
    }

    private fun resolveNsdService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        spec: ServiceTypeSpec,
        executor: java.util.concurrent.Executor,
        activeCallbacks: MutableList<NsdManager.ServiceInfoCallback>,
        onResolved: (DiscoveredServer) -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}

                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val addr = info.hostAddresses
                        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                        ?.hostAddress ?: return
                    val port = if (info.port > 0) info.port else spec.defaultPort
                    val pathAttr = info.attributes["path"]?.toString(Charsets.UTF_8).orEmpty()
                    onResolved(
                        DiscoveredServer(
                            name = info.serviceName.ifBlank { addr },
                            host = addr,
                            port = port,
                            protocol = spec.protocol,
                            useHttps = spec.useHttps,
                            basePath = pathAttr,
                            source = "mDNS"
                        )
                    )
                }
            }
            try {
                nsdManager.registerServiceInfoCallback(serviceInfo, executor, cb)
                synchronized(activeCallbacks) { activeCallbacks.add(cb) }
            } catch (_: Exception) {
            }
        } else {
            @Suppress("DEPRECATION")
            try {
                nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val addr = info.host?.hostAddress ?: return
                        val port = if (info.port > 0) info.port else spec.defaultPort
                        val pathAttr = info.attributes["path"]?.toString(Charsets.UTF_8).orEmpty()
                        onResolved(
                            DiscoveredServer(
                                name = info.serviceName.ifBlank { addr },
                                host = addr,
                                port = port,
                                protocol = spec.protocol,
                                useHttps = spec.useHttps,
                                basePath = pathAttr,
                                source = "mDNS"
                            )
                        )
                    }
                })
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun scanLocalSubnet(onFound: (DiscoveredServer) -> Unit) = withContext(Dispatchers.IO) {
        val localIp = getLocalIpv4Address() ?: return@withContext
        val prefix = localIp.substringBeforeLast('.')
        val semaphore = Semaphore(48)

        coroutineScope {
            (1..254).map { hostOctet ->
                async {
                    val ip = "$prefix.$hostOctet"
                    if (ip == localIp) return@async
                    semaphore.withPermit {
                        for (probe in SUBNET_PROBE_PORTS) {
                            if (isPortOpen(ip, probe.port, timeoutMs = 200)) {
                                onFound(
                                    DiscoveredServer(
                                        name = "${probe.label} ($ip)",
                                        host = ip,
                                        port = probe.port,
                                        protocol = probe.protocol,
                                        useHttps = probe.useHttps,
                                        basePath = probe.basePath,
                                        source = "區網掃描"
                                    )
                                )
                            }
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private fun isPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun getLocalIpv4Address(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}
