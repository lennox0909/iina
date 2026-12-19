package io.iina.android.ui.network

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.iina.android.network.DiscoveredServer
import io.iina.android.network.LanDiscovery
import io.iina.android.network.NetworkProtocol
import io.iina.android.network.NetworkServer
import io.iina.android.network.NetworkServerRepository
import io.iina.android.network.RemoteEntry
import io.iina.android.network.SmbClientHelper
import io.iina.android.network.WebDavClientHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(
    onPlayRemoteFile: (server: NetworkServer, entry: RemoteEntry) -> Unit
) {
    val context = LocalContext.current
    val isCompact = LocalConfiguration.current.screenWidthDp < 600
    var servers by remember { mutableStateOf(NetworkServerRepository.loadServers(context)) }
    var activeServer by remember { mutableStateOf<NetworkServer?>(null) }
    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    var editingServer by remember { mutableStateOf<NetworkServer?>(null) }
    var prefillServer by remember { mutableStateOf<NetworkServer?>(null) }
    var showServerDialog by remember { mutableStateOf(false) }

    // Automatic LAN discovery state
    var discoveredServers by remember { mutableStateOf<List<DiscoveredServer>>(emptyList()) }
    var isScanningLan by remember { mutableStateOf(false) }
    var scanTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(activeServer, scanTrigger) {
        if (activeServer != null) {
            isScanningLan = false
            return@LaunchedEffect
        }
        isScanningLan = true
        discoveredServers = emptyList()
        val collectorJob = launch {
            LanDiscovery.discoverServers(context).collect { list ->
                discoveredServers = list
            }
        }
        // Scan actively for 6 seconds (mDNS + /24 subnet scan), then stop listeners to save battery
        delay(6000)
        collectorJob.cancel()
        isScanningLan = false
    }

    LaunchedEffect(activeServer, currentPath, reloadTick) {
        val srv = activeServer ?: return@LaunchedEffect
        isLoading = true
        errorMessage = null
        try {
            entries = when (srv.protocol) {
                NetworkProtocol.SMB -> SmbClientHelper.listDirectory(srv, currentPath)
                NetworkProtocol.WEBDAV -> WebDavClientHelper.listDirectory(srv, currentPath)
            }
        } catch (e: Throwable) {
            android.util.Log.e("IINA-Net", "Failed to connect to ${srv.displayAddress()}", e)
            entries = emptyList()
            val detail = buildString {
                append(e.message ?: e.javaClass.simpleName)
                val causeMsg = e.cause?.message
                if (!causeMsg.isNullOrBlank() && causeMsg != e.message) {
                    append("\n")
                    append(causeMsg)
                }
            }
            errorMessage = detail
        } finally {
            isLoading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (activeServer != null) {
                        IconButton(
                            onClick = {
                                if (currentPath.isEmpty()) {
                                    activeServer = null
                                    entries = emptyList()
                                    errorMessage = null
                                } else {
                                    currentPath = currentPath.substringBeforeLast('/', "")
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                title = {
                    val srv = activeServer
                    if (srv == null) {
                        Text(
                            text = if (isCompact) "網路串流" else "網路串流（SMB / WebDAV）",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Column {
                            Text(
                                text = srv.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (currentPath.isEmpty()) srv.displayAddress() else "/$currentPath",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    if (activeServer == null) {
                        if (isCompact) {
                            IconButton(
                                onClick = { scanTrigger++ },
                                enabled = !isScanningLan
                            ) {
                                if (isScanningLan) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Icon(Icons.Default.Radar, contentDescription = "搜尋區網")
                                }
                            }
                            IconButton(
                                onClick = {
                                    editingServer = null
                                    prefillServer = null
                                    showServerDialog = true
                                }
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "新增伺服器")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { scanTrigger++ },
                                enabled = !isScanningLan,
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                if (isScanningLan) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(if (isScanningLan) "搜尋中…" else "搜尋區網")
                            }
                            Button(
                                onClick = {
                                    editingServer = null
                                    prefillServer = null
                                    showServerDialog = true
                                },
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("新增伺服器")
                            }
                        }
                    } else {
                        IconButton(onClick = { reloadTick++ }) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            val srv = activeServer
            if (srv == null) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Auto-discovered LAN servers section
                    if (isScanningLan || discoveredServers.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 8.dp)
                        ) {
                            Text(
                                text = "區網自動探索（點選快速新增）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            if (isScanningLan) {
                                Text(
                                    text = "正在掃描 mDNS 與同網段裝置…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = "找到 ${discoveredServers.size} 台裝置",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (discoveredServers.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 16.dp)
                            ) {
                                items(discoveredServers, key = { it.key }) { found ->
                                    DiscoveredServerChip(
                                        server = found,
                                        onClick = {
                                            editingServer = null
                                            prefillServer = NetworkServer(
                                                name = found.name,
                                                protocol = found.protocol,
                                                host = found.host,
                                                port = found.port,
                                                basePath = found.basePath,
                                                useHttps = found.useHttps
                                            )
                                            showServerDialog = true
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (servers.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    Icons.Default.Cloud,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(56.dp)
                                )
                                Spacer(Modifier.height(12.dp))
                                Text("尚未儲存任何網路伺服器", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "可點選上方自動搜尋到的區網裝置，或點右上角「新增伺服器」手動輸入",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "已儲存的伺服器",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 300.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            items(servers, key = { it.id }) { server ->
                                ServerCard(
                                    server = server,
                                    onClick = {
                                        activeServer = server
                                        currentPath = if (server.protocol == NetworkProtocol.SMB) {
                                            server.basePath.trim('/')
                                        } else {
                                            ""
                                        }
                                    },
                                    onEdit = {
                                        editingServer = server
                                        prefillServer = null
                                        showServerDialog = true
                                    },
                                    onDelete = {
                                        servers = NetworkServerRepository.delete(context, server.id)
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                when {
                    isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    errorMessage != null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "連線失敗",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(16.dp))
                                Button(onClick = { reloadTick++ }) {
                                    Text("重試連線")
                                }
                            }
                        }
                    }

                    entries.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "此資料夾內沒有子目錄或影片檔案",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 280.dp),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(entries, key = { "${it.isDirectory}:${it.path}" }) { entry ->
                                RemoteEntryCard(
                                    entry = entry,
                                    onClick = {
                                        if (entry.isDirectory) {
                                            currentPath = entry.path
                                        } else {
                                            onPlayRemoteFile(srv, entry)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showServerDialog) {
        ServerEditDialog(
            initial = editingServer ?: prefillServer,
            isNew = editingServer == null,
            onDismiss = { showServerDialog = false },
            onSave = { saved ->
                servers = NetworkServerRepository.addOrUpdate(context, saved)
                showServerDialog = false
            }
        )
    }
}

@Composable
private fun DiscoveredServerChip(
    server: DiscoveredServer,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .width(240.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(
                imageVector = if (server.protocol == NetworkProtocol.SMB) Icons.Default.Dns else Icons.Default.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${server.protocol.label} · ${server.host}:${server.port}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Default.Add,
                contentDescription = "新增",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ServerCard(
    server: NetworkServer,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = if (server.protocol == NetworkProtocol.SMB) Icons.Default.Dns else Icons.Default.Cloud,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    val badgeColor = if (server.protocol == NetworkProtocol.SMB) {
                        Color(0xFF5AA9FF)
                    } else {
                        Color(0xFF2EA043)
                    }
                    Text(
                        text = server.protocol.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = server.displayAddress(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = "編輯", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "刪除", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun RemoteEntryCard(
    entry: RemoteEntry,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (entry.isDirectory) Color(0xFF3A4458).copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    )
            ) {
                Icon(
                    imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Movie,
                    contentDescription = null,
                    tint = if (entry.isDirectory) Color(0xFFFFCA62) else MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.isDirectory && entry.sizeBytes > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formatRemoteSize(entry.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerEditDialog(
    initial: NetworkServer?,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (NetworkServer) -> Unit
) {
    var protocol by remember { mutableStateOf(initial?.protocol ?: NetworkProtocol.SMB) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var portText by remember {
        mutableStateOf(
            (initial?.port ?: if (protocol == NetworkProtocol.SMB) 445 else 80).toString()
        )
    }
    var shareName by remember { mutableStateOf(initial?.shareName ?: "") }
    var basePath by remember { mutableStateOf(initial?.basePath ?: "") }
    var useHttps by remember { mutableStateOf(initial?.useHttps ?: false) }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "新增網路伺服器" else "編輯伺服器") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NetworkProtocol.entries.forEach { p ->
                        FilterChip(
                            selected = protocol == p,
                            onClick = {
                                protocol = p
                                if (initial == null) {
                                    portText = when {
                                        p == NetworkProtocol.SMB -> "445"
                                        useHttps -> "443"
                                        else -> "80"
                                    }
                                }
                            },
                            label = { Text(p.label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("顯示名稱（選填）") },
                    placeholder = { Text("例如：家中 NAS") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("主機 IP 或網域") },
                        placeholder = { Text("192.168.1.100") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("連接埠") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (protocol == NetworkProtocol.SMB) {
                    OutlinedTextField(
                        value = shareName,
                        onValueChange = { shareName = it },
                        label = { Text("共用資料夾名稱（選填，留空將自動列出）") },
                        placeholder = { Text("留空即可自動瀏覽所有共用資料夾") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = basePath,
                        onValueChange = { basePath = it },
                        label = { Text("子路徑（選填）") },
                        placeholder = { Text("例如：4K/Anime") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("使用 HTTPS 加密連線", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = useHttps,
                            onCheckedChange = { checked ->
                                useHttps = checked
                                if (portText == "80" && checked) portText = "443"
                                if (portText == "443" && !checked) portText = "80"
                            }
                        )
                    }
                    OutlinedTextField(
                        value = basePath,
                        onValueChange = { basePath = it },
                        label = { Text("WebDAV 路徑（選填）") },
                        placeholder = { Text("例如：/dav 或 /remote.php/dav/files/user") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                var showPassword by remember { mutableStateOf(false) }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("帳號（匿名/訪客可留空，區分大小寫）") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密碼") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPassword) "隱藏密碼" else "顯示密碼"
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            val canSave = host.isNotBlank()
            Button(
                enabled = canSave,
                onClick = {
                    val cleanHost = host.trim()
                    val defaultPort = when {
                        protocol == NetworkProtocol.SMB -> 445
                        useHttps -> 443
                        else -> 80
                    }
                    val parsedPort = portText.toIntOrNull() ?: defaultPort
                    onSave(
                        NetworkServer(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            name = name.trim().ifEmpty { cleanHost },
                            protocol = protocol,
                            host = cleanHost,
                            port = parsedPort,
                            shareName = shareName.trim(),
                            basePath = basePath.trim(),
                            useHttps = useHttps,
                            username = username.trim(),
                            password = password
                        )
                    )
                }
            ) {
                Text("儲存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun formatRemoteSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    val kb = bytes / 1024.0
    return String.format(Locale.US, "%.0f KB", kb)
}
