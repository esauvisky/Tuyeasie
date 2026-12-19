package com.emi.tuyeasie.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emi.tuyeasie.data.AddressSource
import com.emi.tuyeasie.data.PortScanner
import com.emi.tuyeasie.data.SavedTuyaAccount
import com.emi.tuyeasie.data.SecureSettingsStore
import com.emi.tuyeasie.data.SettingsBackup
import com.emi.tuyeasie.data.SettingsFileException
import com.emi.tuyeasie.data.TuyaAccountKind
import com.emi.tuyeasie.data.TuyaAccountRepository
import com.emi.tuyeasie.data.TuyaLanScanner
import com.emi.tuyeasie.data.TuyaManagedDevice
import com.emi.tuyeasie.data.TuyaSdkException
import com.emi.tuyeasie.data.clearSessionLocally
import com.emi.tuyeasie.data.isSessionExpiredError
import com.emi.tuyeasie.data.tuyaSdkLock
import com.emi.tuyeasie.hass.HomeAssistantClient
import com.emi.tuyeasie.hass.HomeAssistantException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class AccountDevicesState(
    val saved: SavedTuyaAccount,
    // Tuya's data-center code ("AZ", "EU", "IN", "RU", "AY"), known once the account has signed in on this phone.
    val dataCenter: String? = null,
    val loading: Boolean = false,
    val devices: List<TuyaManagedDevice>? = null,
    val error: String? = null,
    val sessionExpired: Boolean = false
)

sealed interface MyDevicesConfirmation {
    data class Unpair(val saved: SavedTuyaAccount, val deviceId: String, val name: String, val removeFromHomeAssistant: Boolean = true) : MyDevicesConfirmation
    data class Forget(val saved: SavedTuyaAccount, val sessionExpired: Boolean = false) : MyDevicesConfirmation
}

data class MyDevicesUiState(
    val account: AccountDevicesState? = null,
    val confirmation: MyDevicesConfirmation? = null,
    // True from the start of a refresh until the account is loaded and duplicate names are numbered.
    val refreshing: Boolean = false,
    // Devices absent here were never scanned or had no open port, so there is nothing to try.
    val online: Map<String, Boolean> = emptyMap(),
    val unpairingDeviceId: String? = null,
    val actionError: String? = null,
    val backupDialogOpen: Boolean = false,
    // Empty means the backup uses the app-wide key instead of a passphrase.
    val backupPassphrase: String = "",
    val backupPassphraseConfirm: String = "",
    // Set when the file picker opens; lost if Android kills the app meanwhile, along with the passphrase.
    val backupExportPending: Boolean = false,
    val exportingBackup: Boolean = false,
    val backupError: String? = null,
    val backupExported: Boolean = false,
    // The chosen settings file, held until the import is confirmed.
    val importJson: String? = null,
    val importNeedsPassphrase: Boolean = false,
    val importPassphrase: String = "",
    val importing: Boolean = false,
    val importError: String? = null,
    val settingsImported: Boolean = false
)

const val MIN_BACKUP_PASSPHRASE_LENGTH = 8
// A real device was heard 4.5 s after listening began on one run and 8.3 s on another.
private const val MOVED_DEVICE_LISTEN_MILLIS = 12_000

// Tuya lets several devices share a name, but Home Assistant entries are told apart by it. Numbering follows device ID.
fun numberedDuplicateNames(devices: List<TuyaManagedDevice>): Map<String, String> {
    val taken = devices.map { it.name }.toMutableSet()
    return devices.groupBy { it.name }
        .filterValues { it.size > 1 }
        .flatMap { (name, group) ->
            var number = 0
            group.sortedBy { it.deviceId }.map { device ->
                var candidate: String
                do {
                    number++
                    candidate = "$name $number"
                } while (candidate in taken)
                taken += candidate
                device.deviceId to candidate
            }
        }
        .toMap()
}

/** The default name of a newly paired device: its own, or the number after the last device already called that. */
fun nextDeviceName(name: String, taken: Collection<String>): String {
    val numbers = taken.mapNotNull { other ->
        if (other == name) 1
        else other.removePrefix("$name ").takeIf { it != other && it.all(Char::isDigit) }?.toIntOrNull()
    }
    return if (numbers.isEmpty()) name else "$name ${numbers.max() + 1}"
}

class MyDevicesViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SecureSettingsStore(application)
    private val repository = TuyaAccountRepository(application, store)
    private val settingsBackup = SettingsBackup(store)
    private val homeAssistantClient = HomeAssistantClient(store)
    private val sdkLock = tuyaSdkLock
    private var refreshJob: Job? = null
    // What follows a refresh without being part of it: it waits on devices, and refresh() skips while one runs.
    private var followUpJob: Job? = null
    private val _uiState = MutableStateFlow(MyDevicesUiState())
    val uiState: StateFlow<MyDevicesUiState> = _uiState.asStateFlow()

    init {
        // Load cached account/devices without touching ThingHomeSdk so Pair tab keeps its session on startup.
        reloadSavedAccount()
    }

    /** Syncs the saved account from storage without touching ThingHomeSdk (e.g. after Pair tab upgrades or resets it). */
    fun reloadSavedAccount() {
        val saved = repository.savedAccount()
        val existing = _uiState.value.account
        _uiState.update { state ->
            state.copy(
                account = saved?.let {
                    if (existing?.saved == it) existing.copy(dataCenter = store.loadDataCenter(it.account.uid))
                    else AccountDevicesState(
                        it,
                        store.loadDataCenter(it.account.uid),
                        loading = false,
                        devices = store.loadCachedDevices(it.account.uid)
                    )
                }
            )
        }
    }

    fun refresh() {
        // Don't interrupt an already-running refresh (for example switching to Devices right after app launch).
        if (refreshJob?.isActive == true) return
        val saved = repository.savedAccount()
        val existing = _uiState.value.account
        _uiState.update { state ->
            state.copy(
                account = saved?.let {
                    val cached = if (existing?.saved == it) existing.devices else store.loadCachedDevices(it.account.uid)
                    AccountDevicesState(it, store.loadDataCenter(it.account.uid), loading = true, devices = cached)
                },
                refreshing = saved != null,
                actionError = null
            )
        }
        if (saved == null) return
        // A newer refresh replaces one still running, so the list never settles on the older answer.
        refreshJob?.cancel()
        followUpJob?.cancel()
        refreshJob = viewModelScope.launch {
            // The cached list is checked right away; signing in to Tuya takes seconds.
            val cached = launch { checkOnline() }
            loadDevices(saved)
            saveNumberedNames()
            _uiState.update { it.copy(refreshing = false) }
            cached.join()
            checkOnline()
            followUpJob = viewModelScope.launch { findMovedDevices() }
        }
    }

    // A device that stopped answering at its saved address may only have been given another one by DHCP. One listen
    // for Tuya's LAN announcements finds all of them, where opening each device would look for one at a time.
    private suspend fun findMovedDevices() {
        if (!onLocalNetwork()) return
        val state = _uiState.value
        val candidates = withContext(Dispatchers.IO) {
            state.account?.devices.orEmpty().map { it.deviceId }
                .filter { state.online[it] != true && store.loadNetworkReport(it) != null }
                .toSet()
        }
        if (candidates.isEmpty()) return
        val found = try {
            withContext(Dispatchers.IO) { TuyaLanScanner.findDevices(candidates, MOVED_DEVICE_LISTEN_MILLIS) }
        } catch (e: IOException) {
            _uiState.update { it.copy(actionError = "Could not look for devices at a new address: ${e.message}") }
            return
        }
        for ((id, address) in found) {
            withContext(Dispatchers.IO) {
                val report = checkNotNull(store.loadNetworkReport(id)) { "No network report for $id" }
                store.releaseAddress(address.ip, id)
                // The ports a device had open go with it to its new address. Probing them again here can collide with
                // the online check, and most Tuya devices take one local connection at a time. Only a report without
                // any, as releaseAddress leaves it, is filled in.
                val openPorts = report.openPorts.ifEmpty { PortScanner.scanPorts(address.ip, PortScanner.QUICK_CHECK_PORTS) }
                store.saveNetworkReport(id, report.copy(
                    ip = address.ip,
                    addressSource = AddressSource.TUYA_LAN,
                    protocolVersion = address.protocolVersion ?: report.protocolVersion,
                    productKey = address.productKey ?: report.productKey,
                    uuid = address.uuid ?: report.uuid,
                    openPorts = openPorts
                ))
            }
            // It announced itself from that address just now.
            _uiState.update { it.copy(online = it.online + (id to true)) }
        }
    }

    // Tuya's LAN discovery is a broadcast; away from Wi-Fi and Ethernet there is no local network to send it on.
    private fun onLocalNetwork(): Boolean {
        val connectivity = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        // Null when the phone has no network at all.
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private suspend fun checkOnline() {
        val ids = _uiState.value.account?.devices.orEmpty().map { it.deviceId }
        val checked = coroutineScope {
            ids.map { id -> async { id to PortScanner.isOnline(withContext(Dispatchers.IO) { store.loadNetworkReport(id) }) } }.awaitAll()
        }
        _uiState.update { state -> state.copy(online = checked.mapNotNull { (id, online) -> online?.let { id to it } }.toMap()) }
    }

    // Saved to Tuya once, so a device paired later can never shift the numbers of the ones already there.
    private suspend fun saveNumberedNames() {
        val entry = _uiState.value.account ?: return
        // A failed account shows its cached list, which may no longer match Tuya.
        if (entry.error != null) return
        val saved = entry.saved
        val names = numberedDuplicateNames(entry.devices.orEmpty())
        for (device in entry.devices.orEmpty()) {
            val name = names[device.deviceId] ?: continue
            try {
                sdkLock.withLock { repository.renameDevice(saved.account, device.deviceId, name) }
            } catch (e: TuyaSdkException) {
                _uiState.update { it.copy(actionError = "\"${device.name}\" could not be numbered: ${e.message}") }
                return
            }
            val renamed = device.copy(name = name, activated = device.activated.copy(name = name))
            val devices = checkNotNull(_uiState.value.account?.devices)
                .map { if (it.deviceId == device.deviceId) renamed else it }
            updateAccount(saved) { it.copy(devices = devices) }
            val titles = withContext(Dispatchers.IO) {
                store.saveCachedDevices(saved.account.uid, devices)
                entryTitles(name, store.loadIntegrationOptions(device.deviceId))
            }
            if (titles.isEmpty() || !store.loadSettings().homeAssistantConfigured) continue
            try {
                withContext(Dispatchers.IO) { homeAssistantClient.renameEntries(device.deviceId, titles) }
            } catch (e: HomeAssistantException) {
                _uiState.update { it.copy(actionError = "$name was renamed in Tuya, but not in Home Assistant: ${e.publicMessage}") }
            }
        }
    }

    private suspend fun loadDevices(saved: SavedTuyaAccount) {
        val result = try {
            val devices = sdkLock.withLock {
                try {
                    repository.listDevices(saved.account)
                } catch (e: TuyaSdkException) {
                    // 102 and session-expired errors can come from a stale cached session; re-login once when possible.
                    val retryable = e.code == "102" || (saved.kind == TuyaAccountKind.USER && isSessionExpiredError(e.code))
                    if (!retryable) throw e
                    repository.listDevices(saved.account, forceRefresh = true)
                }
            }
            withContext(Dispatchers.IO) { store.saveCachedDevices(saved.account.uid, devices) }
            Result.success(devices)
        } catch (e: TuyaSdkException) {
            Result.failure(e)
        }
        val failure = result.exceptionOrNull() as? TuyaSdkException
        val expired = failure != null && saved.kind == TuyaAccountKind.TEMPORARY && isSessionExpiredError(failure.code)
        updateAccount(saved) {
            it.copy(
                dataCenter = store.loadDataCenter(saved.account.uid),
                loading = false,
                devices = result.getOrNull() ?: it.devices,
                error = result.exceptionOrNull()?.message,
                sessionExpired = expired
            )
        }
    }

    private fun updateAccount(saved: SavedTuyaAccount, transform: (AccountDevicesState) -> AccountDevicesState) {
        _uiState.update { state ->
            val current = state.account
            if (current != null && current.saved == saved) state.copy(account = transform(current)) else state
        }
    }

    fun requestUnpair(saved: SavedTuyaAccount, deviceId: String, name: String) =
        _uiState.update { it.copy(confirmation = MyDevicesConfirmation.Unpair(saved, deviceId, name)) }

    fun toggleUnpairHomeAssistant() = _uiState.update {
        val unpair = it.confirmation as MyDevicesConfirmation.Unpair
        it.copy(confirmation = unpair.copy(removeFromHomeAssistant = !unpair.removeFromHomeAssistant))
    }

    fun requestForget(saved: SavedTuyaAccount) {
        val entry = checkNotNull(_uiState.value.account?.takeIf { it.saved == saved }) { "Account ${saved.account.uid} is not active" }
        // Forgetting an active account with devices would leave them unmanageable; an expired guest session is already dead.
        check(entry.devices.isNullOrEmpty() || entry.sessionExpired) { "${saved.account.uid} still has devices" }
        _uiState.update { it.copy(confirmation = MyDevicesConfirmation.Forget(saved, entry.sessionExpired)) }
    }

    fun dismissConfirmation() = _uiState.update { it.copy(confirmation = null) }

    fun confirm() {
        val confirmation = checkNotNull(_uiState.value.confirmation) { "No confirmation pending" }
        _uiState.update { it.copy(confirmation = null) }
        when (confirmation) {
            is MyDevicesConfirmation.Forget -> viewModelScope.launch {
                sdkLock.withLock { repository.forgetAccount(confirmation.saved) }
                refresh()
            }
            is MyDevicesConfirmation.Unpair -> unpair(confirmation)
        }
    }

    private fun unpair(confirmation: MyDevicesConfirmation.Unpair) {
        val deviceId = confirmation.deviceId
        _uiState.update { it.copy(unpairingDeviceId = deviceId, actionError = null) }
        viewModelScope.launch {
            if (confirmation.removeFromHomeAssistant && store.loadSettings().homeAssistantConfigured) {
                try {
                    withContext(Dispatchers.IO) {
                        homeAssistantClient.removeDevice(
                            deviceId,
                            store.integrationEntryIds(deviceId),
                            listOf("${confirmation.name} Main", "${confirmation.name} Substream")
                        )
                    }
                } catch (e: HomeAssistantException) {
                    _uiState.update {
                        it.copy(unpairingDeviceId = null, actionError = "Home Assistant cleanup failed, so the device was not unpaired: ${e.publicMessage}")
                    }
                    return@launch
                }
            }
            try {
                sdkLock.withLock { repository.removeDevice(confirmation.saved.account, deviceId) }
            } catch (e: TuyaSdkException) {
                _uiState.update { it.copy(unpairingDeviceId = null, actionError = e.message) }
                return@launch
            }
            withContext(Dispatchers.IO) { store.forgetDevice(deviceId) }
            _uiState.update { it.copy(unpairingDeviceId = null) }
            refresh()
        }
    }

    fun openBackupDialog() = _uiState.update {
        it.copy(backupDialogOpen = true, backupPassphrase = "", backupPassphraseConfirm = "", backupError = null, backupExported = false)
    }

    fun dismissBackupDialog() = _uiState.update {
        it.copy(backupDialogOpen = false, backupPassphrase = "", backupPassphraseConfirm = "")
    }

    fun onBackupPassphraseChange(value: String) = _uiState.update { it.copy(backupPassphrase = value) }

    fun onBackupPassphraseConfirmChange(value: String) = _uiState.update { it.copy(backupPassphraseConfirm = value) }

    /** Closes the dialog but keeps the passphrase until the file picker returns. */
    fun startBackupExport() {
        val state = _uiState.value
        check(state.backupPassphrase.isEmpty() || state.backupPassphrase.length >= MIN_BACKUP_PASSPHRASE_LENGTH) { "Backup passphrase too short" }
        check(state.backupPassphrase == state.backupPassphraseConfirm) { "Backup passphrases differ" }
        _uiState.update { it.copy(backupDialogOpen = false, backupExportPending = true) }
    }

    fun onBackupFileChosen(uri: Uri?) {
        val state = _uiState.value
        _uiState.update { it.copy(backupPassphrase = "", backupPassphraseConfirm = "", backupExportPending = false) }
        if (uri == null) return
        if (!state.backupExportPending) {
            _uiState.update { it.copy(backupError = "The app restarted while choosing the file. Export the settings again.") }
            return
        }
        val passphrase = state.backupPassphrase.ifEmpty { null }
        val account = repository.savedAccount()
        _uiState.update { it.copy(exportingBackup = true, backupError = null, backupExported = false) }
        viewModelScope.launch {
            val json = withContext(Dispatchers.Default) { settingsBackup.export(passphrase, account) }
            try {
                withContext(Dispatchers.IO) {
                    val output = checkNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")) {
                        "No output stream for $uri"
                    }
                    output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
            } catch (e: IOException) {
                _uiState.update { it.copy(exportingBackup = false, backupError = "Could not write the settings file: ${e.message}") }
                return@launch
            }
            _uiState.update { it.copy(exportingBackup = false, backupExported = true) }
        }
    }

    fun onImportFileChosen(uri: Uri?) {
        if (uri == null) return
        _uiState.update { it.copy(backupError = null, backupExported = false, settingsImported = false) }
        viewModelScope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    val input = checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri)) { "No input stream for $uri" }
                    input.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                val needsPassphrase = settingsBackup.needsPassphrase(json)
                _uiState.update { it.copy(importJson = json, importNeedsPassphrase = needsPassphrase, importPassphrase = "", importError = null) }
            } catch (e: IOException) {
                _uiState.update { it.copy(backupError = "Could not read the settings file: ${e.message}") }
            } catch (e: SettingsFileException) {
                _uiState.update { it.copy(backupError = e.message) }
            }
        }
    }

    fun onImportPassphraseChange(value: String) = _uiState.update { it.copy(importPassphrase = value, importError = null) }

    fun dismissImport() = _uiState.update { it.copy(importJson = null, importPassphrase = "", importError = null) }

    fun confirmImport(onImported: () -> Unit) {
        val state = _uiState.value
        val json = checkNotNull(state.importJson) { "No settings file is waiting to be imported" }
        check(!state.importing) { "An import is already running" }
        val passphrase = if (state.importNeedsPassphrase) state.importPassphrase else null
        _uiState.update { it.copy(importing = true, importError = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { settingsBackup.restore(json, passphrase) }
            } catch (e: SettingsFileException) {
                _uiState.update { it.copy(importing = false, importError = e.message) }
                return@launch
            }
            sdkLock.withLock { clearSessionLocally() }
            _uiState.update { it.copy(importing = false, importJson = null, importPassphrase = "", settingsImported = true) }
            refresh()
            onImported()
        }
    }
}
