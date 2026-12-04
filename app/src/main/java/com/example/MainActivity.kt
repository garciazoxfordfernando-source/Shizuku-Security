package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.navigation.AppRoute
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.AuditScreen
import com.example.ui.screens.EnergyScreen
import com.example.ui.screens.HistorySettingsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OptimizationScreen
import com.example.ui.screens.SleepFreezeScreen
import com.example.ui.theme.ShizukuSecurityTheme
import com.example.ui.viewmodel.AppViewModelFactory
import com.example.ui.viewmodel.ControlAndEnergyViewModel
import com.example.ui.viewmodel.HomeAndAuditViewModel
import com.example.ui.viewmodel.OptimizationViewModel

private data class NavItem(
    val route: AppRoute,
    val labelRes: Int,
    val icon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as ShizukuSecurityApp
        val factory = AppViewModelFactory(app.container)

        setContent {
            val homeAuditVm: HomeAndAuditViewModel = viewModel(factory = factory)
            val optVm: OptimizationViewModel = viewModel(factory = factory)
            val controlEnergyVm: ControlAndEnergyViewModel = viewModel(factory = factory)

            val prefs by controlEnergyVm.preferences.collectAsStateWithLifecycle()

            ShizukuSecurityTheme(
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColorEnabled
            ) {
                ShizukuSecurityRoot(
                    homeAuditVm = homeAuditVm,
                    optVm = optVm,
                    controlEnergyVm = controlEnergyVm
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? ShizukuSecurityApp)?.container?.shizukuConnectionManager?.refreshStatus()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShizukuSecurityRoot(
    homeAuditVm: HomeAndAuditViewModel,
    optVm: OptimizationViewModel,
    controlEnergyVm: ControlAndEnergyViewModel
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val context = LocalContext.current

    val shizukuState by homeAuditVm.shizukuState.collectAsStateWithLifecycle()
    val capabilities by homeAuditVm.capabilities.collectAsStateWithLifecycle()
    val installedApps by homeAuditVm.installedApps.collectAsStateWithLifecycle()
    val profiles by homeAuditVm.profiles.collectAsStateWithLifecycle()
    val auditState by homeAuditVm.auditState.collectAsStateWithLifecycle()
    val recentLogs by homeAuditVm.recentLogs.collectAsStateWithLifecycle()

    val optState by optVm.uiState.collectAsStateWithLifecycle()
    val optProgress by optVm.progress.collectAsStateWithLifecycle()

    val prefs by controlEnergyVm.preferences.collectAsStateWithLifecycle()
    val restrictedApps by controlEnergyVm.restrictedApps.collectAsStateWithLifecycle()
    val reinstallRules by controlEnergyVm.reinstallRules.collectAsStateWithLifecycle()
    val exclusions by controlEnergyVm.exclusions.collectAsStateWithLifecycle()
    val energyState by controlEnergyVm.energyState.collectAsStateWithLifecycle()
    val controlMessage by controlEnergyVm.controlMessage.collectAsStateWithLifecycle()

    LaunchedEffect(installedApps) {
        if (installedApps.isNotEmpty()) {
            optVm.refresh(installedApps)
            controlEnergyVm.refreshEnergy(installedApps)
        }
    }

    val primaryBottomItems = listOf(
        NavItem(AppRoute.Home, R.string.nav_home, Icons.Filled.Home, "nav_home"),
        NavItem(AppRoute.Audit, R.string.nav_audit, Icons.Filled.Security, "nav_audit"),
        NavItem(AppRoute.Optimization, R.string.nav_optimize, Icons.Filled.Bolt, "nav_optimize"),
        NavItem(AppRoute.SleepFreeze, R.string.nav_sleep_freeze, Icons.Filled.Lock, "nav_sleep_freeze"),
        NavItem(AppRoute.Energy, R.string.nav_energy, Icons.Filled.BatterySaver, "nav_energy")
    )

    val allRailItems = primaryBottomItems + listOf(
        NavItem(AppRoute.Apps, R.string.nav_apps, Icons.Filled.Apps, "nav_apps"),
        NavItem(AppRoute.HistorySettings, R.string.nav_history_settings, Icons.Filled.History, "nav_history_settings")
    )

    fun navigateSingleTop(route: AppRoute) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        IconButton(
                            onClick = { navigateSingleTop(AppRoute.Apps) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("topbar_apps_button")
                        ) {
                            Icon(
                                Icons.Filled.Apps,
                                contentDescription = stringResource(R.string.nav_apps)
                            )
                        }
                        IconButton(
                            onClick = { navigateSingleTop(AppRoute.HistorySettings) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("topbar_history_button")
                        ) {
                            Icon(
                                Icons.Filled.History,
                                contentDescription = stringResource(R.string.nav_history_settings)
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        primaryBottomItems.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateSingleTop(item.route) },
                                icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                label = { Text(stringResource(item.labelRes), maxLines = 1) },
                                modifier = Modifier.testTag(item.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        allRailItems.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateSingleTop(item.route) },
                                icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.tag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = AppRoute.Home,
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxSize()
                    ) {
                        composable<AppRoute.Home> {
                            HomeScreen(
                                shizukuState = shizukuState,
                                auditState = auditState,
                                installedApps = installedApps,
                                profiles = profiles,
                                dozeStatus = energyState.dozeStatus,
                                restrictedApps = restrictedApps,
                                recentLogs = recentLogs,
                                onAuthorizeShizuku = { homeAuditVm.requestShizukuPermission() },
                                onReconnectShizuku = { homeAuditVm.reconnectShizuku() },
                                onOpenShizukuApp = { homeAuditVm.openShizukuApp() },
                                onNavigateToAudit = { navigateSingleTop(AppRoute.Audit) },
                                onNavigateToOptimization = { navigateSingleTop(AppRoute.Optimization) },
                                onNavigateToSleepFreeze = { navigateSingleTop(AppRoute.SleepFreeze) },
                                onNavigateToEnergy = { navigateSingleTop(AppRoute.Energy) },
                                onNavigateToHistory = { navigateSingleTop(AppRoute.HistorySettings) }
                            )
                        }

                        composable<AppRoute.Audit> {
                            AuditScreen(
                                auditState = auditState,
                                shizukuState = shizukuState,
                                onRefresh = { homeAuditVm.refreshAll() },
                                onApplyHardening = { homeAuditVm.applyHardening(it) },
                                onRevokePermission = { pkg, perm, uid ->
                                    homeAuditVm.revokePermission(pkg, perm, uid)
                                },
                                onCaptureBaseline = { homeAuditVm.captureBaseline() }
                            )
                        }

                        composable<AppRoute.Optimization> {
                            OptimizationScreen(
                                uiState = optState,
                                progress = optProgress,
                                shizukuState = shizukuState,
                                capabilities = capabilities,
                                onRefresh = { optVm.refresh(installedApps) },
                                onSelectMode = { optVm.selectMode(it) },
                                onReoptimize = { optVm.runReoptimization(installedApps) },
                                onOptimizeSingle = { pkg, mode -> optVm.optimizeSingleApp(pkg, mode) },
                                onTrimCaches = { optVm.trimSystemCaches() },
                                onArtCleanup = { optVm.runArtCleanup() },
                                onDeleteCandidate = { optVm.deleteSafeCandidate(it) }
                            )
                        }

                        composable<AppRoute.Energy> {
                            EnergyScreen(
                                energyState = energyState,
                                preferences = prefs,
                                shizukuState = shizukuState,
                                capabilities = capabilities,
                                onRefresh = { controlEnergyVm.refreshEnergy(installedApps) },
                                onForceIdle = { controlEnergyVm.forceIdle(it) },
                                onUnforceIdle = { controlEnergyVm.unforceIdle() },
                                onToggleDozeWhitelist = { pkg, add ->
                                    controlEnergyVm.toggleDozeWhitelist(pkg, add)
                                },
                                onSetDozeOnScreenOff = { controlEnergyVm.setDozeOnScreenOff(it) },
                                onSetDozeScreenOffDelay = { controlEnergyVm.setDozeScreenOffDelay(it) },
                                onSetDozeUnforceOnUnlock = { controlEnergyVm.setDozeUnforceOnUnlock(it) },
                                onSetStandbyBucket = { pkg, uid, bucket, protected ->
                                    controlEnergyVm.setStandbyBucket(pkg, uid, bucket, protected)
                                }
                            )
                        }

                        composable<AppRoute.Apps> {
                            AppsScreen(
                                installedApps = installedApps,
                                restrictedApps = restrictedApps,
                                shizukuState = shizukuState,
                                rememberRulesGlobal = prefs.rememberRulesOnReinstall,
                                evaluatePermission = { pkg, perm ->
                                    homeAuditVm.evaluatePermission(pkg, perm)
                                },
                                onRestrictApp = { appInfo, mode, remember ->
                                    controlEnergyVm.restrictApp(appInfo, mode, remember)
                                },
                                onRestoreApp = { controlEnergyVm.restoreAndRemove(it) },
                                onCompileApp = { pkg, mode -> optVm.optimizeSingleApp(pkg, mode) },
                                onAddExclusion = { pkg, reason ->
                                    controlEnergyVm.addUserExclusion(pkg, reason)
                                },
                                onAddDozeWhitelist = { pkg ->
                                    controlEnergyVm.toggleDozeWhitelist(pkg, true)
                                },
                                onRevokePermission = { pkg, perm, uid ->
                                    homeAuditVm.revokePermission(pkg, perm, uid)
                                }
                            )
                        }

                        composable<AppRoute.SleepFreeze> {
                            SleepFreezeScreen(
                                restrictedApps = restrictedApps,
                                installedApps = installedApps,
                                reinstallRules = reinstallRules,
                                preferences = prefs,
                                shizukuState = shizukuState,
                                hasUsageAccess = controlEnergyVm.hasUsageStatsAccess(),
                                controlMessage = controlMessage,
                                onChangeMode = { entry, mode ->
                                    controlEnergyVm.changeRestrictedMode(entry, mode)
                                },
                                onRestoreAndRemove = { controlEnergyVm.restoreAndRemove(it) },
                                onTemporaryWake = { controlEnergyVm.temporarilyWake(it) },
                                onRestoreAllFrozen = { controlEnergyVm.restoreAllFrozen() },
                                onToggleRememberForApp = { pkg, rem ->
                                    controlEnergyVm.toggleRememberForApp(pkg, rem)
                                },
                                onDeleteReinstallRule = { controlEnergyVm.deleteReinstallRule(it) },
                                onSetAutoRestrictEnabled = { controlEnergyVm.setAutoRestrictEnabled(it) },
                                onSetAutoRestrictDelay = { controlEnergyVm.setAutoRestrictDelaySeconds(it) },
                                onSetAutoFreezeEnabled = { controlEnergyVm.setAutoFreezeEnabled(context, it) },
                                onSetTemporaryBypassDuration = { controlEnergyVm.setTemporaryBypassDurationSeconds(it) },
                                onSetRememberRulesGlobal = { controlEnergyVm.setRememberRulesOnReinstall(it) },
                                onToggleFloatingMenu = { controlEnergyVm.setFloatingMenuEnabled(context, it) },
                                onSetFloatingMenuDelay = { controlEnergyVm.setFloatingMenuDelaySeconds(it) }
                            )
                        }

                        composable<AppRoute.HistorySettings> {
                            HistorySettingsScreen(
                                logs = recentLogs,
                                exclusions = exclusions,
                                preferences = prefs,
                                shizukuState = shizukuState,
                                capabilities = capabilities,
                                onSetThemeMode = { controlEnergyVm.setThemeMode(it) },
                                onSetDynamicColor = { controlEnergyVm.setDynamicColor(it) },
                                onRemoveExclusion = { controlEnergyVm.removeUserExclusion(it) },
                                onClearLogs = { controlEnergyVm.clearLogs() }
                            )
                        }
                    }
                }
            }
        }
    }
}
