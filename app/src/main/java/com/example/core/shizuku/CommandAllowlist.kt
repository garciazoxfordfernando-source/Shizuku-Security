package com.example.core.shizuku

import com.example.core.model.StandbyBucket

object CommandAllowlist {
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val PERMISSION_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val ALLOWED_ART_FILTERS = setOf("speed-profile", "speed", "verify", "quicken")
    private val ALLOWED_APPOPS_OPS = setOf(
        "RUN_ANY_IN_BACKGROUND",
        "RUN_IN_BACKGROUND",
        "WAKE_LOCK",
        "START_FOREGROUND"
    )
    private val ALLOWED_APPOPS_MODES = setOf("allow", "ignore", "deny", "default")
    private val ALLOWED_DUMPSYS_SERVICES = setOf(
        "activity",
        "meminfo",
        "cpuinfo",
        "deviceidle",
        "package",
        "appops",
        "netstats"
    )
    private val ALLOWED_SETTINGS_KEYS = mapOf(
        "global" to setOf("adb_enabled", "adb_wifi_enabled", "private_dns_mode", "private_dns_specifier")
    )
    val ALLOWED_EXECUTABLES = setOf("cmd", "pm", "am", "dumpsys", "settings")

    fun isValidPackageName(packageName: String): Boolean {
        if (packageName.length > 256) return false
        return PACKAGE_REGEX.matches(packageName)
    }

    fun isValidPermissionName(permission: String): Boolean {
        if (permission.length > 256) return false
        return PERMISSION_REGEX.matches(permission)
    }

    fun isValidUserId(userId: Int): Boolean = userId in 0..99999

    fun validateArgvDefenseInDepth(argv: Array<String>): Boolean {
        if (argv.isEmpty()) return false
        if (argv[0] !in ALLOWED_EXECUTABLES) return false
        return argv.none { arg ->
            arg.contains('\u0000') || arg.contains('\n') || arg.contains('\r')
        }
    }

    sealed class ShellOperation(
        val id: String,
        val timeoutMs: Long = 15_000L,
        val requiresConfirmationForDestructive: Boolean = false
    ) {
        abstract fun buildArgv(): List<String>

        data class ArtCompile(
            val packageName: String,
            val filter: String,
            val force: Boolean = true
        ) : ShellOperation("cmd_package_compile", timeoutMs = 90_000L) {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
                require(filter in ALLOWED_ART_FILTERS) { "Disallowed ART filter: $filter" }
                return buildList {
                    add("cmd")
                    add("package")
                    add("compile")
                    add("-m")
                    add(filter)
                    if (force) add("-f")
                    add(packageName)
                }
            }
        }

        data class TrimCaches(val desiredFreeBytes: Long) : ShellOperation("pm_trim_caches", timeoutMs = 30_000L) {
            override fun buildArgv(): List<String> {
                val safeBytes = desiredFreeBytes.coerceIn(1L, 1024L * 1024L * 1024L * 1024L)
                return listOf("pm", "trim-caches", safeBytes.toString(), "internal")
            }
        }

        data object ArtCleanup : ShellOperation("pm_art_cleanup", timeoutMs = 45_000L) {
            override fun buildArgv(): List<String> = listOf("pm", "art", "cleanup")
        }

