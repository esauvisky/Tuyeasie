package com.emi.tuyeasie.data

import android.content.Context
import com.alibaba.fastjson.JSON
import com.thingclips.sdk.core.PluginManager
import com.thingclips.smart.android.user.api.ILoginCallback
import com.thingclips.smart.android.user.bean.User
import com.thingclips.smart.home.sdk.ThingHomeSdk
import com.thingclips.smart.home.sdk.bean.HomeBean
import com.thingclips.smart.home.sdk.callback.IThingGetHomeListCallback
import com.thingclips.smart.home.sdk.callback.IThingHomeResultCallback
import com.thingclips.smart.interior.api.IThingUserPlugin
import com.thingclips.smart.interior.callback.ILogoutSuccessListener
import com.thingclips.smart.sdk.api.IResultCallback
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TuyaAccountKind(val label: String) {
    TEMPORARY("Temporary account"),
    USER("User account")
}

data class SavedTuyaAccount(val kind: TuyaAccountKind, val account: TuyaAccount)

data class TuyaManagedDevice(
    val deviceId: String,
    val name: String,
    val productId: String,
    val homeName: String,
    val capabilities: DeviceCapabilities,
    val activated: ActivatedDevice
)

class TuyaSdkException(val stage: String, val code: String, message: String) :
    RuntimeException(if (message.isBlank()) "$stage failed ($code)" else "$stage failed ($code): $message")

// Device beans from activation and home detail carry no schemaMap; the SDK's data cache holds the schema.
fun deviceCapabilities(bean: com.thingclips.smart.sdk.bean.DeviceBean): DeviceCapabilities {
    val schema = checkNotNull(ThingHomeSdk.getDataInstance().getSchema(bean.devId)) {
        "Tuya SDK has no schema for ${bean.devId}"
    }
    return DeviceCapabilities(
        dataPoints = schema.values.map {
            TuyaDataPointSchema(
                id = it.id,
                code = it.code,
                name = it.name,
                mode = it.mode,
                type = it.type,
                propertyJson = it.property,
                schemaType = it.schemaType
            )
        },
        mac = bean.mac,
        tuyaLan = bean.isHasLanCommunication()
    )
}

// ThingHomeSdk holds one process-wide signed-in session; every sign-in, logout, home query and prepare serializes on this.
val tuyaSdkLock = Mutex()
@Volatile var lastSignedInTuyaUid: String? = null
private val regionLock = Mutex()
private const val REGISTER_CODE_TYPE = 1

fun isSessionExpiredError(code: String): Boolean =
    code == "105" || code == "USER_SESSION_INVALID" || code == "USER_SESSION_LOSS"

/**
 * Ends the SDK's session without the cloud `loginout`, which invalidates the account's sid. removeUser() clears the
 * local session and the SDK's logout listeners clear their caches, leaving every saved sid usable for loginSuccess().
 */
fun clearSessionLocally() {
    val user = ThingHomeSdk.getUserInstance()
    if (!user.isLogin) return
    user.removeUser()
    PluginManager.service(IThingUserPlugin::class.java).logoutSuccessListeners.forEach(ILogoutSuccessListener::logoutSuccess)
    lastSignedInTuyaUid = null
}

/** Restores a saved guest session locally without a cloud login. */
fun restoreGuestSession(userJson: String) {
    val restored = JSON.parseObject(userJson, User::class.java)
    val user = ThingHomeSdk.getUserInstance()
    val current = if (user.isLogin) checkNotNull(user.user) { "Signed-in Tuya session has no user" } else null
    if (current == null || current.uid != restored.uid || current.sid != restored.sid) {
        clearSessionLocally()
        user.loginSuccess(restored)
    }
}

class TuyaAccountRepository(context: Context, private val store: SecureSettingsStore) {
    private val appContext = context.applicationContext

    fun savedAccounts(): List<SavedTuyaAccount> =
        listOfNotNull(
            store.loadExistingTuyaAccount()?.let { SavedTuyaAccount(TuyaAccountKind.TEMPORARY, it) },
            store.loadCameraAccount()?.let { SavedTuyaAccount(TuyaAccountKind.USER, it) }
        )

    /** Signs in to an existing email account, finding its data center, and only then persists it as the user account. */
    suspend fun addAccount(email: String, password: String) {
        check(store.loadCameraAccount() == null) {
            "A user account is already saved. Forget it first to switch accounts."
        }
        store.saveCameraAccount(signInExisting(email, password))
    }

    /**
     * Finds an existing account's data center with a login that cannot register a duplicate. Tuya answers even
     * when the request's country code points elsewhere; the returned user carries the account's real region.
     */
    suspend fun signInExisting(uid: String, password: String): TuyaAccount {
        clearSessionLocally()
        val countryCode = CountryCodeProvider.current(appContext)
        val user = if (uid.contains("@")) loginEmail(countryCode, uid, password) else loginUid(countryCode, uid, password)
        val account = TuyaAccount(uid, password, checkNotNull(user.phoneCode) { "Signed-in Tuya user has no country code" })
        recordDataCenter(account)
        return account
    }

