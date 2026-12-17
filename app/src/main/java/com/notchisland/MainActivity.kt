package com.notchisland

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusTv: TextView
    private val chips = ArrayList<Button>()

    private val bgColor = 0xFF08080C.toInt()
    private val cardColor = 0xFF14141C.toInt()
    private val dim = 0xFF8C8C99.toInt()
    private val aqua = 0xFF4FD8FF.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 28) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        buildUi()
        window.decorView.post {
            if (!Prefs.sp(this).contains("w")) detect(true)
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    // ------------------------------------------------------------------ UI

    private fun buildUi() {
        val root = ScrollView(this)
        root.setBackgroundColor(bgColor)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(52), dp(16), dp(40))
        root.addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        text(col, "Notch Island", 32f, Color.WHITE, true)
        text(col, "a living droplet for your notch", 15f, aqua, false)
        space(col, 14)

        // ---- setup
        var card = card(col)
        text(card, "1  Setup", 18f, Color.WHITE, true)
        statusTv = text(card, "", 14f, 0xFFC8C8D0.toInt(), false)
        btn(card, "Turn on the island (accessibility)", true) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Find 'Notch Island' in the list and switch it ON")
        }
        btn(card, "Allow notifications + music", true) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btn(card, "Xiaomi: autostart + no battery limits", false) {
            try {
                val i = Intent()
                i.component = ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
                startActivity(i)
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            toast("Enable Autostart, and set Battery saver to 'No restrictions'")
        }

        // ---- fit
        card = card(col)
        text(card, "2  Fit it to your notch", 18f, Color.WHITE, true)
        text(card, "Turn on the red guide and match it to your real notch.", 13f, dim, false)
        btn(card, "Auto-detect my notch", false) { detect(false) }
        toggle(card, "Show red guide on notch", "guide", false)
        val c = Prefs.load(this)
        slider(card, "Notch width (dp)", "w", 10, 260, c.w)
        slider(card, "Notch height (dp)", "h", 10, 80, c.h)
        slider(card, "Bottom corner radius (dp)", "r", 0, 60, c.r)
        slider(card, "Horizontal offset (dp)", "dx", -160, 160, c.dx)
        slider(card, "Vertical offset (dp)", "dy", -30, 30, c.dy)

        // ---- style
        card = card(col)
        text(card, "3  Style", 18f, Color.WHITE, true)
        text(card, "Water = glass rim and ripples. Ink = pure black. Neon = spinning light. Aurora = colours from your music.", 13f, dim, false)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val names = arrayOf("Water", "Ink", "Neon", "Aurora")
        for (i in names.indices) {
            val b = Button(this)
            b.text = names[i]
            b.isAllCaps = false
            b.setTextColor(Color.WHITE)
            b.setOnClickListener {
                Prefs.saveInt(this, "theme", i)
                paintChips()
            }
            chips.add(b)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), dp(8), dp(2), 0)
            row.addView(b, lp)
        }
        card.addView(row)
        paintChips()
        toggle(card, "Glow aura", "glow", true)
        toggle(card, "Drop buddy (peeks out of the notch)", "pet", true)
        toggle(card, "Edge light (comet along the top edge)", "edge", true)
        toggle(card, "Island enabled", "enabled", true)

        // ---- try
        card = card(col)
        text(card, "4  Try it", 18f, Color.WHITE, true)
        btn(card, "Make the buddy peek out", false) { Hub.requestPet(Mood.HAPPY) }
        btn(card, "Sleepy buddy", false) { Hub.requestPet(Mood.SLEEPY) }
        btn(card, "Dizzy buddy", false) { Hub.requestPet(Mood.DIZZY) }
        btn(card, "Test notification", false) {
            val icon = try { drawableToBitmap(applicationInfo.loadIcon(packageManager), 96) } catch (e: Exception) { null }
            Hub.postNotice(Notice("Notch Island", "Hello! Your island is alive.", icon, null, packageName))
        }
        btn(card, "Test incoming call", false) {
            val icon = try { drawableToBitmap(applicationInfo.loadIcon(packageManager), 96) } catch (e: Exception) { null }
            Hub.postNotice(
                Notice(
                    "Incoming call", "Mom", icon, null, packageName,
                    listOf(NoticeAction("Decline", null), NoticeAction("Answer", null)), true
                ), 8000
            )
        }
        btn(card, "Test charging", false) {
            Hub.postNotice(Notice("Charging", "${Hub.battery}%", null, null, "charging"), 3500)
        }

        text(
            col,
            "Gestures: tap the wings to open the player, tap the wavy bar to seek. Swipe left/right to skip tracks or dismiss. " +
                "Swipe up to close. Shake the phone to make the buddy dizzy.",
            13f, dim, false
        )
        setContentView(root)
    }

    private fun card(parent: LinearLayout): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(14), dp(16), dp(14))
        val bg = GradientDrawable()
        bg.setColor(cardColor)
        bg.cornerRadius = dp(18).toFloat()
        c.background = bg
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12)
        parent.addView(c, lp)
        return c
    }

    private fun paintChips() {
        val sel = Prefs.load(this).theme
        for (i in chips.indices) {
            val bg = GradientDrawable()
            bg.cornerRadius = dp(20).toFloat()
            bg.setColor(if (i == sel) 0xFF1E88B5.toInt() else 0xFF23232E.toInt())
            chips[i].background = bg
        }
    }

    private fun text(parent: LinearLayout, s: String, size: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.setPadding(0, dp(4), 0, dp(4))
        parent.addView(t)
        return t
    }

    private fun space(parent: LinearLayout, h: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(h)))
    }

    private fun btn(parent: LinearLayout, label: String, primary: Boolean, onClick: () -> Unit) {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        val bg = GradientDrawable()
        bg.cornerRadius = dp(22).toFloat()
        bg.setColor(if (primary) 0xFF1E88B5.toInt() else 0xFF23232E.toInt())
        b.background = bg
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(8)
        parent.addView(b, lp)
    }

    private fun toggle(parent: LinearLayout, label: String, key: String, def: Boolean) {
        val s = Switch(this)
        s.text = label
        s.setTextColor(Color.WHITE)
        s.isChecked = Prefs.sp(this).getBoolean(key, def)
        s.setPadding(0, dp(10), 0, dp(10))
        s.setOnCheckedChangeListener { _, v -> Prefs.saveBool(this, key, v) }
        parent.addView(s)
    }

    private fun slider(parent: LinearLayout, title: String, key: String, min: Int, max: Int, cur: Float) {
        val tv = text(parent, "$title: ${cur.toInt()}", 13f, 0xFFC8C8D0.toInt(), false)
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = (cur - min).toInt().coerceIn(0, max - min)
        val act = this
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                val v = (min + p).toFloat()
                tv.text = "$title: ${v.toInt()}"
                if (fromUser) Prefs.saveFloat(act, key, v)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        parent.addView(sb)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ status

    private fun updateStatus() {
        val a11y = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val notif = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        val a = a11y.contains("$packageName/")
        val n = notif.contains(packageName)
        statusTv.text = (if (a) "[OK] " else "[ ] ") + "Island service (accessibility)\n" +
            (if (n) "[OK] " else "[ ] ") + "Notification + music access"
    }

    // ------------------------------------------------------------------ notch detection

    private fun detect(silent: Boolean) {
        val cut = window.decorView.rootWindowInsets?.displayCutout
        val d = resources.displayMetrics.density
        val sw = resources.displayMetrics.widthPixels
        val r = cut?.boundingRects?.firstOrNull { it.top <= 1 && it.width() > 0 && it.height() > 0 }
        if (r == null) {
            if (!silent) {
                toast("Your phone did not report a notch (MIUI often hides it). Use the red guide + sliders instead.")
            }
            return
        }
        val w = r.width() / d
        val h = r.height() / d
        Prefs.saveFloat(this, "w", w)
        Prefs.saveFloat(this, "h", h)
        Prefs.saveFloat(this, "dx", (r.exactCenterX() - sw / 2f) / d)
        Prefs.saveFloat(this, "dy", 0f)
        Prefs.saveFloat(this, "r", minOf(w / 2f, h))
        if (!silent) toast("Notch detected: ${w.toInt()} x ${h.toInt()} dp")
        recreate()
    }
}