        data class DisableUser(val packageName: String, val userId: Int = 0) :
            ShellOperation("pm_disable_user") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("pm", "disable-user", "--user", userId.toString(), packageName)
            }
        }

        data class EnablePackage(val packageName: String, val userId: Int = 0) :
            ShellOperation("pm_enable") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("pm", "enable", "--user", userId.toString(), packageName)
            }
        }

        data class SuspendPackage(val packageName: String, val userId: Int = 0) :
            ShellOperation("pm_suspend") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("pm", "suspend", "--user", userId.toString(), packageName)
            }
        }

        data class UnsuspendPackage(val packageName: String, val userId: Int = 0) :
            ShellOperation("pm_unsuspend") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("pm", "unsuspend", "--user", userId.toString(), packageName)
            }
        }

        data class ForceStop(val packageName: String, val userId: Int = 0) :
            ShellOperation("am_force_stop") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("am", "force-stop", "--user", userId.toString(), packageName)
            }
        }

        data class SetStandbyBucket(
            val packageName: String,
            val bucket: StandbyBucket,
            val userId: Int = 0
        ) : ShellOperation("am_set_standby_bucket") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                require(bucket != StandbyBucket.UNKNOWN) { "Invalid standby bucket" }
                return listOf(
                    "am",
                    "set-standby-bucket",
                    "--user",
                    userId.toString(),
                    packageName,
                    bucket.cliValue
                )
            }
        }

        data class GetStandbyBucket(val packageName: String, val userId: Int = 0) :
            ShellOperation("am_get_standby_bucket") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("am", "get-standby-bucket", "--user", userId.toString(), packageName)
            }
        }

        data class SetInactive(
            val packageName: String,
            val inactive: Boolean,
            val userId: Int = 0
        ) : ShellOperation("am_set_inactive") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf(
                    "am",
                    "set-inactive",
                    "--user",
                    userId.toString(),
                    packageName,
                    inactive.toString()
                )
            }
        }

        data class GetInactive(val packageName: String, val userId: Int = 0) :
            ShellOperation("am_get_inactive") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("am", "get-inactive", "--user", userId.toString(), packageName)
            }
        }

        data class AppOpsGet(val packageName: String, val op: String, val userId: Int = 0) :
            ShellOperation("appops_get") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(op in ALLOWED_APPOPS_OPS) { "Disallowed AppOp: $op" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("cmd", "appops", "get", "--user", userId.toString(), packageName, op)
            }
        }

        data class AppOpsSet(
            val packageName: String,
            val op: String,
            val mode: String,
            val userId: Int = 0
        ) : ShellOperation("appops_set") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(op in ALLOWED_APPOPS_OPS) { "Disallowed AppOp: $op" }
                require(mode in ALLOWED_APPOPS_MODES) { "Disallowed AppOps mode: $mode" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("cmd", "appops", "set", "--user", userId.toString(), packageName, op, mode)
            }
        }

        data class Dumpsys(val service: String, val subArgs: List<String> = emptyList()) :
            ShellOperation("dumpsys_$service", timeoutMs = 20_000L) {
            override fun buildArgv(): List<String> {
                require(service in ALLOWED_DUMPSYS_SERVICES) { "Disallowed dumpsys service: $service" }
                subArgs.forEach { arg ->
                    require(arg.matches(Regex("^[a-zA-Z0-9._+-]+$"))) { "Invalid dumpsys arg: $arg" }
                }
                return listOf("dumpsys", service) + subArgs
            }
        }

        data class DozeForceIdle(val mode: String? = null) : ShellOperation("doze_force_idle") {
            override fun buildArgv(): List<String> {
                return when (mode) {
                    "light", "deep" -> listOf("dumpsys", "deviceidle", "force-idle", mode)
                    null -> listOf("dumpsys", "deviceidle", "force-idle")
                    else -> throw IllegalArgumentException("Invalid force-idle mode: $mode")
                }
            }
        }

        data object DozeUnforce : ShellOperation("doze_unforce") {
            override fun buildArgv(): List<String> = listOf("dumpsys", "deviceidle", "unforce")
        }

        data class DozeWhitelist(val packageName: String, val add: Boolean) :
            ShellOperation("doze_whitelist") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                val op = if (add) "+$packageName" else "-$packageName"
                return listOf("dumpsys", "deviceidle", "whitelist", op)
            }
        }

        data object DozeWhitelistList : ShellOperation("doze_whitelist_list") {
            override fun buildArgv(): List<String> = listOf("dumpsys", "deviceidle", "whitelist")
        }

        data class RevokePermission(
            val packageName: String,
            val permission: String,
            val userId: Int = 0
        ) : ShellOperation("pm_revoke") {
            override fun buildArgv(): List<String> {
                require(isValidPackageName(packageName)) { "Invalid package name" }
                require(isValidPermissionName(permission)) { "Invalid permission name" }
                require(isValidUserId(userId)) { "Invalid userId" }
                return listOf("pm", "revoke", "--user", userId.toString(), packageName, permission)
            }
        }

        data class SettingsPut(
            val namespace: String,
            val key: String,
            val value: String
        ) : ShellOperation("settings_put") {
            override fun buildArgv(): List<String> {
                val allowedKeys = ALLOWED_SETTINGS_KEYS[namespace]
                    ?: throw IllegalArgumentException("Disallowed settings namespace: $namespace")
                require(key in allowedKeys) { "Disallowed settings key: $key" }
                require(value.matches(Regex("^[a-zA-Z0-9._-]+$"))) { "Invalid settings value" }
                return listOf("settings", "put", namespace, key, value)
            }
        }

        data class SettingsGet(val namespace: String, val key: String) :
            ShellOperation("settings_get") {
            override fun buildArgv(): List<String> {
                val allowedKeys = ALLOWED_SETTINGS_KEYS[namespace]
                    ?: throw IllegalArgumentException("Disallowed settings namespace: $namespace")
                require(key in allowedKeys) { "Disallowed settings key: $key" }
                return listOf("settings", "get", namespace, key)
            }
        }
    }
}
