package com.notchisland

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.sqrt

/**
 * Hosts the island as an accessibility overlay: it sits ABOVE the status bar
 * (so it can really cover the notch area) and needs no "draw over apps" permission.
 */
class IslandService : AccessibilityService() {

    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var view: IslandView? = null
    private var edge: EdgeView? = null
    private var dens = 1f
    private var firstBattery = true
    private var lastPct = 100

    private var sm: SensorManager? = null
    private var lastShake = 0L

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onPrefs() }

    private val battRx = object : BroadcastReceiver() {
        override fun onReceive(context: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val pct = if (scale > 0) level * 100 / scale else 0
            val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val ch = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val was = Hub.charging
            Hub.battery = pct
            Hub.charging = ch
            if (!firstBattery) {
                if (ch && !was) {
                    Hub.postNotice(Notice("Charging", "$pct%", null, null, "charging"), 3500)
                } else if (!ch && pct <= 15 && lastPct > 15) {
                    Hub.requestPet(Mood.SAD)
                }
            }
            lastPct = pct
            firstBattery = false
            Hub.changed()
        }
    }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(context: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_ON) startSensor() else stopSensor()
        }
    }

    private val sensorL = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) /
                SensorManager.GRAVITY_EARTH
            val now = SystemClock.elapsedRealtime()
            if (g > 2.6f && now - lastShake > 6000L) {
                lastShake = now
                Hub.requestPet(Mood.DIZZY)
            }
        }

        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun startSensor() {
        stopSensor()
        if (!Prefs.load(this).pet) return
        try {
            val m = getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val s = m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            sm = m
            m.registerListener(sensorL, s, SensorManager.SENSOR_DELAY_UI)
        } catch (e: Exception) {
        }
    }

    private fun stopSensor() {
        try { sm?.unregisterListener(sensorL) } catch (e: Exception) {}
    }

    private fun flags(touchable: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val extra = if (touchable) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return base or extra
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (view != null) return
        val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager
        dens = resources.displayMetrics.density

        // --- edge light strip (not touchable)
        val ep = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (8f * dens).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        ep.gravity = Gravity.TOP or Gravity.START
        ep.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val ev = EdgeView(this)
        edge = ev
        manager.addView(ev, ep)

        // --- the island
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags(false),
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        lp = params

        val v = IslandView(this) { w, h, touchable -> applyWindow(w, h, touchable) }
        view = v
        val size = v.windowSize()
        applyWindow(size.first, size.second, false)
        manager.addView(v, params)
        updateVisibility()

        Hub.pulseListener = { color -> edge?.sweep(color) }
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener)
        registerReceiver(battRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val sf = IntentFilter()
        sf.addAction(Intent.ACTION_SCREEN_ON)
        sf.addAction(Intent.ACTION_SCREEN_OFF)
        registerReceiver(screenRx, sf)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isInteractive) startSensor()
        } catch (e: Exception) {
        }
    }

    private fun applyWindow(w: Int, h: Int, touchable: Boolean) {
        val params = lp ?: return
        val cfg = Prefs.load(this)
        val sw = resources.displayMetrics.widthPixels
        params.width = w
        params.height = h
        params.x = (sw / 2f + cfg.dx * dens - w / 2f).toInt()
        params.y = (cfg.dy * dens).toInt()
        params.flags = flags(touchable)
        val v = view
        if (v != null && v.isAttachedToWindow) {
            try { wm?.updateViewLayout(v, params) } catch (e: Exception) {}
        }
    }

    private fun onPrefs() {
        view?.applyConfig(Prefs.load(this))
        updateVisibility()
        startSensor()
    }

    private fun updateVisibility() {
        val cfg = Prefs.load(this)
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        view?.visibility = if (cfg.enabled && portrait) View.VISIBLE else View.GONE
        edge?.visibility = if (cfg.enabled && cfg.edge && portrait) View.VISIBLE else View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        dens = resources.displayMetrics.density
        view?.applyConfig(Prefs.load(this))
        updateVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        Hub.pulseListener = null
        stopSensor()
        try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener) } catch (e: Exception) {}
        try { unregisterReceiver(battRx) } catch (e: Exception) {}
        try { unregisterReceiver(screenRx) } catch (e: Exception) {}
        try { view?.let { wm?.removeView(it) } } catch (e: Exception) {}
        try { edge?.let { wm?.removeView(it) } } catch (e: Exception) {}
        view = null
        edge = null
        super.onDestroy()
    }
}
