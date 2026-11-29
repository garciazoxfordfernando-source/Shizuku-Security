package com.example.engine.appcontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager
import com.example.ShizukuSecurityApp
import com.example.core.model.AppControlMode
import com.example.core.model.OperationOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PackageEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        val action = intent.action ?: return
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        val app = context.applicationContext as? ShizukuSecurityApp ?: return

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handlePackageEvent(app, pkg, action, replacing)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    suspend fun handlePackageEvent(
        app: ShizukuSecurityApp,
        pkg: String,
        action: String,
        replacing: Boolean
    ) {
        when (action) {
            Intent.ACTION_PACKAGE_REPLACED -> {
                app.container.artOptimizationEngine.markPackageRecentlyUpdated(pkg)
                app.container.operationManager.recordPassiveResult(
                    packageName = pkg,
                    operationType = "PACKAGE_UPDATED",
                    previousState = "previous_version",
                    newState = "updated_needs_art_check",
                    outcome = OperationOutcome.SUCCESS,
                    exitCode = 0,
                    errorMessage = null,
                    capabilityUsed = "PACKAGE_EVENT_OBSERVER",
                    executionMode = app.container.shizukuConnectionManager.state.value.executionMode
                )
            }

            Intent.ACTION_PACKAGE_REMOVED -> {
                // Distinguish real uninstall from update (EXTRA_REPLACING == true during update)
                if (!replacing) {
                    val prefs = app.container.preferencesStore.preferencesFlow.first()
                    val existing = app.container.database.restrictedAppDao().getByPackage(pkg)
                    app.container.database.restrictedAppDao().deleteByPackage(pkg)
                    runCatching {
                        WorkManager.getInstance(app).cancelUniqueWork("auto_restrict_$pkg")
                    }

                    if (!prefs.rememberRulesOnReinstall && existing?.rememberOnReinstall != true) {
                        app.container.database.reinstallRuleDao().deleteByPackage(pkg)
                    }
                    app.container.operationManager.recordPassiveResult(
                        packageName = pkg,
                        operationType = "PACKAGE_UNINSTALLED",
                        previousState = existing?.mode ?: "tracked",
                        newState = if (prefs.rememberRulesOnReinstall || existing?.rememberOnReinstall == true) {
                            "removed_rule_preserved"
                        } else {
                            "removed_cleaned"
                        },
                        outcome = OperationOutcome.SUCCESS,
                        exitCode = 0,
                        errorMessage = null,
                        capabilityUsed = "REINSTALL_RULE_TRACKER",
                        executionMode = app.container.shizukuConnectionManager.state.value.executionMode
                    )
                }
            }

            Intent.ACTION_PACKAGE_ADDED -> {
                if (!replacing) {
                    val prefs = app.container.preferencesStore.preferencesFlow.first()
                    val rule = app.container.database.reinstallRuleDao().getByPackage(pkg)
                    if (prefs.rememberRulesOnReinstall && rule != null) {
                        val protection = app.container.criticalAppProtector.checkProtection(pkg)
                        if (!protection.isProtected && app.container.shizukuConnectionManager.state.value.isReady) {
                            val mode = runCatching { AppControlMode.valueOf(rule.mode) }
                                .getOrDefault(AppControlMode.SLEEP)
                            val label = runCatching {
                                val info = app.packageManager.getApplicationInfo(pkg, 0)
                                app.packageManager.getApplicationLabel(info).toString()
                            }.getOrDefault(rule.originalAppLabel)

                            app.container.appLifecycleController.restrictApp(
                                packageName = pkg,
                                userId = rule.userId,
                                appLabel = label,
                                mode = mode,
                                rememberOnReinstall = true
                            )
                        }
                    }
                }
            }
        }
    }
}
