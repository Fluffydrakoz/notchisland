package com.notchisland

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The island. Shape morphing is spring-physics; content is choreographed
 * (staggered pops, slides, count-ups); borders, ripples and sparks add life.
 */
class IslandView(ctx: Context, private val host: Host? = null) : View(ctx) {

    interface Host { fun resize(w: Int, h: Int) }

    private class Spring(var x: Float, val k: Float, val c: Float) {
        var v = 0f
        var target = x
        fun step(dt: Float) {
            var t = dt
            while (t > 0f) {
                val h = min(t, 0.004f)
                v += (-k * (x - target) - c * v) * h
                x += v * h
                t -= h
            }
        }
        fun settled() = abs(x - target) < 0.3f && abs(v) < 1.2f
    }

    private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val col: Int, val size: Float)

    private enum class State { IDLE, COMPACT, EXPANDED }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var notchW = dp(120f); private set
    var notchH = dp(34f); private set
    var theme: IslandTheme = Themes.all[0]; private set
    var infoProvider: (() -> Notice)? = null

    private val pad = dp(22f)
    private var state = State.IDLE
    private var notice: Notice? = null
    private var sticky: Notice? = null
    private var leaving = false

    private val sw = Spring(notchW, 300f, 19f)
    private val sh = Spring(notchH, 430f, 27f)
    private val sr = Spring(notchH / 2f, 380f, 26f)
    private val sa = Spring(0f, 520f, 42f)
    private val ss = Spring(1f, 700f, 30f)
    private val sd = Spring(0f, 520f, 26f)

    private val screenW get() = resources.displayMetrics.widthPixels.toFloat()
    private val rect = RectF()
    private val inflated = RectF()
    private val clip = Path()
    private val m = Matrix()
    private var sweep: SweepGradient? = null
    private val shimShader = LinearGradient(0f, 0f, dp(130f), 0f,
        intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.5f) }
    private val ripple = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.6f) }
    private val shim = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = shimShader }
    private val tTitle = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = sp(15f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val tBody = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB7BDCB.toInt(); textSize = sp(13f) }
    private val tBig = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = sp(34f); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val tSmall = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = sp(13.5f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val tHello = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(46f); typeface = Typeface.create("cursive", Typeface.NORMAL)
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bolt = Path()
    private val sparks = ArrayList<Spark>()
    private val ripples = ArrayList<Long>()

    private var titleLine = ""
    private var bodyLayout: StaticLayout? = null
    private var textW = 0f

    private var enterAt = System.nanoTime()
    private var enterT = 0f
    private var shownAt = System.nanoTime()
    private var holdMs = 4000L
    private var ga = 255
    private var rimAngle = 0f
    private var rimVel = 60f
    private var helloIdx = -1
    private var helloShader: LinearGradient? = null
    private val hello = listOf("hello" to false, "hola" to false, "bonjour" to false, "مرحبا" to true, "ciao" to false)

    private var running = false
    private var last = 0L
    private var downY = 0f
    private var swiped = false
    private var pressed = false

    private val frame = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            val dt = min((now - last) / 1e9f, 0.032f)
            last = now
            sw.step(dt); sh.step(dt); sr.step(dt); sa.step(dt); ss.step(dt); sd.step(dt)
            rimVel = 55f + (rimVel - 55f) * exp(-1.3f * dt)
            rimAngle = (rimAngle + rimVel * dt) % 360f
            val it = sparks.iterator()
            while (it.hasNext()) {
                val s = it.next()
                s.x += s.vx * dt; s.y += s.vy * dt; s.vy += dp(140f) * dt; s.life -= dt * 1.25f
                if (s.life <= 0f) it.remove()
            }
            ripples.removeAll { (now - it) / 1e9f > 0.95f }
            invalidate()
            val settled = sw.settled() && sh.settled() && sr.settled() && sa.settled() && ss.settled() && sd.settled()
            if (!settled || state != State.IDLE || sparks.isNotEmpty() || ripples.isNotEmpty()) {
                postOnAnimation(this)
            } else {
                running = false
                sw.x = sw.target; sh.x = sh.target; sr.x = sr.target; sd.x = 0f
                host?.resize((notchW + 2 * pad).toInt(), (notchH + pad).toInt())
            }
        }
    }

    private val collapseRun = Runnable { collapse() }
    private val idleRun = object : Runnable {
        override fun run() {
            if (state == State.IDLE && !pressed) {   // a little "alive" wiggle
                sw.v += dp(260f); sh.v -= dp(70f); kick()
            }
            postDelayed(this, 6500L + Random.nextLong(9000L))
        }
    }
    private val longRun = Runnable {
        if (pressed && state == State.IDLE) {
            swiped = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            show(Notice("hello", kind = Notice.Kind.HELLO))
        }
    }

    init { applyTheme(Themes.all[0]) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(idleRun, 3500L)
    }

    private fun kick() {
        if (!running) { running = true; last = System.nanoTime(); postOnAnimation(frame) }
    }

    fun applyTheme(t: IslandTheme) {
        theme = t
        sweep = SweepGradient(0f, 0f, intArrayOf(t.a, t.b, 0x00000000, 0x00000000),
            floatArrayOf(0f, 0.2f, 0.5f, 1f))
        helloIdx = -1
        invalidate()
    }

    fun setNotch(wPx: Float, hPx: Float) {
        notchW = wPx; notchH = hPx
        if (state == State.IDLE) {
            sw.target = notchW; sh.target = notchH; sr.target = notchH / 2f
            sw.x = sw.target; sh.x = sh.target; sr.x = sr.target
            host?.resize((notchW + 2 * pad).toInt(), (notchH + pad).toInt())
            invalidate()
        }
    }

    // ---------- public API ----------

    fun show(n: Notice) {
        removeCallbacks(collapseRun)
        if (n.kind == Notice.Kind.MEDIA) {
            val s = sticky
            if (s != null && s.title == n.title && s.text == n.text) { sticky = n; return }
            sticky = n
        }
        notice = n
        state = if (n.kind == Notice.Kind.CHARGING || n.kind == Notice.Kind.BATTERY) State.COMPACT else State.EXPANDED
        prepareText(n)
        retarget()
        enter()
        holdMs = when (n.kind) {
            Notice.Kind.CHARGING, Notice.Kind.BATTERY -> 3400L
            Notice.Kind.MEDIA -> 4000L
            Notice.Kind.HELLO -> 5800L
            else -> 5200L
        }
        postDelayed(collapseRun, holdMs)
        ripples.add(System.nanoTime())
        rimVel = 900f
        if (n.kind == Notice.Kind.CHARGING) spark(n)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        kick()
    }

    private fun enter() {
        leaving = false
        enterAt = System.nanoTime(); shownAt = enterAt
        sa.x = 1f; sa.v = 0f; sa.target = 1f
    }

    private fun spark(n: Notice) {
        val cx = (if (width > 0) width.toFloat() else screenW) / 2f - targetW() / 2f + dp(24f)
        val cy = targetH() / 2f
        val col = accentFor(n)
        repeat(16) {
            val ang = Random.nextFloat() * 2f * PI.toFloat()
            val sp = dp(40f + Random.nextFloat() * 90f)
            sparks.add(Spark(cx, cy, cos(ang) * sp, sin(ang) * sp - dp(30f), 1f, col, dp(1.4f + Random.nextFloat() * 1.8f)))
        }
    }

    fun clearKind(k: Notice.Kind) {
        if (sticky?.kind == k) sticky = null
        if (notice?.kind == k && state != State.IDLE && k == Notice.Kind.MEDIA) collapse()
    }

    fun collapse() {
        removeCallbacks(collapseRun)
        val s = sticky
        if (s != null) {
            if (state == State.COMPACT && notice === s) return
            notice = s
            state = State.COMPACT
            prepareText(s)
            retarget()
            enter()
        } else {
            state = State.IDLE
            retarget()
            leaving = true
            sa.target = 0f
        }
        kick()
    }

    // ---------- geometry ----------

    private fun expandedW() = min(dp(352f), screenW - dp(16f))

    private fun prepareText(n: Notice) {
        if (n.kind == Notice.Kind.INFO || n.kind == Notice.Kind.HELLO) { bodyLayout = null; titleLine = n.title; return }
        val iconBox = if (n.kind == Notice.Kind.MEDIA) dp(54f) else dp(44f)
        textW = expandedW() - dp(18f) * 2 - iconBox - dp(12f) -
                if (n.kind == Notice.Kind.MEDIA) dp(34f) else 0f
        titleLine = TextUtils.ellipsize(n.title, tTitle, textW, TextUtils.TruncateAt.END).toString()
        bodyLayout = if (n.text.isEmpty()) null else
            StaticLayout.Builder.obtain(n.text, 0, n.text.length, tBody, textW.toInt())
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    }

    private fun targetH(): Float = when (state) {
        State.IDLE -> notchH
        State.COMPACT -> max(notchH, dp(38f))
        State.EXPANDED -> when (notice?.kind) {
            Notice.Kind.INFO -> dp(92f)
            Notice.Kind.HELLO -> dp(96f)
            Notice.Kind.MEDIA -> dp(86f)
            else -> max(dp(80f), dp(32f) + dp(21f) + (bodyLayout?.height ?: 0)) + dp(6f)
        }
    }

    private fun targetW(): Float = when (state) {
        State.IDLE -> notchW
        State.COMPACT -> notchW + dp(2 * 72f)
        State.EXPANDED -> if (notice?.kind == Notice.Kind.HELLO) min(dp(300f), expandedW()) else expandedW()
    }

    private fun retarget() {
        val w = targetW(); val h = targetH()
        host?.resize((max(sw.x, w) + 2 * pad).toInt(), (max(sh.x, h) + pad).toInt())
        sw.target = w; sh.target = h
        sr.target = if (state == State.EXPANDED) min(h / 2f, dp(36f)) else h / 2f
    }

    // ---------- animation helpers ----------

    private fun ease(x: Float): Float { val t = 1f - x.coerceIn(0f, 1f); return 1f - t * t * t }

    /** damped overshoot 0 -> 1 */
    private fun pop(t: Float): Float {
        if (leaving) return 1f
        if (t <= 0f) return 0f
        val w = 15f; val z = 0.42f; val wd = w * sqrt(1f - z * z)
        return 1f - exp(-z * w * t) * (cos(wd * t) + z / sqrt(1f - z * z) * sin(wd * t))
    }

    private fun pr(delay: Float, dur: Float = 0.34f): Float =
        if (leaving) 1f else ease((enterT - delay) / dur)

    private fun al(f: Float = 1f) = (ga * f.coerceIn(0f, 1f)).toInt()

    // ---------- drawing ----------

    override fun onDraw(c: Canvas) {
        val vw = width.toFloat()
        if (vw <= 0f) return
        val now = System.nanoTime()
        enterT = (now - enterAt) / 1e9f
        ga = (255 * sa.x).toInt().coerceIn(0, 255)

        val jelly = (sw.v * 0.0045f).coerceIn(-dp(4f), dp(4f))
        val w = max(sw.x, notchW * 0.5f) + sd.x * 0.35f
        val h = max(sh.x, notchH * 0.5f) - jelly - sd.x * 0.5f
        val r = min(max(sr.x, 0f), min(w, h) / 2f)
        rect.set((vw - w) / 2f, 0f, (vw + w) / 2f, h)
        val fx = ((w - notchW) / dp(60f)).coerceIn(0f, 1f)

        c.save()
        c.scale(ss.x, ss.x, vw / 2f, 0f)

        // ripples
        for (t0 in ripples) {
            val k = ((now - t0) / 1e9f / 0.95f).coerceIn(0f, 1f)
            val e = ease(k) * dp(18f)
            inflated.set(rect.left - e, rect.top, rect.right + e, rect.bottom + e)
            ripple.color = theme.a; ripple.alpha = ((1f - k) * 150).toInt()
            c.drawRoundRect(inflated, r + e, r + e, ripple)
        }

        // body + glow
        if (fx > 0.03f) fill.setShadowLayer(dp(18f) * fx, 0f, dp(3f), (theme.b and 0x00FFFFFF) or ((130 * fx).toInt() shl 24))
        else fill.clearShadowLayer()
        c.drawRoundRect(rect, r, r, fill)
        fill.clearShadowLayer()

        // comet rim
        val sg = sweep
        if (fx > 0.03f && sg != null) {
            m.setRotate(rimAngle); m.postTranslate(rect.centerX(), rect.centerY())
            sg.setLocalMatrix(m)
            rim.shader = sg
            rim.alpha = (230 * fx).toInt()
            c.drawRoundRect(rect.left + 0.8f, rect.top + 0.8f, rect.right - 0.8f, rect.bottom - 0.8f, r, r, rim)
        }

        // content
        val n = notice
        if (n != null && ga > 4 && w > notchW + dp(12f)) {
            c.save()
            clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW)
            c.clipPath(clip)
            if (state == State.COMPACT) drawCompact(c, n) else drawExpanded(c, n)
            // shimmer sweep
            if (state == State.EXPANDED && n.kind != Notice.Kind.HELLO && !leaving) {
                val q = (enterT - 0.12f) / 0.8f
                if (q in 0f..1f) {
                    m.setTranslate(rect.left - dp(130f) + ease(q) * (rect.width() + dp(130f)), 0f)
                    shimShader.setLocalMatrix(m)
                    c.drawRect(rect, shim)
                }
            }
            // time-left hairline
            if (state == State.EXPANDED && n.kind != Notice.Kind.HELLO && !leaving) {
                val left = 1f - ((now - shownAt) / 1e6f) / holdMs
                if (left > 0f) {
                    p.color = theme.a; p.alpha = al(0.35f); p.strokeWidth = dp(2f); p.strokeCap = Paint.Cap.ROUND
                    val x0 = rect.left + dp(30f); val x1 = rect.right - dp(30f)
                    c.drawLine(x0, rect.bottom - dp(6f), x0 + (x1 - x0) * left, rect.bottom - dp(6f), p)
                    p.strokeWidth = 0f; p.strokeCap = Paint.Cap.BUTT
                }
            }
            c.restore()
        }

        // sparks
        for (s in sparks) {
            p.color = s.col; p.alpha = (255 * s.life.coerceIn(0f, 1f)).toInt()
            c.drawCircle(s.x, s.y, s.size * (0.4f + 0.6f * s.life), p)
        }
        c.restore()
    }

    private fun accentFor(n: Notice): Int = when (n.kind) {
        Notice.Kind.CHARGING -> 0xFF4CE07A.toInt()
        Notice.Kind.BATTERY -> 0xFFFF5A5A.toInt()
        else -> theme.a
    }

    private fun boltPath(cx: Float, cy: Float, s: Float) {
        bolt.reset()
        val pts = listOf(0.58f to 0f, 0.12f to 0.56f, 0.44f to 0.56f, 0.34f to 1f, 0.9f to 0.38f, 0.56f to 0.38f)
        pts.forEachIndexed { i, q ->
            val x = cx + (q.first - 0.5f) * s; val y = cy + (q.second - 0.5f) * s
            if (i == 0) bolt.moveTo(x, y) else bolt.lineTo(x, y)
        }
        bolt.close()
    }

    private fun drawRing(c: Canvas, cx: Float, cy: Float, rad: Float, prog: Float, col: Int, a: Int) {
        ring.strokeWidth = rad * 0.28f
        ring.color = col; ring.alpha = (a * 0.22f).toInt()
        c.drawCircle(cx, cy, rad, ring)
        ring.alpha = a
        c.drawArc(cx - rad, cy - rad, cx + rad, cy + rad, -90f, 360f * prog.coerceIn(0f, 1f), false, ring)
    }

    private fun drawEq(c: Canvas, x: Float, cy: Float, hMax: Float, a: Int) {
        val t = System.nanoTime() / 1e9f
        p.color = theme.a; p.alpha = a
        val bw = dp(3.2f); val gap = dp(2.6f)
        for (i in 0 until 5) {
            val f = 0.25f + 0.75f * abs(sin(t * (2.6f + i * 1.15f) + i * 1.9f) * cos(t * (1.3f + i * 0.4f)))
            val bh = hMax * f
            c.drawRoundRect(x + i * (bw + gap), cy - bh / 2f, x + i * (bw + gap) + bw, cy + bh / 2f, bw / 2f, bw / 2f, p)
        }
    }

    private fun drawIcon(c: Canvas, n: Notice, cx: Float, cy: Float, half: Float, a: Int) {
        val rr = half * 0.42f
        val box = RectF(cx - half, cy - half, cx + half, cy + half)
        val bmp = n.icon
        if (bmp != null && !n.mono) {
            c.save()
            val cp = Path(); cp.addRoundRect(box, rr, rr, Path.Direction.CW); c.clipPath(cp)
            p.alpha = a; p.colorFilter = null
            c.drawBitmap(bmp, null, box, p)
            c.restore()
        } else {
            p.color = theme.a; p.alpha = a
            c.drawRoundRect(box, rr, rr, p)
            if (bmp != null) {
                val s = half * 1.1f
                p.colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
                c.drawBitmap(bmp, null, RectF(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2), p)
                p.colorFilter = null
            } else {
                tSmall.color = Color.BLACK; tSmall.alpha = a; tSmall.textAlign = Paint.Align.CENTER
                c.drawText(n.title.trim().take(1).uppercase(), cx, cy - (tSmall.ascent() + tSmall.descent()) / 2f, tSmall)
                tSmall.color = Color.WHITE; tSmall.alpha = 255; tSmall.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun drawCompact(c: Canvas, n: Notice) {
        val cy = rect.centerY()
        val col = accentFor(n)
        val t = System.nanoTime() / 1e9f
        when (n.kind) {
            Notice.Kind.MEDIA -> {
                val s = pop(enterT - 0.02f)
                val cx = rect.left + dp(25f)
                // pulsing halo
                ring.strokeWidth = dp(1.6f); ring.color = theme.a
                ring.alpha = al(0.5f * (0.5f + 0.5f * sin(t * 4f)))
                c.drawCircle(cx, cy, dp(14.5f) + dp(1.5f) * sin(t * 4f), ring)
                c.save(); c.scale(s, s, cx, cy)
                drawIcon(c, n, cx, cy, dp(11f), al(pr(0.02f)))
                c.restore()
                drawEq(c, rect.right - dp(42f), cy, dp(17f), al(pr(0.1f)))
            }
            else -> {
                val s = pop(enterT - 0.02f)
                val cx = rect.left + dp(25f)
                if (n.kind == Notice.Kind.CHARGING) {
                    val pulse = 1f + 0.08f * sin(t * 6f)
                    c.save(); c.scale(s * pulse, s * pulse, cx, cy)
                    boltPath(cx, cy, dp(18f))
                    p.color = col; p.alpha = al(pr(0.02f))
                    p.setShadowLayer(dp(7f), 0f, 0f, col)
                    c.drawPath(bolt, p); p.clearShadowLayer()
                    c.restore()
                } else {
                    c.save(); c.scale(s, s, cx, cy)
                    drawRing(c, cx, cy, dp(9f), n.progress * ease(enterT * 1.2f), col, al(pr(0.02f)))
                    c.restore()
                }
                val count = if (n.progress >= 0f) "${(n.progress * 100f * ease(enterT * 1.3f)).toInt()}%" else n.title
                val q = pr(0.1f)
                tSmall.color = col; tSmall.alpha = al(q); tSmall.textAlign = Paint.Align.RIGHT
                c.drawText(count, rect.right - dp(20f) + (1f - q) * dp(10f), cy - (tSmall.ascent() + tSmall.descent()) / 2f, tSmall)
                tSmall.color = Color.WHITE; tSmall.alpha = 255; tSmall.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun drawHello(c: Canvas) {
        val seg = 1.15f
        val idx = ((enterT / seg).toInt()) % hello.size
        val local = ((enterT % seg) / 0.8f).coerceIn(0f, 1f)
        val (word, rtl) = hello[idx]
        val tw = tHello.measureText(word)
        val cx = rect.centerX()
        val x0 = cx - tw / 2f
        if (idx != helloIdx) {
            helloIdx = idx
            helloShader = LinearGradient(x0, 0f, x0 + tw, 0f, theme.a, theme.b, Shader.TileMode.CLAMP)
        }
        tHello.shader = helloShader
        tHello.alpha = if (leaving) ga else 255
        val frac = ease(local)
        c.save()
        if (rtl) c.clipRect(x0 + tw * (1f - frac), rect.top, x0 + tw + dp(4f), rect.bottom)
        else c.clipRect(x0 - dp(4f), rect.top, x0 + tw * frac + dp(4f), rect.bottom)
        c.drawText(word, x0, rect.centerY() - (tHello.ascent() + tHello.descent()) / 2f + dp(2f), tHello)
        c.restore()
    }

    private fun drawExpanded(c: Canvas, n: Notice) {
        val padX = dp(18f)
        val cy = rect.centerY()
        when (n.kind) {
            Notice.Kind.HELLO -> drawHello(c)
            Notice.Kind.INFO -> {
                val q = pr(0.05f); val q2 = pr(0.14f)
                tBig.alpha = al(q)
                c.drawText(n.title, rect.left + padX + dp(4f), cy - (tBig.ascent() + tBig.descent()) / 2f - dp(5f) + (1f - q) * dp(12f), tBig)
                tBody.alpha = al(q2)
                c.drawText(n.text, rect.left + padX + dp(6f), cy + dp(24f) + (1f - q2) * dp(10f), tBody)
                if (n.progress >= 0f) {
                    val s = pop(enterT - 0.1f)
                    val cx = rect.right - padX - dp(22f)
                    c.save(); c.scale(s, s, cx, cy)
                    drawRing(c, cx, cy, dp(19f), n.progress * ease((enterT - 0.1f) * 1.2f), theme.a, al(1f))
                    tSmall.alpha = al(1f); tSmall.textAlign = Paint.Align.CENTER
                    c.drawText("${(n.progress * 100f * ease((enterT - 0.1f) * 1.2f)).toInt()}", cx, cy - (tSmall.ascent() + tSmall.descent()) / 2f, tSmall)
                    tSmall.textAlign = Paint.Align.LEFT; tSmall.alpha = 255
                    c.restore()
                }
            }
            else -> {
                val media = n.kind == Notice.Kind.MEDIA
                val half = if (media) dp(27f) else dp(22f)
                val icx = rect.left + padX + half
                val s = pop(enterT - 0.03f)
                c.save(); c.scale(s, s, icx, cy)
                drawIcon(c, n, icx, cy, half, al(pr(0.02f, 0.2f)))
                c.restore()
                val tx = rect.left + padX + half * 2 + dp(12f)
                val bl = bodyLayout
                val blockH = dp(21f) + (bl?.height ?: 0)
                val top = cy - blockH / 2f
                val q1 = pr(0.10f); val q2 = pr(0.18f)
                tTitle.alpha = al(q1)
                c.drawText(titleLine, tx, top - tTitle.ascent() + (1f - q1) * dp(12f), tTitle)
                if (bl != null) {
                    tBody.alpha = al(q2)
                    c.save(); c.translate(tx, top + dp(21f) + (1f - q2) * dp(12f))
                    c.saveLayerAlpha(0f, 0f, bl.width.toFloat() + 2f, bl.height.toFloat() + 2f, al(q2))
                    bl.draw(c); c.restore(); c.restore()
                }
                if (media) drawEq(c, rect.right - padX - dp(24f), cy, dp(24f), al(pr(0.22f)))
            }
        }
        tTitle.alpha = 255; tBody.alpha = 255; tBig.alpha = 255
    }

    // ---------- touch ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; swiped = false; pressed = true
                ss.target = 0.95f; kick()
                if (state == State.IDLE) postDelayed(longRun, 480L)
            }
            MotionEvent.ACTION_MOVE -> {
                if (state != State.IDLE && !swiped) {
                    val pull = (downY - e.y).coerceIn(0f, dp(46f))
                    sd.x = pull; sd.v = 0f; kick()
                    if (pull > dp(30f)) {
                        swiped = true; ss.target = 1f; sd.target = 0f
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        collapse()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRun)
                ss.target = 1f; sd.target = 0f; kick()
                if (pressed && !swiped) onTap()
                pressed = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longRun)
                ss.target = 1f; sd.target = 0f; pressed = false; kick()
            }
        }
        return true
    }

    private fun onTap() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        val n = notice
        if (state == State.IDLE) {
            infoProvider?.invoke()?.let { show(it) }
        } else if (n != null) {
            try { n.intent?.send() } catch (ex: Exception) { }
            collapse()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(collapseRun); removeCallbacks(idleRun); removeCallbacks(longRun)
        removeCallbacks(frame)
        running = false
        super.onDetachedFromWindow()
    }
}
