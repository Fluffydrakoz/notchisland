package com.notchisland

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.content.res.ColorStateList

class MainActivity : Activity() {

    private val BG_TOP = 0xFF070A12.toInt()
    private val BG_BOT = 0xFF111830.toInt()
    private val CARD = 0xFF10162A.toInt()
    private val CARD_LINE = 0xFF1E2744.toInt()
    private val TXT = 0xFFF2F4FA.toInt()
    private val SUB = 0xFF8E97B2.toInt()
    private val OK = 0xFF4CE07A.toInt()

    private var preview: IslandView? = null
    private var aurora: AuroraView? = null
    private var intro = true
    private val ui = Handler(Looper.getMainLooper())
    private var demoI = 0
    private val demos = listOf(
        Notice("hello", kind = Notice.Kind.HELLO),
        Notice("Maya", "Are we still on for tonight? 🍕", kind = Notice.Kind.NOTIF),
        Notice("86%", kind = Notice.Kind.CHARGING, progress = 0.86f),
        Notice("Midnight City", "M83 · Hurry Up, We're Dreaming", kind = Notice.Kind.MEDIA),
        Notice("12%", kind = Notice.Kind.BATTERY, progress = 0.12f),
        Notice("9:41", "Battery 86% · Charging", kind = Notice.Kind.INFO, progress = 0.86f)
    )
    private val demoRun = object : Runnable {
        override fun run() {
            val p = preview
            if (p != null) {
                val n = demos[demoI++ % demos.size]
                if (n.kind == Notice.Kind.MEDIA) p.clearKind(Notice.Kind.MEDIA)
                p.show(n)
            }
            ui.postDelayed(this, 5600)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    override fun onResume() {
        super.onResume()
        if (Prefs.bool(this, "enabled", false) && Settings.canDrawOverlays(this) && !IslandService.running) {
            try { IslandService.start(this) } catch (e: Exception) { }
        }
        render()
        ui.removeCallbacks(demoRun)
        ui.postDelayed(demoRun, 900)
    }

    override fun onPause() {
        aurora?.alive = false
        ui.removeCallbacks(demoRun)
        super.onPause()
    }

    // ---------------- permission state ----------------

    private fun overlayOk() = Settings.canDrawOverlays(this)
    private fun postNotifOk() = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    private fun listenerOk(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }

    private fun openOverlaySettings() =
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))