    /** Sends a registration verification code (`codeType = 1`) to `email` via `thing.m.user.username.code.get` v3.0. */
    suspend fun sendRegistrationCode(email: String, countryCode: String) = withContext(NonCancellable) {
        // ApiParams.getSession() attaches the current user's sid even when sessionRequire=false, so clear locally first.
        clearSessionLocally()
        suspendCancellableCoroutine { cont ->
            ThingHomeSdk.getUserInstance().sendVerifyCodeWithUserName(
                email,
                "",
                countryCode,
                REGISTER_CODE_TYPE,
                object : IResultCallback {
                    override fun onSuccess() = cont.resume(Unit)
                    override fun onError(code: String, error: String) =
                        cont.resumeWithException(TuyaSdkException("Verification code", code, error))
                }
            )
        }
    }

    /** Replaces the locale-guessed country code of accounts saved before codes were stored per account. */
    suspend fun confirmGuessedRegions() = regionLock.withLock {
        for (saved in savedAccounts()) {
            if (!store.isRegionGuessed(saved.kind)) continue
            val confirmed = signInExisting(saved.account.uid, saved.account.password)
            when (saved.kind) {
                TuyaAccountKind.TEMPORARY -> store.saveGeneratedTuyaAccount(confirmed, store.loadTuyaUserJson())
                TuyaAccountKind.USER -> store.saveCameraAccount(confirmed)
            }
        }
    }

    fun hasGuessedRegions(): Boolean = savedAccounts().any { store.isRegionGuessed(it.kind) }

    // Called right after `account` signed in, so the SDK's current user is that account. The login response
    // carries a domain only sometimes (the SDK itself copies it only when present), so its absence records nothing.
    fun recordDataCenter(account: TuyaAccount) {
        val user = checkNotNull(ThingHomeSdk.getUserInstance().user) { "No signed-in Tuya user after signing in" }
        val domain = user.domain ?: return
        store.saveDataCenter(account.uid, domain.regionCode)
    }

    fun forgetAccount(saved: SavedTuyaAccount) {
        val user = ThingHomeSdk.getUserInstance()
        val activeUid = if (user.isLogin) checkNotNull(user.user) { "Signed-in Tuya session has no user" }.uid else null
        if (lastSignedInTuyaUid == saved.account.uid || activeUid == saved.account.uid) clearSessionLocally()
        when (saved.kind) {
            TuyaAccountKind.TEMPORARY -> store.deleteGeneratedTuyaAccount(saved.account.uid)
            TuyaAccountKind.USER -> store.deleteCameraAccount(saved.account.uid)
        }
    }

    suspend fun listDevices(account: TuyaAccount, forceRefresh: Boolean = false): List<TuyaManagedDevice> {
        signIn(account, forceRefresh)
        return homes().flatMap { home ->
            homeDetail(home.homeId).deviceList.orEmpty().map {
                val deviceId: String = it.devId
                val name: String = it.name
                val productId: String = it.productId
                TuyaManagedDevice(
                    deviceId = deviceId,
                    name = name,
                    productId = productId,
                    homeName = home.name,
                    capabilities = deviceCapabilities(it),
                    activated = ActivatedDevice(
                        deviceId = deviceId,
                        localKey = it.localKey,
                        name = name,
                        productId = productId,
                        // Home-list beans leave `category` empty; `deviceCategory` carries the code (e.g. "sp").
                        category = it.deviceCategory,
                        ip = it.ip,
                        iconUrl = it.iconUrl
                    )
                )
            }
        }
    }

    suspend fun removeDevice(account: TuyaAccount, deviceId: String) {
        withDeviceSessionRetry(account, deviceId) {
            suspendCancellableCoroutine { cont ->
                ThingHomeSdk.newDeviceInstance(deviceId).removeDevice(object : IResultCallback {
                    override fun onSuccess() = cont.resume(Unit)
                    override fun onError(code: String, error: String) =
                        cont.resumeWithException(TuyaSdkException("Remove device", code, error))
                })
            }
        }
    }

    suspend fun renameDevice(account: TuyaAccount, deviceId: String, name: String) {
        withDeviceSessionRetry(account, deviceId) {
            suspendCancellableCoroutine { cont ->
                ThingHomeSdk.newDeviceInstance(deviceId).renameDevice(name, object : IResultCallback {
                    override fun onSuccess() = cont.resume(Unit)
                    override fun onError(code: String, error: String) =
                        cont.resumeWithException(TuyaSdkException("Rename device", code, error))
                })
            }
        }
    }

