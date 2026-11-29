package com.example.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.ShizukuSecurityApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingMenuService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var rootContainer: LinearLayout? = null
    private var panelView: LinearLayout? = null
    private var listContainer: LinearLayout? = null
    private var isExpanded = false
    private var lastLaunchAt = 0L

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        createNotificationChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        setupOverlayWindow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CLOSE) {
            serviceScope.launch {
                (applicationContext as? ShizukuSecurityApp)?.container?.preferencesStore?.setFloatingMenuEnabled(false)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        refreshPanelEntries()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        rootContainer?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        rootContainer = null
        super.onDestroy()
    }

    private fun setupOverlayWindow() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        windowManager = wm

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 240
        }

        serviceScope.launch {
            val app = applicationContext as? ShizukuSecurityApp ?: return@launch
            val prefs = app.container.preferencesStore.preferencesFlow.first()
            params.x = prefs.floatingMenuX
            params.y = prefs.floatingMenuY
            rootContainer?.let { runCatching { wm.updateViewLayout(it, params) } }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val toggleChip = TextView(this).apply {
            text = "Shizuku"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B4F6C"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        toggleChip.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        wm.updateViewLayout(container, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        serviceScope.launch {
                            (applicationContext as? ShizukuSecurityApp)?.container?.preferencesStore
                                ?.setFloatingMenuPosition(params.x, params.y)
                        }
                    } else {
                        isExpanded = !isExpanded
                        panelView?.visibility = if (isExpanded) View.VISIBLE else View.GONE
                        if (isExpanded) refreshPanelEntries()
                    }
                    true
                }
                else -> false
            }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20F172A"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }

        val header = TextView(this).apply {
            text = getString(R.string.floating_notif_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 0, 0, dp(8))
        }
        panel.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(230), dp(190))
        }
        val items = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(items)
        panel.addView(scroll)
        listContainer = items

        val restoreAllBtn = Button(this).apply {
            text = getString(R.string.floating_restore_all)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                serviceScope.launch {
                    val app = applicationContext as? ShizukuSecurityApp ?: return@launch
                    app.container.appLifecycleController.restoreAllFrozen()
                    refreshPanelEntries()
                }
            }
        }
        panel.addView(restoreAllBtn)

        val closeBtn = Button(this).apply {
            text = getString(R.string.floating_close)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                serviceScope.launch {
                    (applicationContext as? ShizukuSecurityApp)?.container?.preferencesStore?.setFloatingMenuEnabled(false)
                    stopSelf()
                }
            }
        }
        panel.addView(closeBtn)

        container.addView(toggleChip)
        container.addView(panel)
        panelView = panel
        rootContainer = container

        wm.addView(container, params)
    }

    private fun refreshPanelEntries() {
        val list = listContainer ?: return
        val app = applicationContext as? ShizukuSecurityApp ?: return
        serviceScope.launch(Dispatchers.IO) {
            val entries = app.container.database.restrictedAppDao().getAll()
            val prefs = app.container.preferencesStore.preferencesFlow.first()
            launch(Dispatchers.Main.immediate) {
                list.removeAllViews()
                if (entries.isEmpty()) {
                    val emptyView = TextView(this@FloatingMenuService).apply {
                        text = getString(R.string.floating_empty)
                        setTextColor(Color.LTGRAY)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, dp(8), 0, dp(8))
                    }
                    list.addView(emptyView)
                } else {
                    for (entry in entries) {
                        val rowBtn = Button(this@FloatingMenuService).apply {
                            text = "${entry.appLabel} (${entry.mode})"
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setOnClickListener {
                                val now = System.currentTimeMillis()
                                // Protection against repeated rapid taps
                                if (now - lastLaunchAt < 2500L) return@setOnClickListener
                                lastLaunchAt = now

                                serviceScope.launch {
                                    val delaySec = prefs.floatingMenuRestoreDelaySeconds
                                    val woke = app.container.appLifecycleController.temporarilyWakeApp(
                                        entry.packageName,
                                        bypassDurationMs = 30_000L
                                    )
                                    if (woke) {
                                        val launch = packageManager.getLaunchIntentForPackage(entry.packageName)
                                        if (launch != null) {
                                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            startActivity(launch)
                                            app.container.foregroundAppWatcher.scheduleExitReapply(
                                                entry.packageName,
                                                delaySec
                                            )
                                        }
                                        isExpanded = false
                                        panelView?.visibility = View.GONE
                                    }
                                }
                            }
                        }
                        list.addView(rowBtn)
                    }
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.floating_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.floating_channel_desc)
            }
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val closeIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingMenuService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.floating_notif_title))
            .setContentText(getString(R.string.floating_notif_text))
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.floating_close), closeIntent)
            .setOngoing(true)
            .build()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val CHANNEL_ID = "floating_menu_channel"
        private const val NOTIF_ID = 4102
        const val ACTION_CLOSE = "com.shizuku.security.app.overlay.ACTION_CLOSE"

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingMenuService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingMenuService::class.java))
        }
    }
}