    private fun askPostNotif() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (r.isNotEmpty() && r[0] != PackageManager.PERMISSION_GRANTED) {
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (e: Exception) { }
        }
        render()
    }

    private fun openListenerSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, NotifListener::class.java).flattenToString()))
            } else startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun openAppInfo() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    // ---------------- ui helpers ----------------

    private fun box(color: Int, radiusDp: Int, line: Int = 0): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
        if (line != 0) setStroke(dp(1), line)
    }

    private fun tv(s: String, sp: Float, color: Int = TXT, bold: Boolean = false) = TextView(this).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(0f, 1.12f)
    }

    private fun lp(w: Int, h: Int, top: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(CARD, 26, CARD_LINE)
        setPadding(dp(18), dp(18), dp(18), dp(18))
    }

    private fun button(label: String, filled: Boolean, onClick: () -> Unit): TextView {
        val t = Themes.current(this)
        val base = if (filled) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(t.a, t.b)).apply {
            cornerRadius = dp(22).toFloat()
        } else box(0x00000000, 22, 0xFF2C3860.toInt())
        return TextView(this).apply {
            text = label; gravity = Gravity.CENTER
            setTextColor(if (filled) Color.BLACK else TXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), base, null)
            isClickable = true
            setOnClickListener { onClick() }
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(3.2f)).start()
                }
                false
            }
        }
    }

    private fun badge(ok: Boolean, n: Int): TextView = tv(if (ok) "✓" else "$n", 15f, if (ok) Color.BLACK else TXT, true).apply {
        gravity = Gravity.CENTER
        background = if (ok) box(OK, 18) else box(0xFF1A2342.toInt(), 18, 0xFF2C3860.toInt())
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
    }

    private fun step(parent: LinearLayout, n: Int, ok: Boolean, title: String, desc: String,
                     action: String?, extra: (LinearLayout) -> Unit = {}) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(badge(ok, n))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 16f, TXT, true))
        col.addView(tv(desc, 13.5f, SUB).apply { setPadding(0, dp(3), 0, 0) })
        if (!ok && action != null) {
            extra(col)
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14) })
        parent.addView(row, lp(-1, -2, if (n == 1) 0 else 18))
    }

    private fun slider(parent: LinearLayout, label: String, key: String, min: Int, max: Int, def: Int) {
        val value = Prefs.int(this, key, def).coerceIn(min, max)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(tv(label, 14f, TXT), LinearLayout.LayoutParams(0, -2, 1f))
        val vt = tv("$value dp", 14f, SUB)
        head.addView(vt)
        parent.addView(head, lp(-1, -2, 14))
        val t = Themes.current(this)
        val sb = SeekBar(this).apply {
            this.max = max - min; progress = value - min
            progressTintList = ColorStateList.valueOf(t.a)
            thumbTintList = ColorStateList.valueOf(t.a)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF2C3860.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    val v = p + min
                    vt.text = "$v dp"
                    Prefs.setInt(this@MainActivity, key, v)
                    pushPreviewNotch()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        parent.addView(sb, lp(-1, -2, 2))
    }

    private fun toggle(parent: LinearLayout, label: String, sub: String, key: String, def: Boolean) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(label, 15f, TXT, true)); col.addView(tv(sub, 12.5f, SUB))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(styledSwitch(Prefs.bool(this, key, def)) { Prefs.setBool(this, key, it) })
        parent.addView(row, lp(-1, -2, 14))
    }

    private fun styledSwitch(on: Boolean, change: (Boolean) -> Unit) = Switch(this).apply {
        val t = Themes.current(this@MainActivity)
        isChecked = on
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(t.a, 0xFF8E97B2.toInt()))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf((t.a and 0x00FFFFFF) or 0x55000000, 0xFF2C3860.toInt()))
        setOnCheckedChangeListener { _, c -> change(c) }
    }

    private fun pushPreviewNotch() {
        val d = resources.displayMetrics.density
        preview?.setNotch(Prefs.int(this, "w", 120) * d, Prefs.int(this, "h", 34) * d)
    }

    // ---------------- screen ----------------

    private fun render() {
        val theme = Themes.current(this)
        val root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(BG_TOP, BG_BOT))
        }
        val au = AuroraView(this, theme.a, theme.b)
        aurora = au
        root.addView(au, FrameLayout.LayoutParams(-1, -1))
        val sv = ScrollView(this).apply {
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setOnApplyWindowInsetsListener { v, ins ->
                v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(40))
        }
        sv.addView(col)

        val title = tv("Notch Island", 34f, TXT, true)
        title.post {
            title.paint.shader = LinearGradient(0f, 0f, title.paint.measureText("Notch Island"), 0f,
                intArrayOf(Color.WHITE, theme.a, theme.b), null, Shader.TileMode.CLAMP)
            title.invalidate()
        }
        col.addView(title)
        col.addView(tv("A living island for your camera cut-out.", 15f, SUB).apply { setPadding(0, dp(2), 0, 0) })

        // ---- live preview
        val pv = FrameLayout(this).apply {
            background = box(0xFF05070D.toInt(), 30, CARD_LINE)
            clipToOutline = true
        }
        val d = resources.displayMetrics.density
        val island = IslandView(this).apply {
            applyTheme(theme)
            setNotch(Prefs.int(this@MainActivity, "w", 120) * d, Prefs.int(this@MainActivity, "h", 34) * d)
            infoProvider = { demos.last() }
        }
        preview = island
        pv.addView(island, FrameLayout.LayoutParams(-1, dp(150)))
        pv.addView(tv("Live preview · tap or swipe up on the island", 12f, SUB).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(12) })
        col.addView(pv, lp(-1, dp(190), 20))

        // ---- theme chips
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        Themes.all.forEachIndexed { i, t ->
            val sel = t === theme
            val dot = View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.a, t.b)).apply {
                    shape = GradientDrawable.OVAL
                    if (sel) setStroke(dp(3), Color.WHITE)
                }
                setOnClickListener { Prefs.setInt(this@MainActivity, "theme", i); render() }
            }
            chips.addView(dot, LinearLayout.LayoutParams(dp(38), dp(38)).apply { setMargins(dp(8), 0, dp(8), 0) })
        }
        col.addView(chips, lp(-1, -2, 16))

        // ---- guided setup
        val allReq = overlayOk()
        val setup = card()
        val done = listOf(overlayOk(), postNotifOk(), listenerOk()).count { it }
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(tv("Set up in 3 taps", 20f, TXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        hdr.addView(tv("$done / 3", 13f, if (done == 3) Color.BLACK else TXT, true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = if (done == 3) box(OK, 14) else box(0xFF1A2342.toInt(), 14, 0xFF2C3860.toInt())
        })
        setup.addView(hdr)
        setup.addView(tv("Nothing to type and nothing risky: each step opens the exact screen and you only flip one switch. This app has no internet access and can't read your screen.",
            13.5f, SUB).apply { setPadding(0, dp(4), 0, dp(18)) })

        step(setup, 1, overlayOk(), "Show the island on screen",
            "Turn on “Allow display over other apps” for Notch Island. This is the only required step.", "Open") { c ->
            c.addView(button("Open the switch", true) { openOverlaySettings() }, lp(-2, -2, 12))
        }
        step(setup, 2, postNotifOk(), "Allow its small status notice",
            "Android needs this to keep the island running in the background. Tap Allow in the pop-up.", "Allow") { c ->
            c.addView(button("Allow", true) { askPostNotif() }, lp(-2, -2, 12))
        }
        step(setup, 3, listenerOk(), "Optional: show notifications & music",
            "Lets the island display incoming notifications and what's playing. Skip it and the island still works.", "Open") { c ->
            c.addView(button("Open notification access", false) { openListenerSettings() }, lp(-2, -2, 12))
            if (Build.VERSION.SDK_INT >= 33) {
                c.addView(tv("Switch greyed out or says “Restricted setting”? Android blocks this for apps installed from a file. Tap below, then ⋮ (top right) → Allow restricted settings, and come back.",
                    12.5f, 0xFFFFC857.toInt()).apply { setPadding(0, dp(10), 0, 0) })
                c.addView(button("Open App info", false) { openAppInfo() }, lp(-2, -2, 8))
            }
        }
        col.addView(setup, lp(-1, -2, 20))

        // ---- master switch
        val master = card()
        val mrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val mcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mcol.addView(tv("Island", 20f, TXT, true))
        mcol.addView(tv(if (allReq) "Switch it on and look at the top of your screen." else "Finish step 1 first.", 13.5f, SUB))
        mrow.addView(mcol, LinearLayout.LayoutParams(0, -2, 1f))
        val on = Prefs.bool(this, "enabled", false) && allReq && IslandService.running
        mrow.addView(styledSwitch(on) { c ->
            if (c) {
                if (!overlayOk()) { Toast.makeText(this, "Do step 1 first", Toast.LENGTH_SHORT).show(); render(); return@styledSwitch }
                Prefs.setBool(this, "enabled", true); IslandService.start(this)
                ui.postDelayed({ Hub.post(Notice("hello", kind = Notice.Kind.HELLO)) }, 1100)
            } else { Prefs.setBool(this, "enabled", false); IslandService.stop(this) }
        })
        master.addView(mrow)
        master.addView(button("Send a test notification", false) {
            if (IslandService.running) Hub.post(Notice("Hello!", "Your island is alive. ✨", kind = Notice.Kind.NOTIF))
            else Toast.makeText(this, "Turn the island on first", Toast.LENGTH_SHORT).show()
        }, lp(-1, -2, 16))
        col.addView(master, lp(-1, -2, 16))

        // ---- fit card
        val fit = card()
        fit.addView(tv("Fit it to your phone", 20f, TXT, true))
        fit.addView(tv("The black pill should sit exactly over your camera cut-out.", 13.5f, SUB).apply { setPadding(0, dp(4), 0, dp(6)) })
        fit.addView(button("Auto-detect my notch", true) { autoDetect() }, lp(-1, -2, 8))
        slider(fit, "Width", "w", 40, 220, 120)
        slider(fit, "Height", "h", 18, 70, 34)
        slider(fit, "Horizontal shift", "x", -160, 160, 0)
        slider(fit, "Vertical shift", "y", -12, 60, 0)
        col.addView(fit, lp(-1, -2, 16))

        // ---- what to show
        val what = card()
        what.addView(tv("What it shows", 20f, TXT, true))
        toggle(what, "Battery & charging", "Bolt when you plug in, warning when low", "batt", true)
        toggle(what, "Notifications", "Needs step 3", "notifs", true)
        toggle(what, "Now playing", "Stays compact while music plays · needs step 3", "media", true)
        col.addView(what, lp(-1, -2, 16))

        root.addView(sv, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        if (intro) {
            intro = false
            for (i in 0 until col.childCount) {
                val v = col.getChildAt(i)
                v.alpha = 0f; v.translationY = dp(40).toFloat()
                v.animate().alpha(1f).translationY(0f).setStartDelay(60L + i * 85L).setDuration(620)
                    .setInterpolator(DecelerateInterpolator(2.2f)).start()
            }
        }
    }

    private fun autoDetect() {
        val cut = window.decorView.rootWindowInsets?.displayCutout
        val d = resources.displayMetrics.density
        val r = cut?.boundingRects?.firstOrNull { it.top <= (6 * d) && it.width() > 0 }
        if (r == null) {
            Toast.makeText(this, "Android didn't report a notch. Use the sliders.", Toast.LENGTH_LONG).show()
            return
        }
        val w = (r.width() / d).toInt() + 8
        val h = (r.height() / d).toInt() + 3
        val x = ((r.centerX() - resources.displayMetrics.widthPixels / 2f) / d).toInt()
        Prefs.setInt(this, "w", w); Prefs.setInt(this, "h", h); Prefs.setInt(this, "x", x); Prefs.setInt(this, "y", 0)
        Toast.makeText(this, "Notch found: $w × $h dp", Toast.LENGTH_SHORT).show()
        render()
    }
}
