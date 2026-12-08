package com.emi.tuyeasie.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.emi.tuyeasie.data.CameraOnvifRepository
import com.emi.tuyeasie.data.IntegrationKeys
import com.emi.tuyeasie.data.IntegrationStatus
import com.emi.tuyeasie.data.TuyaLocalProfileOption
import com.emi.tuyeasie.hass.IntegrationStore
import com.emi.tuyeasie.ui.theme.LocalHaBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceScreen(state: OnboardingUiState, viewModel: OnboardingViewModel, onOpenSettings: () -> Unit, onRename: (String, Boolean) -> Unit, onUnpair: () -> Unit) {
    val device = checkNotNull(state.activatedDevice) { "Device screen without a device" }
    val busy = state.renaming || state.removingIntegrations.isNotEmpty() || state.activationStatus == ActivationStatus.ACTIVATING || state.onvifStatus == OnvifStatus.CONFIGURING ||
        state.integrationOptions.any { it.status == IntegrationStatus.ADDING }
    val bar = LocalHaBar.current
    var menuOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var dataPointsOpen by rememberSaveable(device.deviceId) { mutableStateOf(false) }
    if (dataPointsOpen) {
        DataPointsScreen(state, viewModel) {
            dataPointsOpen = false
            viewModel.quickRefreshDevice()
        }
        return
    }
    BackHandler { if (!busy) viewModel.closeDeviceScreen() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = bar.container, titleContentColor = bar.content,
                    navigationIconContentColor = bar.content, actionIconContentColor = bar.content),
                navigationIcon = {
                    IconButton(onClick = viewModel::closeDeviceScreen, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text(device.name) },
                actions = {
                    IconButton(onClick = viewModel::refreshDevice, enabled = !busy && state.scanStatus == ScanStatus.IDLE) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Find the device again and check it is online")
                    }
                    Box {
                    IconButton(onClick = { menuOpen = true }, enabled = !busy) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More for ${device.name}")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menuOpen = false; renameOpen = true })
                        DropdownMenuItem(text = { Text("Unpair", color = MaterialTheme.colorScheme.error) }, onClick = { menuOpen = false; onUnpair() })
                    }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AddressCard(state)
            HomeAssistantIntegrationsCard(state, viewModel, onOpenSettings)
            NetworkCard(state, viewModel)
            DataPointsLink(state) { dataPointsOpen = true }
            AdvancedCard(state, viewModel)
        }
    }
    if (renameOpen) RenameDialog(device.name, state.integrationOptions.any { it.entryId != null }, onRename) { renameOpen = false }
}

