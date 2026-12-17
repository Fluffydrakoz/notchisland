package com.notchisland

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.text.DateFormat
import java.util.Date

/** Hosts the island overlay. Needs only "Display over other apps". */
class IslandService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        private const val CH = "island_running"
        @Volatile var running = false
        fun start(c: Context) { c.startForegroundService(Intent(c, IslandService::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, IslandService::class.java)) }
    }

    private lateinit var wm: WindowManager
    private var view: IslandView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var lastPlugged: Boolean? = null

    private val host = object : IslandView.Host {
        override fun resize(w: Int, h: Int) {
            val p = lp ?: return
            p.width = w; p.height = h
            val v = view ?: return
            try { if (v.isAttachedToWindow) wm.updateViewLayout(v, p) } catch (e: Exception) { }
        }
    }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_CONFIGURATION_CHANGED -> {
                    val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                    view?.visibility = if (land) View.GONE else View.VISIBLE
                    applyGeometry()
                }
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                    if (!Prefs.bool(c, "batt", true)) return
                    val (pct, _) = battery()
                    val plugged = i.action == Intent.ACTION_POWER_CONNECTED
                    if (lastPlugged == plugged) return
                    lastPlugged = plugged
                    Hub.post(Notice(if (pct >= 0) "$pct%" else "", kind = if (plugged) Notice.Kind.CHARGING else Notice.Kind.BATTERY,
                        progress = if (pct >= 0) pct / 100f else 0f))
                }
                Intent.ACTION_BATTERY_LOW -> if (Prefs.bool(c, "batt", true)) {
                    val (pct, _) = battery()
                    Hub.post(Notice("$pct%", kind = Notice.Kind.BATTERY, progress = pct / 100f))
                }
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        attach()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(rx, f)
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this)
        Hub.sink = { n -> view?.show(n) }
        Hub.clearSink = { k -> view?.clearKind(k) }
        running = true
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        running = false
        Hub.sink = null; Hub.clearSink = null
        try { unregisterReceiver(rx) } catch (e: Exception) { }
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this)
        detach()
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == "theme" || key == "w" || key == "h" || key == "x" || key == "y") applyGeometry()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Island running", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Notch Island is running")
            .setContentText("Tap to open settings")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, 0x40000000) // SPECIAL_USE
        else startForeground(1, n)
    }

    private fun attach() {
        detach()
        val v = IslandView(this, host)
        v.infoProvider = { buildInfo() }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        p.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        view = v; lp = p
        applyGeometry()
        try { wm.addView(v, p) } catch (e: Exception) { stopSelf() }
    }

    private fun detach() {
        view?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        view = null
    }

    private fun applyGeometry() {
        val v = view ?: return
        val p = lp ?: return
        val d = resources.displayMetrics.density
        v.applyTheme(Themes.current(this))
        p.x = (Prefs.int(this, "x", 0) * d).toInt()
        p.y = (Prefs.int(this, "y", 0) * d).toInt()
        v.setNotch(Prefs.int(this, "w", 120) * d, Prefs.int(this, "h", 34) * d)
        try { if (v.isAttachedToWindow) wm.updateViewLayout(v, p) } catch (e: Exception) { }
    }

    private fun battery(): Pair<Int, Boolean> {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val st = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        return Pair(if (lvl >= 0 && sc > 0) lvl * 100 / sc else -1, chg)
    }

    private fun buildInfo(): Notice {
        val (pct, chg) = battery()
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        val line = if (pct >= 0) "Battery $pct%" + if (chg) " · Charging" else "" else ""
        return Notice(time, line, kind = Notice.Kind.INFO, progress = if (pct >= 0) pct / 100f else -1f)
    }
}
