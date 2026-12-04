package com.example.core.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.example.BuildConfig
import com.example.core.model.ExecutionMode
import com.example.core.model.ShizukuConnectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import rikka.shizuku.Shizuku

class ShizukuConnectionManager(
    private val context: Context
) {
    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE_SHIZUKU = 9101
    }

    private val _state = MutableStateFlow(ShizukuConnectionState())
    val state: StateFlow<ShizukuConnectionState> = _state.asStateFlow()

    @Volatile
    private var userService: IShizukuShellService? = null

    @Volatile
    private var isBindingInProgress = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBindingInProgress = false
            if (service != null && service.pingBinder()) {
                val proxy = IShizukuShellService.Stub.asInterface(service)
                userService = proxy
                val uid = runCatching { proxy.uid }.getOrElse { -1 }
                val seCtx = runCatching { proxy.seContext }.getOrElse { "unavailable" }
                val mode = mapUidToExecutionMode(uid)
                _state.update {
                    it.copy(
                        isUserServiceBound = true,
                        uid = uid,
                        executionMode = mode,
                        seLinuxContext = seCtx,
                        lastError = null
                    )
                }
            } else {
                userService = null
                _state.update {
                    it.copy(
                        isUserServiceBound = false,
                        lastError = "Received dead UserService binder"
                    )
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBindingInProgress = false
            userService = null
            _state.update {
                it.copy(
                    isUserServiceBound = false,
                    executionMode = ExecutionMode.NONE,
                    uid = -1,
                    seLinuxContext = "disconnected"
                )
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        userService = null
        isBindingInProgress = false
        _state.update {
            it.copy(
                isServiceRunning = false,
                isBinderAlive = false,
                isUserServiceBound = false,
                executionMode = ExecutionMode.NONE,
                uid = -1,
                lastError = "Shizuku binder disconnected"
            )
        }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU) {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                _state.update {
                    it.copy(
                        isPermissionGranted = granted,
                        lastError = if (!granted) "Shizuku permission denied by user" else null
                    )
                }
                if (granted) {
                    ensureUserServiceBound()
                }
            }
        }

    private var listenersRegistered = false

    fun initialize() {
        if (!listenersRegistered) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
                listenersRegistered = true
            }
        }
        refreshStatus()
    }

    @Volatile
    private var isTestOverride = false

    @androidx.annotation.VisibleForTesting
    fun setTestingState(testingState: ShizukuConnectionState) {
        isTestOverride = true
        _state.value = testingState
    }

    fun refreshStatus() {
        if (isTestOverride) return
        val installed = isPackageInstalled(SHIZUKU_PACKAGE)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val version = if (binderAlive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val permGranted = if (binderAlive) {
            runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }
        val rationale = if (binderAlive && !permGranted) {
            runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
        } else {
            false
        }
        val shizukuUid = if (binderAlive && permGranted) {
            runCatching { Shizuku.getUid() }.getOrDefault(-1)
        } else {
            -1
        }

        val currentService = userService
        val boundAlive = currentService != null && runCatching { currentService.asBinder().pingBinder() }.getOrDefault(false)

        val resolvedUid = if (boundAlive) {
            runCatching { currentService!!.uid }.getOrDefault(shizukuUid)
        } else {
            shizukuUid
        }

        _state.update { prev ->
            prev.copy(
                isShizukuInstalled = installed,
                isServiceRunning = binderAlive,
                isBinderAlive = binderAlive,
                isPermissionGranted = permGranted,
                shouldShowRationale = rationale,
                isUserServiceBound = boundAlive,
                shizukuVersion = version,
                uid = resolvedUid,
                executionMode = if (binderAlive && permGranted) mapUidToExecutionMode(resolvedUid) else ExecutionMode.NONE,
                lastError = when {
                    !installed -> null
                    !binderAlive -> null
                    !permGranted -> prev.lastError
                    else -> null
                }
            )
        }

        if (installed && binderAlive && permGranted && !boundAlive) {
            ensureUserServiceBound()
        }
    }

    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                _state.update { it.copy(lastError = "Shizuku service is not running") }
                return
            }
            if (Shizuku.isPreV11()) {
                _state.update { it.copy(lastError = "Shizuku version < v11 is unsupported") }
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshStatus()
                return
            }
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        } catch (t: Throwable) {
            _state.update { it.copy(lastError = t.message ?: "Failed to request Shizuku permission") }
        }
    }

    fun ensureUserServiceBound(): Boolean {
        val current = userService
        if (current != null && runCatching { current.asBinder().pingBinder() }.getOrDefault(false)) {
            return true
        }
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = binderAlive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!binderAlive || !granted) {
            return false
        }

        if (!isBindingInProgress) {
            isBindingInProgress = true
            runCatching {
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
            }.onFailure { err ->
                isBindingInProgress = false
                _state.update {
                    it.copy(
                        isUserServiceBound = false,
                        lastError = "UserService bind failed: ${err.message}"
                    )
                }
            }
        }
        return false
    }

    fun getBoundServiceOrNull(): IShizukuShellService? {
        val current = userService
        if (current != null && runCatching { current.asBinder().pingBinder() }.getOrDefault(false)) {
            return current
        }
        userService = null
        _state.update { it.copy(isUserServiceBound = false) }
        return null
    }

    fun openShizukuApp(): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun release() {
        if (listenersRegistered) {
            runCatching {
                Shizuku.removeBinderReceivedListener(binderReceivedListener)
                Shizuku.removeBinderDeadListener(binderDeadListener)
                Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            }
            listenersRegistered = false
        }
        runCatching {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
        }
        userService = null
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun mapUidToExecutionMode(uid: Int): ExecutionMode = when (uid) {
        0 -> ExecutionMode.ROOT
        2000 -> ExecutionMode.ADB_SHELL
        in 1..Int.MAX_VALUE -> ExecutionMode.OTHER
        else -> ExecutionMode.NONE
    }
}