@Composable
private fun RenameDialog(current: String, inHomeAssistant: Boolean, onRename: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(current) }
    var entityIds by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename device") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("The name changes in Tuya and on everything added to Home Assistant.", style = MaterialTheme.typography.bodyMedium)
                if (inHomeAssistant) CheckRow("Also change Home Assistant entity IDs", entityIds) { entityIds = !entityIds }
                if (entityIds) Text("Automations and dashboards that use the old IDs will need updating.", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onRename(name.trim(), entityIds) }, enabled = name.isNotBlank() && name.trim() != current) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun HomeAssistantIntegrationsCard(state: OnboardingUiState, viewModel: OnboardingViewModel, onOpenSettings: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    var removing by remember { mutableStateOf<String?>(null) }
    var pickingProfile by remember { mutableStateOf(false) }
    val tuyaLocalProfiles = state.networkReport?.tuyaLocalProfiles.orEmpty()
    HaCard(title = "Home Assistant") {
        if (!state.settings.homeAssistantConfigured) {
            EntityRow(icon = { EntityIcon(Icons.Outlined.Home, RowTone.NEUTRAL) }, title = "Not set up", state = "Add a URL and token to add this device") {
                CardAction("Settings", onOpenSettings)
            }
            return@HaCard
        }
        state.connectionError?.let { error ->
            EntityRow(icon = { EntityIcon(Icons.Outlined.Home, RowTone.FAILED) }, title = "Connection", state = error, tone = RowTone.FAILED) {
                CardAction("Settings", onOpenSettings)
            }
        }
        if (state.integrationOptions.isEmpty() && state.scanStatus == ScanStatus.IDLE) CardText("Nothing on this device can be added to Home Assistant.")
        state.integrationOptions.forEach { option ->
            val tone = when (option.status) {
                IntegrationStatus.ADDED -> RowTone.OK
                IntegrationStatus.ADDING -> RowTone.WORKING
                IntegrationStatus.FAILED -> RowTone.FAILED
                IntegrationStatus.AVAILABLE -> RowTone.NEUTRAL
            }
            val beingRemoved = option.key in state.removingIntegrations
            val recommended = option.status == IntegrationStatus.AVAILABLE && option.key == state.tuyaRecommendation?.key
            EntityRow(
                icon = { EntityIcon(categoryIcon(state.activatedDevice?.category), tone, busy = beingRemoved || option.status == IntegrationStatus.ADDING) },
                title = if (recommended) "${option.label} (Recommended)" else option.label,
                state = when {
                    beingRemoved -> "Removing…"
                    // Only the Tuya protocol steps report progress; every other add is a single request.
                    option.status == IntegrationStatus.ADDING -> state.integrationProgress[option.key] ?: "Adding…"
                    option.status == IntegrationStatus.ADDED -> option.profile?.let { "Added · ${it.label}" } ?: "Added to Home Assistant"
                    option.status == IntegrationStatus.FAILED -> checkNotNull(option.error)
                    recommended -> checkNotNull(state.tuyaRecommendation).reason
                    else -> "Not added"
                },
                tone = tone,
                onLongClick = if (option.status == IntegrationStatus.ADDED && !beingRemoved) { { removing = option.key } } else null
            ) {
                if (!beingRemoved) when (option.status) {
                    IntegrationStatus.ADDED -> {
                        if (option.key == IntegrationKeys.TUYA_LOCAL && tuyaLocalProfiles.size > 1) {
                            CardAction("Profile", { pickingProfile = true })
                        }
                        CardAction("Open", { viewModel.openIntegration(option.key, uriHandler::openUri) })
                    }
                    IntegrationStatus.ADDING -> Unit
                    IntegrationStatus.AVAILABLE, IntegrationStatus.FAILED -> CardAction(
                        "Add",
                        { viewModel.addIntegration(option.key) },
                        enabled = canAddIntegration(option.key, state.networkReport)
                    )
                }
            }
        }
        MissingRecommendationRow(state, viewModel)
        if (state.integrationOptions.any { it.status == IntegrationStatus.ADDED }) {
            Text(
                "Hold an added integration to remove it from Home Assistant.",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
    }
    if (state.integrationChooserVisible) IntegrationChooserDialog(state, viewModel)
    if (pickingProfile) {
        val tuyaLocal = state.integrationOptions.firstOrNull { it.key == IntegrationKeys.TUYA_LOCAL && it.status == IntegrationStatus.ADDED }
        if (tuyaLocal != null && tuyaLocalProfiles.size > 1) {
            val canSwitchToLocalTuya = state.integrationOptions.any {
                it.key == IntegrationKeys.LOCAL_TUYA && it.status == IntegrationStatus.AVAILABLE
            }
            TuyaLocalProfileDialog(
                profiles = tuyaLocalProfiles,
                currentProfile = tuyaLocal.profile,
                deviceName = state.activatedDevice?.name,
                canSwitchToLocalTuya = canSwitchToLocalTuya,
                onConfirm = { pickingProfile = false; viewModel.changeTuyaLocalProfile(it) },
                onSwitchToLocalTuya = { pickingProfile = false; viewModel.switchTuyaLocalToLocalTuya() },
                onDismiss = { pickingProfile = false }
            )
        } else {
            pickingProfile = false
        }
    }
    removing?.let { key ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove from Home Assistant?") },
            text = { Text("${state.integrationOptions.single { it.key == key }.label} will be removed from Home Assistant. The device stays paired.") },
            confirmButton = {
                TextButton(onClick = { removing = null; viewModel.removeIntegration(key) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
}

// The better integration for this device is not installed in Home Assistant, so it has no row to add it from.
@Composable
private fun MissingRecommendationRow(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val recommendation = state.tuyaRecommendation ?: return
    val handlers = state.homeAssistantHandlers ?: return
    if (recommendation.key in handlers) return
    EntityRow(
        icon = { EntityIcon(categoryIcon(state.activatedDevice?.category), RowTone.NEUTRAL) },
        title = "${checkNotNull(TUYA_INTEGRATION_LABELS[recommendation.key]) { "No label for ${recommendation.key}" }} (Recommended)",
        state = "${recommendation.reason} · Not installed"
    ) {
        CardAction("Install", { viewModel.offerInstall(listOf(recommendation.key)) }, enabled = state.installProgress == null)
    }
}

/** Offers to install missing Tuya integrations through Marketplace or HACS, or explains how to get HACS first. */
@Composable
fun InstallIntegrationsDialog(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val offer = state.installOffer ?: return
    val uriHandler = LocalUriHandler.current
    val names = offer.keys.joinToString(" and ") { checkNotNull(TUYA_INTEGRATION_LABELS[it]) { "No label for $it" } }
    val installing = state.installProgress != null
    val store = offer.store
    AlertDialog(
        onDismissRequest = { if (!installing) viewModel.dismissInstallOffer() },
        title = { Text("Install $names?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (store) {
                    IntegrationStore.MARKETPLACE -> Text(
                        "Your Home Assistant doesn't have $names, which Tuyeasie uses to add Tuya devices. " +
                            "Tuyeasie can install them through Home Assistant Marketplace. If Home Assistant needs a restart to load them, it will be offline for a minute or two."
                    )
                    IntegrationStore.HACS -> Text(
                        "Your Home Assistant doesn't have $names, which Tuyeasie uses to add Tuya devices. " +
                            "Tuyeasie can install them through HACS. Home Assistant then restarts, which takes it offline for a minute or two."
                    )
                    null -> Text(
                        "Your Home Assistant doesn't have $names, which Tuyeasie uses to add Tuya devices. " +
                            "Installing them needs Home Assistant Marketplace (2026.11+) or HACS, neither of which is set up in your Home Assistant."
                    )
                }
                state.installProgress?.let { StatusLine(it, busy = true) }
                state.installError?.let { InlineError(it) }
            }
        },
        confirmButton = {
            when (store) {
                IntegrationStore.MARKETPLACE -> TextButton(onClick = viewModel::confirmInstall, enabled = !installing) {
                    Text(if (state.installError != null) "Try again" else "Install")
                }
                IntegrationStore.HACS -> TextButton(onClick = viewModel::confirmInstall, enabled = !installing) {
                    Text(if (state.installError != null) "Try again" else "Install and restart")
                }
                null -> TextButton(onClick = { uriHandler.openUri(HACS_SETUP_URL) }) { Text("HACS guide") }
            }
        },
        dismissButton = { TextButton(onClick = viewModel::dismissInstallOffer, enabled = !installing) { Text("Not now") } }
    )
}

private fun canAddIntegration(key: String, report: com.emi.tuyeasie.data.NetworkReport?): Boolean {
    if (report == null) return false
    val streams = report.onvif?.streams.orEmpty().ifEmpty { report.portScanStreams }
    return when {
        key == IntegrationKeys.TUYA_LOCAL || key == IntegrationKeys.LOCAL_TUYA -> report.ip != null
        key == IntegrationKeys.ONVIF -> report.onvif != null
        key == IntegrationKeys.GENERIC -> streams.isNotEmpty()
        key.startsWith("${IntegrationKeys.GENERIC}:") -> key.substringAfter(':').toIntOrNull()?.let { it in streams.indices } == true
        else -> false
    }
}

private const val HACS_SETUP_URL = "https://hacs.xyz/docs/use/"

@Composable
private fun IntegrationChooserDialog(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val selected = state.chooserSelection
    AlertDialog(
        onDismissRequest = viewModel::dismissIntegrationChooser,
        title = { Text("Add to Home Assistant") },
        text = {
            Column {
                state.integrationOptions.filter { it.status == IntegrationStatus.AVAILABLE }.forEach { option ->
                    val label = if (option.key == state.tuyaRecommendation?.key) "${option.label} (recommended)" else option.label
                    CheckRow(label, option.key in selected) { viewModel.toggleChooserOption(option.key) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = viewModel::addChosenIntegrations, enabled = selected.isNotEmpty()) {
                Text(if (selected.isEmpty()) "Add" else "Add ${selected.size}")
            }
        },
        dismissButton = { TextButton(onClick = viewModel::dismissIntegrationChooser) { Text("Skip") } }
    )
}

@Composable
private fun TuyaLocalProfileDialog(
    profiles: List<TuyaLocalProfileOption>,
    currentProfile: TuyaLocalProfileOption?,
    deviceName: String?,
    canSwitchToLocalTuya: Boolean,
    onConfirm: (TuyaLocalProfileOption) -> Unit,
    onSwitchToLocalTuya: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedValue by remember(profiles, currentProfile) {
        mutableStateOf(currentProfile?.value ?: profiles.first().value)
    }
    var query by remember(profiles) { mutableStateOf("") }
    val filtered = remember(profiles, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) profiles
        else profiles.filter { it.label.lowercase().contains(q) || it.configType.lowercase().contains(q) }
    }
    val selectedOption = filtered.firstOrNull { it.value == selectedValue }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change Tuya Local profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Tuya Local found ${profiles.size} matching profiles${deviceName?.let { " for $it" } ?: ""}. Changing it recreates the Tuya Local entry in Home Assistant.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (profiles.size > 8) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Filter profiles") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (filtered.isEmpty()) {
                    Text("No profiles match \"$query\".", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(filtered, key = { it.value }) { option ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.RadioButton) { selectedValue = option.value }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RadioButton(selected = selectedValue == option.value, onClick = null)
                                Text(option.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                if (canSwitchToLocalTuya) {
                    TextButton(
                        onClick = onSwitchToLocalTuya,
                        modifier = Modifier.align(Alignment.End)
                    ) { Text("None of these, use Local Tuya") }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(checkNotNull(selectedOption)) },
                enabled = selectedOption != null && selectedOption.value != currentProfile?.value
            ) { Text("Change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AddressCard(state: OnboardingUiState) {
    val report = state.networkReport ?: return
    HaCard(title = null) {
        EntityRow(
            icon = { EntityIcon(Icons.Outlined.Router, RowTone.NEUTRAL) },
            title = report.ip ?: "No LAN address found",
            state = state.online?.let { if (it) "Online" else "Offline" },
            tone = when (state.online) {
                true -> RowTone.OK
                false -> RowTone.FAILED
                null -> RowTone.NEUTRAL
            }
        )
    }
}

@Composable
private fun NetworkCard(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val report = state.networkReport
    val scanning = state.scanStatus == ScanStatus.SCANNING
    HaCard(title = "Network", actions = { CardAction(if (report == null) "Scan" else "Rescan", viewModel::rescanNetwork, enabled = !scanning) }) {
        if (scanning) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val fraction = state.scanFraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    checkNotNull(state.scanProgress) { "Scanning without progress" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        state.scanError?.let { InlineError(it) }
        if (report == null) {
            if (!scanning && state.scanError == null) CardText("Not scanned yet.")
            return@HaCard
        }
        if (!scanning) {
            val now = System.currentTimeMillis()
            CardText(
                if (now - report.scannedAt < DateUtils.MINUTE_IN_MILLIS) "Ports last scanned less than a minute ago."
                else "Ports last scanned ${DateUtils.getRelativeTimeSpanString(report.scannedAt, now, DateUtils.MINUTE_IN_MILLIS)}."
            )
            if (report.openPorts.isEmpty()) CardText("No open TCP ports.")
        }
        report.openPorts.forEach { port ->
            EntityRow(
                icon = { EntityIcon(Icons.Outlined.Lan, RowTone.NEUTRAL) },
                title = port.description,
                state = listOfNotNull("Port ${port.port}", port.detail).joinToString(" · ")
            )
        }
    }
}

@Composable
private fun DataPointsLink(state: OnboardingUiState, onOpen: () -> Unit) {
    val points = checkNotNull(state.capabilities) { "Data points without device schema" }.dataPoints
    if (points.isEmpty()) return
    val writable = points.count { it.writable }
    HaCard(title = null) {
        EntityRow(
            icon = { EntityIcon(Icons.Outlined.Tune, RowTone.NEUTRAL) },
            title = "Data points",
            state = listOfNotNull(
                writable.takeIf { it > 0 }?.let { "$it controls" },
                (points.size - writable).takeIf { it > 0 }?.let { "$it read-only" }
            ).joinToString(" · "),
            onClick = onOpen
        ) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun AdvancedCard(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val device = checkNotNull(state.activatedDevice) { "Advanced section without a device" }
    val record = state.onvifRecord
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var username by remember(device.deviceId, record?.username) { mutableStateOf(record?.username ?: CameraOnvifRepository.DEFAULT_USERNAME) }
    var password by remember(device.deviceId, record?.password) { mutableStateOf(record?.password ?: CameraOnvifRepository.DEFAULT_PASSWORD) }
    val info = state.networkReport?.onvif
    val main = record?.mainUrl ?: info?.streams?.firstOrNull()?.url ?: state.networkReport?.portScanStreams?.firstOrNull()?.url
    val sub = record?.subUrl ?: info?.streams?.getOrNull(1)?.url ?: state.networkReport?.portScanStreams?.getOrNull(1)?.url
    fun copy(label: String, value: String) = clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    HaCard(title = null) {
        Disclosure("Advanced") {
            CopyField("Device ID", device.deviceId) { copy("Tuya device ID", device.deviceId) }
            SecretField("Local key", device.localKey, state.showLocalKey, viewModel::toggleLocalKeyVisibility) { clipboard.setPrimaryClip(sensitiveClip("Tuya local key", device.localKey)) }
            CopyField("Product ID (cloud)", device.productId) { copy("Tuya cloud product ID", device.productId) }
            state.networkReport?.productKey?.let { CopyField("Product key (local)", it) { copy("Tuya local product key", it) } }
            state.networkReport?.uuid?.let { CopyField("UUID", it) { copy("Tuya device UUID", it) } }
            state.networkReport?.protocolVersion?.let { CopyField("Protocol version", it) { copy("Tuya protocol version", it) } }
            device.category?.let { CopyField("Category", it) { copy("Tuya category", it) } }
            // Tuya reports an empty MAC for some devices.
            state.capabilities?.mac?.takeIf { it.isNotBlank() }?.let { CopyField("MAC address", it) { copy("MAC address", it) } }
            state.networkReport?.addressSource?.let { CopyField("Address found by", it.label) { copy("Address source", it.label) } }
            if (info == null && record == null && state.capabilities?.tuyaOnvif != true && main == null) return@Disclosure
            info?.let { CopyField("ONVIF service URL", it.serviceUrl) { clipboard.setPrimaryClip(ClipData.newPlainText("ONVIF service URL", it.serviceUrl)) } }
            main?.let { CopyField("Main RTSP URL", it) { clipboard.setPrimaryClip(ClipData.newPlainText("Main RTSP URL", it)) } }
            sub?.let { CopyField("Substream RTSP URL", it) { clipboard.setPrimaryClip(ClipData.newPlainText("Substream RTSP URL", it)) } }
            OutlinedTextField(username, { username = it }, label = { Text("ONVIF username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            PasswordInput("ONVIF password", password) { password = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CardAction("Save credentials", { viewModel.saveDeviceCredentials(username, password) }, enabled = state.scanStatus == ScanStatus.IDLE)
            }
            if (state.capabilities?.tuyaOnvif == true) {
                var newPassword by remember(device.deviceId) { mutableStateOf("") }
                // The camera rejects a change to the password it already has.
                Text("Set a new ONVIF password on the camera", style = MaterialTheme.typography.bodyMedium)
                PasswordInput("New ONVIF password", newPassword) { newPassword = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CardAction("Set on camera", { viewModel.changeCameraOnvifPassword(newPassword) },
                        enabled = newPassword.isNotBlank() && newPassword != record?.password && state.onvifStatus != OnvifStatus.CONFIGURING)
                }
            }
        }
    }
}

@Composable
private fun PasswordInput(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
}

