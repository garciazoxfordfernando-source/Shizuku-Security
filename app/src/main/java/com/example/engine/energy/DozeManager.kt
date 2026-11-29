package com.example.engine.energy

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.example.core.common.ManagedOperationReport
import com.example.core.common.OperationManager
import com.example.core.model.DozePhase
import com.example.core.model.DozeStatusInfo
import com.example.core.model.OperationOutcome
import com.example.core.shizuku.CommandAllowlist
import com.example.core.shizuku.ShellCommandExecutor
import com.example.core.shizuku.ShizukuConnectionManager
import com.example.engine.appcontrol.AppProtectionTier
import com.example.engine.appcontrol.SystemProtectionPolicyEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DozeManager(
    private val context: Context,
    private val connectionManager: ShizukuConnectionManager,
    private val shellExecutor: ShellCommandExecutor,
    private val policyEngine: SystemProtectionPolicyEngine,
    private val operationManager: OperationManager
) {
    suspend fun queryDozeStatus(): DozeStatusInfo = withContext(Dispatchers.IO) {
        val pm = context.getSystemService(PowerManager::class.java)
        val isIdleNow = pm?.isDeviceIdleMode ?: false
        val isLightIdleNow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm?.isDeviceLightIdleMode ?: false
        } else {
            false
        }

        if (!connectionManager.state.value.isReady) {
            return@withContext DozeStatusInfo(
                deepState = if (isIdleNow) DozePhase.IDLE else DozePhase.ACTIVE,
                lightState = if (isLightIdleNow) DozePhase.IDLE else DozePhase.ACTIVE,
                isDeepEnabled = true,
                isLightEnabled = true,
                isForcedIdle = false,
                whitelistedPackages = emptyList(),
                protectedWhitelistPackages = emptyMap(),
                rawSummary = "PowerManager reports isDeviceIdleMode=$isIdleNow",
                capabilityNote = "Shizuku is required for full dumpsys deviceidle state, force-idle, unforce, and whitelist management."
            )
        }

        val dumpRes = shellExecutor.execute(CommandAllowlist.ShellOperation.Dumpsys("deviceidle"))
        val whitelistRes = shellExecutor.execute(CommandAllowlist.ShellOperation.DozeWhitelistList)

        if (dumpRes.outcome != OperationOutcome.SUCCESS) {
            return@withContext DozeStatusInfo(
                deepState = if (isIdleNow) DozePhase.IDLE else DozePhase.ACTIVE,
                lightState = if (isLightIdleNow) DozePhase.IDLE else DozePhase.ACTIVE,
                capabilityNote = dumpRes.errorMessage ?: "Unable to read dumpsys deviceidle."
            )
        }

        val stdout = dumpRes.stdout
        val deepState = parsePhase(stdout, Regex("""mState=([A-Z_]+)"""))
        val lightState = parsePhase(stdout, Regex("""mLightState=([A-Z_]+)"""))
        val deepEnabled = Regex("""mDeepEnabled=(true|false)""").find(stdout)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: true
        val lightEnabled = Regex("""mLightEnabled=(true|false)""").find(stdout)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: true
        val forced = Regex("""mForceIdle=(true|false)""").find(stdout)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: false

        val whitelist = whitelistRes.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split(',')
                if (parts.size >= 2 && CommandAllowlist.isValidPackageName(parts[1])) parts[1] else null
            }
            .distinct()
            .sorted()
            .toList()

        val protectedMap = buildProtectedWhitelistMap(whitelist)

        DozeStatusInfo(
            deepState = deepState,
            lightState = lightState,
            isDeepEnabled = deepEnabled,
            isLightEnabled = lightEnabled,
            isForcedIdle = forced,
            whitelistedPackages = whitelist,
            protectedWhitelistPackages = protectedMap,
            rawSummary = stdout.lineSequence().take(12).joinToString("\n"),
            capabilityNote = "Forced idle does not equal Android's natural motion-sensing Doze cycle and may be overridden by OEM thermal/power policies."
        )
    }

    fun buildProtectedWhitelistMap(packages: List<String>): Map<String, String> {
        val dynamicReasons = policyEngine.computeDynamicCriticalReasons()
        val protectedMap = mutableMapOf<String, String>()
        for (pkg in packages) {
            val assessment = policyEngine.evaluateAppProtection(
                packageName = pkg,
                precomputedDynamicReasons = dynamicReasons
            )
            if (assessment.tier == AppProtectionTier.CRITICAL_COMPONENT || !assessment.canDetermineSafely) {
                protectedMap[pkg] = assessment.criticalReason
                    ?: "Essential component or unverified critical package"
            }
        }
        return protectedMap
    }

    fun isProtectedFromWhitelistRemoval(packageName: String): Pair<Boolean, String?> {
        val assessment = policyEngine.evaluateAppProtection(packageName)
        return if (assessment.tier == AppProtectionTier.CRITICAL_COMPONENT || !assessment.canDetermineSafely) {
            true to (assessment.criticalReason ?: "Essential component or unverified critical package")
        } else {
            false to null
        }
    }

    suspend fun forceIdle(mode: String? = null): Boolean {
        return operationManager.runSystemOperation(
            packageName = null,
            operationType = "DOZE_FORCE_IDLE_${mode ?: "default"}",
            capabilityUsed = "DOZE_CONTROL",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val prev = queryDozeStatus()
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.DozeForceIdle(mode))
            val post = queryDozeStatus()
            val ok = res.outcome == OperationOutcome.SUCCESS
            ManagedOperationReport(
                outcome = res.outcome,
                previousState = "deep=${prev.deepState}, light=${prev.lightState}",
                newState = "deep=${post.deepState}, light=${post.lightState}, forced=${post.isForcedIdle}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to ok
        } ?: false
    }

    suspend fun unforceIdle(): Boolean {
        return operationManager.runSystemOperation(
            packageName = null,
            operationType = "DOZE_UNFORCE",
            capabilityUsed = "DOZE_CONTROL",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val prev = queryDozeStatus()
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.DozeUnforce)
            val post = queryDozeStatus()
            val ok = res.outcome == OperationOutcome.SUCCESS
            ManagedOperationReport(
                outcome = res.outcome,
                previousState = "deep=${prev.deepState}, forced=${prev.isForcedIdle}",
                newState = "deep=${post.deepState}, forced=${post.isForcedIdle}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to ok
        } ?: false
    }

    /**
     * Enforces mandatory internal protection before executing any Doze whitelist removal,
     * covering single UI actions, batch operations, automations, and state restores.
     */
    suspend fun setWhitelisted(packageName: String, add: Boolean): Boolean {
        if (!add) {
            val (blocked, reason) = isProtectedFromWhitelistRemoval(packageName)
            if (blocked) {
                operationManager.recordPassiveResult(
                    packageName = packageName,
                    operationType = "DOZE_WHITELIST_REMOVE",
                    previousState = "whitelisted=true",
                    newState = "protected_unchanged",
                    outcome = OperationOutcome.BLOCKED,
                    exitCode = null,
                    errorMessage = "Protected essential component ($reason): removal from Doze whitelist blocked",
                    capabilityUsed = "DOZE_WHITELIST_PROTECTION",
                    executionMode = connectionManager.state.value.executionMode
                )
                return false
            }
        }

        return operationManager.runSystemOperation(
            packageName = packageName,
            operationType = if (add) "DOZE_WHITELIST_ADD" else "DOZE_WHITELIST_REMOVE",
            capabilityUsed = "DOZE_WHITELIST",
            executionModeProvider = { connectionManager.state.value.executionMode }
        ) {
            val res = shellExecutor.execute(CommandAllowlist.ShellOperation.DozeWhitelist(packageName, add))
            val post = queryDozeStatus()
            val verified = if (add) packageName in post.whitelistedPackages else packageName !in post.whitelistedPackages
            val ok = res.outcome == OperationOutcome.SUCCESS && verified
            ManagedOperationReport(
                outcome = if (ok) OperationOutcome.SUCCESS else res.outcome,
                previousState = "whitelisted=${!add}",
                newState = "whitelisted=${packageName in post.whitelistedPackages}",
                exitCode = res.exitCode,
                errorMessage = res.errorMessage
            ) to ok
        } ?: false
    }

    suspend fun removeMultipleFromWhitelist(packages: List<String>): Int {
        var removed = 0
        for (pkg in packages) {
            if (setWhitelisted(pkg, add = false)) {
                removed++
            }
        }
        return removed
    }

    private fun parsePhase(stdout: String, regex: Regex): DozePhase {
        val raw = regex.find(stdout)?.groupValues?.get(1) ?: return DozePhase.UNKNOWN
        return runCatching { DozePhase.valueOf(raw) }.getOrDefault(DozePhase.UNKNOWN)
    }
}