    // Every caller signs in to a saved account. It is read back from storage because confirming a guessed
    // region rewrites its country code, and a caller's older copy would sign in to the wrong data center.
    suspend fun signIn(requested: TuyaAccount, forceRefresh: Boolean = false) {
        confirmGuessedRegions()
        val saved = savedAccounts().single { it.account.uid == requested.uid }
        val account = saved.account
        val user = ThingHomeSdk.getUserInstance()
        if (!forceRefresh && user.isLogin && lastSignedInTuyaUid == account.uid) return
        if (saved.kind == TuyaAccountKind.TEMPORARY) {
            val userJson = store.loadTuyaUserJson()
            if (userJson != null) {
                restoreGuestSession(userJson)
                lastSignedInTuyaUid = account.uid
                recordDataCenter(account)
                return
            }
            // Legacy temporary accounts created before guest sessions keep a uid and password.
            clearSessionLocally()
            loginUid(account.countryCode, account.uid, account.password)
            recordDataCenter(account)
            return
        }
        clearSessionLocally()
        loginEmail(account.countryCode, account.uid, account.password)
        recordDataCenter(account)
    }

    /** Signs into `account` and loads its home detail if `deviceId` is missing from the SDK's in-memory device cache. */
    suspend fun ensureDeviceLoaded(account: TuyaAccount, deviceId: String, forceRefresh: Boolean = false) {
        signIn(account, forceRefresh)
        if (ThingHomeSdk.getDataInstance().getDeviceBean(deviceId) != null) return
        try {
            loadDeviceFromHomes(deviceId)
        } catch (e: TuyaSdkException) {
            if (forceRefresh || !shouldRetryWithFreshLogin(account, e.code)) throw e
            signIn(account, forceRefresh = true)
            loadDeviceFromHomes(deviceId)
        }
    }

    private suspend fun withDeviceSessionRetry(account: TuyaAccount, deviceId: String, action: suspend () -> Unit) {
        ensureDeviceLoaded(account, deviceId)
        try {
            action()
        } catch (e: TuyaSdkException) {
            if (!shouldRetryWithFreshLogin(account, e.code)) throw e
            ensureDeviceLoaded(account, deviceId, forceRefresh = true)
            action()
        }
    }

    private fun shouldRetryWithFreshLogin(account: TuyaAccount, code: String): Boolean {
        if (code != "102" && !isSessionExpiredError(code)) return false
        val saved = savedAccounts().single { it.account.uid == account.uid }
        return saved.kind != TuyaAccountKind.TEMPORARY || store.loadTuyaUserJson() == null
    }

    private suspend fun loadDeviceFromHomes(deviceId: String) {
        for (home in homes()) {
            homeDetail(home.homeId)
            if (ThingHomeSdk.getDataInstance().getDeviceBean(deviceId) != null) return
        }
    }

    private suspend fun loginEmail(countryCode: String, email: String, password: String): User =
        withContext(NonCancellable) {
            suspendCancellableCoroutine { cont ->
                ThingHomeSdk.getUserInstance().loginWithEmail(
                    countryCode, email, password,
                    object : ILoginCallback {
                        override fun onSuccess(user: User) {
                            lastSignedInTuyaUid = email
                            cont.resume(user)
                        }
                        override fun onError(code: String, error: String) =
                            cont.resumeWithException(TuyaSdkException("Tuya account sign-in", code, error))
                    }
                )
            }
        }

    private suspend fun loginUid(countryCode: String, uid: String, password: String): User =
        withContext(NonCancellable) {
            suspendCancellableCoroutine { cont ->
                ThingHomeSdk.getUserInstance().loginWithUid(
                    countryCode, uid, password,
                    object : ILoginCallback {
                        override fun onSuccess(user: User) {
                            lastSignedInTuyaUid = uid
                            cont.resume(user)
                        }
                        override fun onError(code: String, error: String) =
                            cont.resumeWithException(TuyaSdkException("Tuya account sign-in", code, error))
                    }
                )
            }
        }

    private suspend fun homes(): List<HomeBean> = withContext(NonCancellable) {
        suspendCancellableCoroutine { cont ->
            ThingHomeSdk.getHomeManagerInstance().queryHomeList(object : IThingGetHomeListCallback {
                override fun onSuccess(homes: List<HomeBean>) = cont.resume(homes)
                override fun onError(code: String, error: String) =
                    cont.resumeWithException(TuyaSdkException("Home query", code, error))
            })
        }
    }

    private suspend fun homeDetail(homeId: Long): HomeBean = withContext(NonCancellable) {
        suspendCancellableCoroutine { cont ->
            ThingHomeSdk.newHomeInstance(homeId).getHomeDetail(object : IThingHomeResultCallback {
                override fun onSuccess(home: HomeBean) = cont.resume(home)
                override fun onError(code: String, error: String) =
                    cont.resumeWithException(TuyaSdkException("Home detail", code, error))
            })
        }
    }
}
