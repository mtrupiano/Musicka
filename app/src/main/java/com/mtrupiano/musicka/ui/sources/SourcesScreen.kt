package com.mtrupiano.musicka.ui.sources

import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mtrupiano.musicka.data.LocalNetworkPermission
import com.mtrupiano.musicka.data.NetworkIdentity
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.SourceType
import com.mtrupiano.musicka.data.db.TrustedNetworkEntity
import com.mtrupiano.musicka.data.smb.SmbCredentials
import com.mtrupiano.musicka.data.smb.SmbLocation
import com.mtrupiano.musicka.ui.SourcesViewModel
import com.mtrupiano.musicka.ui.library.ScanBanner
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(vm: SourcesViewModel) {
    val sources by vm.sources.collectAsStateWithLifecycle()
    val scan by vm.scanState.collectAsStateWithLifecycle()
    val trusted by vm.trustedNetworks.collectAsStateWithLifecycle()
    var addMenu by remember { mutableStateOf(false) }
    var addSmb by remember { mutableStateOf(false) }
    var editSmb by remember { mutableStateOf<SourceEntity?>(null) }
    var confirmRemove by remember { mutableStateOf<SourceEntity?>(null) }
    var networksFor by remember { mutableStateOf<SourceEntity?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::addFolder)
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val withPermissions = rememberPermissionGate()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Sources") },
                actions = {
                    IconButton(onClick = { if (sources?.any { it.type == SourceType.SMB } == true) withPermissions(LOCAL_NETWORK) { vm.rescanAll() } else vm.rescanAll() }, enabled = !scan.running) { Icon(Icons.Filled.Refresh, "Rescan all") }
                },
            )
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(onClick = { addMenu = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add source") })
                DropdownMenu(addMenu, { addMenu = false }) {
                    if (sources?.none { it.type == SourceType.MEDIA_STORE } == true) {
                        DropdownMenuItem(text = { Text("Device music") }, leadingIcon = { Icon(Icons.Filled.PhoneAndroid, null) }, onClick = { addMenu = false; vm.addDeviceMusic() })
                    }
                    DropdownMenuItem(text = { Text("Folder (incl. USB / SD card)") }, leadingIcon = { Icon(Icons.Filled.FolderOpen, null) }, onClick = { addMenu = false; pickFolder.launch(null) })
                    DropdownMenuItem(text = { Text("Network share (SMB)") }, leadingIcon = { Icon(Icons.Filled.Dns, null) }, onClick = { addMenu = false; addSmb = true })
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScanBanner(scan)
            val list = sources
            if (list == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.id }) { s ->
                    SourceRow(
                        s,
                        networks = trusted[s.id].orEmpty(),
                        scanning = scan.running && scan.sourceName == s.name,
                        onRescan = { if (s.type == SourceType.SMB) withPermissions(LOCAL_NETWORK) { vm.rescan(s) } else vm.rescan(s) },
                        onToggle = { vm.setEnabled(s, it) },
                        onRemove = { confirmRemove = s },
                        onEdit = { editSmb = s },
                        onTrustedNetworks = { networksFor = s },
                    )
                }
                if (list.isEmpty()) item {
                    Text(
                        "No sources yet. Add your device's music library, any folder (including USB drives), or an SMB share on your NAS or computer.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }

    if (addSmb) SmbDialog(vm, withPermissions, existing = null, hasTrustedNetworks = false, onDismiss = { addSmb = false })
    editSmb?.let { SmbDialog(vm, withPermissions, existing = it, hasTrustedNetworks = !trusted[it.id].isNullOrEmpty(), onDismiss = { editSmb = null }) }
    networksFor?.let { selected ->
        // Follow the live row so a forgotten server pin shows straight away.
        val s = sources?.firstOrNull { it.id == selected.id } ?: selected
        TrustedNetworksDialog(
            source = s,
            networks = trusted[s.id].orEmpty(),
            vm = vm,
            onTrustCurrent = {
                withPermissions(LOCAL_NETWORK) {
                    scope.launch {
                        val label = vm.trustCurrentNetwork(s)
                        snackbar.showSnackbar(label?.let { "${s.name} will also sign in on $it" } ?: "Connect to Wi-Fi, Ethernet or a VPN first")
                    }
                }
            },
            onDismiss = { networksFor = null },
        )
    }
    confirmRemove?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove “${s.name}”?") },
            text = { Text("Its ${s.trackCount} tracks will be removed from the library and playlists. Files are not deleted.") },
            confirmButton = { TextButton(onClick = { vm.remove(s); confirmRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

/** Permissions needed to reach a share on the local network (empty before Android 17). */
private val LOCAL_NETWORK = LocalNetworkPermission.toRequest

/**
 * Returns a function that asks for any of the given permissions not yet granted, then runs the action
 * whether or not they were granted, so a denial surfaces as a clear connection error instead of nothing.
 */
@Composable
private fun rememberPermissionGate(): (Array<String>, () -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pending?.invoke()
        pending = null
    }
    return { permissions, action ->
        val missing = permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            action()
        } else {
            pending = action
            launcher.launch(missing.toTypedArray())
        }
    }
}

@Composable
private fun SourceRow(
    s: SourceEntity,
    networks: List<TrustedNetworkEntity>,
    scanning: Boolean,
    onRescan: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
    onTrustedNetworks: () -> Unit,
) {
    val needsTrust = s.type == SourceType.SMB && !s.username.isNullOrBlank()
    var menu by remember { mutableStateOf(false) }
    val icon = when (s.type) {
        SourceType.MEDIA_STORE -> Icons.Filled.PhoneAndroid
        SourceType.LOCAL_FOLDER -> Icons.Filled.FolderOpen
        SourceType.SMB -> Icons.Filled.Dns
    }
    val subtitle = buildString {
        when (s.type) {
            SourceType.MEDIA_STORE -> append("All music indexed by Android")
            SourceType.LOCAL_FOLDER -> append("Folder")
            SourceType.SMB -> append(s.uri.removePrefix("smb://"))
        }
        append(" · ${s.trackCount} tracks")
        s.lastScanAt?.let { append(" · scanned ${DateUtils.getRelativeTimeSpanString(it)}") }
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        ListItem(
            headlineContent = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Column {
                    Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (needsTrust) {
                        if (networks.isNotEmpty()) {
                            val names = networks.map { it.label }
                            val text = if (names.size <= 2) names.joinToString(" or ") else "${names.first()} and ${names.size - 1} other networks"
                            Text("Signs in only on $text", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        } else {
                            Text("Not tied to a network: won't sign in until you trust one", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    s.lastScanError?.let { Text("Last scan failed: $it", color = MaterialTheme.colorScheme.error, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
            },
            leadingContent = { if (scanning) CircularProgressIndicator(Modifier.padding(2.dp)) else Icon(icon, null) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s.enabled, onCheckedChange = onToggle)
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Rescan") }, leadingIcon = { Icon(Icons.Filled.Refresh, null) }, onClick = { menu = false; onRescan() })
                            if (s.type == SourceType.SMB) {
                                DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, enabled = !scanning, onClick = { menu = false; onEdit() })
                            }
                            if (needsTrust) {
                                DropdownMenuItem(text = { Text("Trusted networks") }, leadingIcon = { Icon(Icons.Filled.Wifi, null) }, onClick = { menu = false; onTrustedNetworks() })
                            }
                            DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun SmbDialog(
    vm: SourcesViewModel,
    withPermissions: (Array<String>, () -> Unit) -> Unit,
    /** The share being edited, or null to add a new one. */
    existing: SourceEntity?,
    hasTrustedNetworks: Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val original = remember(existing) { existing?.let { runCatching { SmbLocation.parse(it.uri) }.getOrNull() } }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var host by remember { mutableStateOf(original?.host.orEmpty()) }
    var port by remember { mutableStateOf((original?.port ?: SmbLocation.DEFAULT_PORT).toString()) }
    var share by remember { mutableStateOf(original?.share.orEmpty()) }
    var path by remember { mutableStateOf(original?.path.orEmpty()) }
    var user by remember { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf(existing?.domain.orEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun location(): SmbLocation? = runCatching {
        SmbLocation(
            host = host.trim().removePrefix("smb://").removePrefix("\\\\").trimEnd('/', '\\'),
            port = port.toIntOrNull() ?: SmbLocation.DEFAULT_PORT,
            share = share.trim().trim('/', '\\'),
            path = path.trim().replace('\\', '/').trim('/'),
        )
    }.getOrNull()?.takeIf { it.host.isNotEmpty() && it.share.isNotEmpty() }

    fun creds() = SmbCredentials(user.trim().ifEmpty { null }, password, domain.trim().ifEmpty { null })

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add network share" else "Edit network share") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(host, { host = it; status = null }, label = { Text("Server (hostname or IP)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(share, { share = it; status = null }, label = { Text("Share") }, singleLine = true, modifier = Modifier.weight(2f))
                    OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(path, { path = it; status = null }, label = { Text("Folder in share (optional)") }, placeholder = { Text("Music/FLAC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(user, { user = it; status = null }, label = { Text("Username (blank for guest)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it; status = null }, label = { Text(if (existing?.encryptedPassword != null && user == existing.username) "Password (blank keeps current)" else "Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(domain, { domain = it }, label = { Text("Domain / workgroup (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(name, { name = it }, label = { Text("Display name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = location() != null && !testing, onClick = {
                        val loc = location() ?: return@TextButton
                        testing = true
                        status = null
                        withPermissions(LOCAL_NETWORK) {
                            scope.launch {
                                val result = vm.testSmb(loc, creds(), editing = existing?.takeIf { user == it.username })
                                status = result.fold({ true to "Connected" }, { false to (it.message ?: it.toString()) })
                                testing = false
                            }
                        }
                    }) { Text("Test connection") }
                    if (testing) CircularProgressIndicator(Modifier.padding(start = 8.dp))
                }
                status?.let { (ok, msg) ->
                    Text(msg, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (original != null && location()?.let { it != original } == true) {
                    Text(
                        "Changing the server, share or folder rescans this source. Tracks that aren't found at the new location are removed from the library and playlists.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (user.isNotBlank() && !hasTrustedNetworks) {
                    Text(
                        "To protect your password, Musicka will only sign in to this share on the network you're connected to now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = location() != null, onClick = {
                val loc = location() ?: return@TextButton
                val save = {
                    if (existing == null) vm.addSmb(name.trim(), loc, creds()) else vm.updateSmb(existing, name.trim(), loc, creds())
                    onDismiss()
                }
                withPermissions(LOCAL_NETWORK, save)
            }) { Text(if (existing == null) "Add & scan" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * The networks a share's password may be sent on. Adding another (say, a VPN back home) keeps the rest;
 * the pinned server identity still has to match on every one of them.
 */
@Composable
private fun TrustedNetworksDialog(
    source: SourceEntity,
    networks: List<TrustedNetworkEntity>,
    vm: SourcesViewModel,
    onTrustCurrent: () -> Unit,
    onDismiss: () -> Unit,
) {
    var current by remember { mutableStateOf<NetworkIdentity.Current?>(null) }
    var checked by remember { mutableStateOf(false) }
    // Re-read when the list changes, e.g. right after trusting the current network.
    LaunchedEffect(networks) {
        current = vm.currentNetwork()
        checked = true
    }
    val currentTrusted = current?.let { c -> networks.any { it.networkId == c.id } } == true

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trusted networks") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Musicka only sends this share's password on these networks. Add each network you reach it from, such as home Wi-Fi and a VPN back home. Only trust networks you control.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (networks.isEmpty()) {
                    Text("None yet, so this share won't sign in.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                networks.forEach { n ->
                    val legacy = n.networkId.startsWith(NetworkIdentity.LEGACY_SSID_PREFIX)
                    val here = n.networkId == current?.id
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.label, style = MaterialTheme.typography.bodyMedium)
                            when {
                                here -> Text("Connected now", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                legacy -> Text("From an older version; can't be checked any more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        IconButton(onClick = { vm.untrustNetwork(source, n.networkId) }) { Icon(Icons.Filled.Delete, "Stop trusting ${n.label}") }
                    }
                }
                when {
                    !checked -> {}
                    current == null -> Text(
                        "You're not on Wi-Fi, Ethernet or a VPN right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    !currentTrusted -> TextButton(onClick = onTrustCurrent) {
                        Icon(Icons.Filled.Add, null)
                        Text("Trust this network: ${current!!.label}", Modifier.padding(start = 8.dp))
                    }
                }
                if (source.serverIdentity != null) {
                    HorizontalDivider()
                    Text(
                        "This share's server identity is pinned. If you replaced or renamed the server, forget it and the next sign-in on a trusted network will pin the new one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { vm.forgetServerIdentity(source) }) { Text("Forget server") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
