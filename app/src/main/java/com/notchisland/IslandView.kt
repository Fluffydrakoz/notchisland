package com.notchisland

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.Calendar
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Living droplet" island.
 *
 * - The body is a liquid TAB fused to the top edge (concave meniscus fillets), not a floating pill.
 * - Springs with overshoot + squash & stretch give it a gooey feel.
 * - Music makes ripples spread from the body; notifications splash.
 * - When idle, a tiny drop buddy sometimes hangs out of the notch and looks around.
 */
class IslandView(
    ctx: Context,
    private val requestWindow: (Int, Int, Boolean) -> Unit
) : View(ctx) {

    enum class Mode { IDLE, PET, WINGS, BANNER, EXPANDED }

    private class Tgt(val w: Float, val h: Float, val r: Float, val f: Float)

    private class Brush {
        var bmp: Bitmap? = null
        var sh: BitmapShader? = null
        fun get(b: Bitmap): BitmapShader {
            val cur = sh
            if (cur != null && b === bmp) return cur
            val n = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            bmp = b
            sh = n
            return n
        }
    }

    private val d = resources.displayMetrics.density
    private val sc = resources.displayMetrics.scaledDensity
    private val main = Handler(Looper.getMainLooper())
    private val rnd = Random()
    private val TWO_PI = 6.2831855f

    private var cfg: Config = Prefs.load(ctx)
    private var mode = Mode.IDLE
    private var winMode = Mode.IDLE
    private var userExpanded = false
    private var bannerTall = false
    private var accent = Color.WHITE
    private var lastNotice: Notice? = null
    private var noticeAccent = Color.WHITE
    private var lastTitle = ""

    // animated values
    private var iw = 0f
    private var ih = 0f
    private var ir = 0f
    private var fl = 0f
    private var petD = 0f
    private var shapeAlpha = 0f
    private var contentAlpha = 0f
    private var sq = 0f
    private var prevIh = 0f
    private var lastFrame = 0L
    private var vinylAngle = 0f

    private var fadeAnim: ValueAnimator? = null
    private var shapeAnim: ValueAnimator? = null

    // pet
    private var petActive = false
    private var petMood = Mood.NORMAL
    private var petStart = 0L
    private var lookX = 0f
    private var lookY = 0f
    private var lookTx = 0f
    private var lookTy = 0f
    private var lookNext = 0L

    // ripples
    private val ripples = LongArray(4)
    private var rippleIdx = 0
    private var lastBeat = 0L

    private fun prop(n: String, g: () -> Float, s: (Float) -> Unit): FloatPropertyCompat<IslandView> =
        object : FloatPropertyCompat<IslandView>(n) {
            override fun getValue(o: IslandView): Float = g()
            override fun setValue(o: IslandView, value: Float) {
                s(value)
                o.invalidate()
            }
        }

    private fun makeSpring(p: FloatPropertyCompat<IslandView>, stiff: Float, damp: Float): SpringAnimation =
        SpringAnimation(this, p).setSpring(SpringForce().setStiffness(stiff).setDampingRatio(damp))

    private val sW = makeSpring(prop("w", { iw }, { iw = it }), 330f, 0.58f)
    private val sH = makeSpring(prop("h", { ih }, { ih = it }), 290f, 0.52f)
    private val sR = makeSpring(prop("r", { ir }, { ir = it }), 380f, 0.75f)
    private val sF = makeSpring(prop("f", { fl }, { fl = it }), 260f, 0.45f)
    private val sP = makeSpring(prop("pd", { petD }, { petD = it }), 230f, 0.40f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val rip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val barP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val eyeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 15f * sc
    }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * sc
    }
    private val bigP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 42f * sc
        textAlign = Paint.Align.CENTER
    }
    private val subCenterP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * sc
        textAlign = Paint.Align.CENTER
    }
    private val btnTextP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 13f * sc
        textAlign = Paint.Align.CENTER
    }
    private val zP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textSize = 12f * sc
    }

    private val bodyPath = Path()
    private val tmpPath = Path()
    private val tmpSeg = Path()
    private val dropPath = Path()
    private val triPath = Path()
    private val tmpR = RectF()
    private val btnPrev = RectF()
    private val btnPlay = RectF()
    private val btnNext = RectF()
    private val act0 = RectF()
    private val act1 = RectF()
    private var barL = 0f
    private var barR = 0f
    private var barY = 0f

    private val artBrush = Brush()
    private val iconBrush = Brush()
    private val bmpM = Matrix()

    private var sweep: SweepGradient? = null
    private var sweepKey = 0
    private val sweepM = Matrix()

    private val hubListener: () -> Unit = {
        refresh()
        invalidate()
    }
    private val refreshRunnable = Runnable { refresh(); invalidate() }
    private val shrinkRunnable = Runnable {
        winMode = mode
        pushWindow()
        if (mode == Mode.IDLE) fadeShapeOut()
    }
    private val petRetract = Runnable {
        sP.animateToFinalPosition(0f)
        main.postDelayed(petEnd, 750)
    }
    private val petEnd = Runnable {
        petActive = false
        refresh()
        invalidate()
    }
    private val petTimer = object : Runnable {
        override fun run() {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (cfg.pet && cfg.enabled && mode == Mode.IDLE && !petActive && pm.isInteractive) {
                    startPeek(autoMood())
                    refresh()
                    invalidate()
                }
            } catch (e: Exception) {
            }
            main.postDelayed(this, 28000L + rnd.nextInt(26000))
        }
    }

    init {
        val t = target(Mode.IDLE)
        iw = t.w
        ih = t.h
        ir = t.r
        fl = t.f
        prevIh = ih
    }

    // ------------------------------------------------------------------ geometry

    private fun screenW(): Float = resources.displayMetrics.widthPixels.toFloat()

    private fun petRA() = min(cfg.w * d / 2f, cfg.h * d * 0.9f)
    private fun petRd() = max(13f * d, cfg.w * d * 0.36f)
    private fun petTargetD() = petRA() + petRd() * 0.95f

    private fun target(m: Mode): Tgt {
        val nw = cfg.w * d
        val nh = cfg.h * d
        val sw = screenW()
        return when (m) {
            Mode.IDLE, Mode.PET -> Tgt(nw, nh, min(cfg.r * d, nh), 0f)
            Mode.WINGS -> {
                val wing = nh * 1.2f
                Tgt(nw + 2f * wing, nh + 2f * d, nh * 0.85f, 7f * d)
            }
            Mode.BANNER -> Tgt(
                max(nw + 60f * d, min(sw - 24f * d, 344f * d)),
                nh + (if (bannerTall) 112f else 66f) * d, 30f * d, 16f * d
            )
            Mode.EXPANDED -> Tgt(
                max(nw + 60f * d, min(sw - 24f * d, 364f * d)),
                nh + 170f * d, 36f * d, 20f * d
            )
        }
    }

    private fun windowSizeFor(m: Mode): Pair<Int, Int> {
        val t = target(m)
        var w = t.w
        var h = t.h
        if (m == Mode.PET) {
            w = max(w, 3.4f * petRd())
            h += 2.8f * petRd()
        }
        val pad = 14f * d
        return Pair((w + 2f * pad + 2f * t.f).toInt(), (h + pad).toInt())
    }

    fun windowSize(): Pair<Int, Int> = windowSizeFor(winMode)

    private fun pushWindow() {
        val s = windowSizeFor(winMode)
        requestWindow(s.first, s.second, winMode != Mode.IDLE && winMode != Mode.PET)
    }

    private fun snapSprings(t: Tgt) {
        sW.cancel(); sH.cancel(); sR.cancel(); sF.cancel()
        iw = t.w
        ih = t.h
        ir = t.r
        fl = t.f
        prevIh = ih
    }

    fun applyConfig(n: Config) {
        cfg = n
        sweep = null
        snapSprings(target(mode))
        pushWindow()
        refresh()
        invalidate()
    }

    // ------------------------------------------------------------------ pet logic

    private fun autoMood(): Int {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            Hub.battery in 1..15 && !Hub.charging -> Mood.SAD
            hour in 0..5 -> Mood.SLEEPY
            Hub.charging -> Mood.HAPPY
            else -> Mood.NORMAL
        }
    }

    private fun startPeek(mood: Int) {
        if (!cfg.pet || !cfg.enabled || petActive) return
        if (mode != Mode.IDLE) return
        petActive = true
        petMood = mood
        petStart = SystemClock.elapsedRealtime()
        lookNext = 0L
        main.removeCallbacks(petRetract)
        main.removeCallbacks(petEnd)
        main.postDelayed(petRetract, if (mood == Mood.DIZZY) 3800L else 3300L)
    }

    // ------------------------------------------------------------------ state machine

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Hub.addListener(hubListener)
        main.postDelayed(petTimer, 9000)
        refresh()
    }

    override fun onDetachedFromWindow() {
        Hub.removeListener(hubListener)
        main.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun addRipple(now: Long) {
        ripples[rippleIdx] = now
        rippleIdx = (rippleIdx + 1) % ripples.size
    }

    private fun refresh() {
        val req = Hub.petRequest
        if (req != null) {
            Hub.petRequest = null
            startPeek(req)
        }
        val n = Hub.notice
        val now = SystemClock.elapsedRealtime()
        if (n !== lastNotice) {
            lastNotice = n
            if (n != null) {
                noticeAccent = if (n.pkg == "charging") Color.rgb(60, 220, 120) else Hub.accentFrom(n.icon)
                addRipple(now)
                main.postDelayed({ addRipple(SystemClock.elapsedRealtime()) }, 170)
                Hub.pulse(noticeAccent)
            }
        }
        val mediaActive = Hub.hasMedia && (Hub.playing || now - Hub.lastPlaying < 20000)
        accent = if (n != null) noticeAccent else Hub.accent

        if (Hub.hasMedia && Hub.title != lastTitle) {
            if (lastTitle.isNotEmpty()) {
                addRipple(now)
                Hub.pulse(accent)
            }
            lastTitle = Hub.title
        }

        main.removeCallbacks(refreshRunnable)
        if (Hub.hasMedia && !Hub.playing) main.postDelayed(refreshRunnable, 20500)

        val wantTall = n != null && n.actions.isNotEmpty()
        val m = when {
            !cfg.enabled -> Mode.IDLE
            n != null -> Mode.BANNER
            userExpanded -> Mode.EXPANDED
            mediaActive -> Mode.WINGS
            petActive -> Mode.PET
            else -> Mode.IDLE
        }
        if (m == Mode.BANNER) {
            if (mode == Mode.BANNER && wantTall != bannerTall) {
                bannerTall = wantTall
                pushWindow()
                animateTo(target(Mode.BANNER))
            } else if (mode != Mode.BANNER) {
                bannerTall = wantTall
            }
        }
        goTo(m)
    }

    private fun animateTo(t: Tgt) {
        sW.animateToFinalPosition(t.w)
        sH.animateToFinalPosition(t.h)
        sR.animateToFinalPosition(t.r)
        sF.animateToFinalPosition(t.f)
    }

    private fun goTo(m: Mode) {
        if (m == mode) return
        val old = mode
        mode = m
        main.removeCallbacks(shrinkRunnable)
        if (old == Mode.PET) {
            petActive = false
            main.removeCallbacks(petRetract)
            main.removeCallbacks(petEnd)
            sP.cancel()
            petD = 0f
        }
        if (m.ordinal > winMode.ordinal) {
            winMode = m
            pushWindow() // enlarge the window BEFORE animating
        }
        if (m == Mode.PET) {
            snapSprings(target(Mode.IDLE))
            fadeAnim?.cancel()
            contentAlpha = 0f
            sP.animateToFinalPosition(petTargetD())
        } else {
            if (old == Mode.PET) snapSprings(target(Mode.IDLE))
            if (m != Mode.IDLE) {
                shapeAnim?.cancel()
                shapeAlpha = 1f
                contentAlpha = 0f
                fadeAnim?.cancel()
                fadeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 240
                    startDelay = 110
                    addUpdateListener {
                        contentAlpha = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                fadeAnim?.cancel()
                contentAlpha = 0f
            }
            animateTo(target(m))
        }
        if (m.ordinal < winMode.ordinal) main.postDelayed(shrinkRunnable, 700)
        invalidate()
    }

    private fun fadeShapeOut() {
        shapeAnim?.cancel()
        shapeAnim = ValueAnimator.ofFloat(shapeAlpha, 0f).apply {
            duration = 160
            addUpdateListener {
                shapeAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(c: Canvas) {
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastFrame == 0L) 16L else min(now - lastFrame, 50L)
        lastFrame = now
        if (Hub.playing) vinylAngle = (vinylAngle + dt * 0.06f) % 360f

        val cx = width / 2f
        val nw = cfg.w * d
        val nh = cfg.h * d

        val dh = ih - prevIh
        prevIh = ih
        sq += ((dh / (5f * d)).coerceIn(-1f, 1f) - sq) * 0.25f

        if (mode == Mode.PET) {
            drawPet(c, cx, nw, nh, now)
        } else if (shapeAlpha > 0.01f && ih > 1f) {
            drawBody(c, cx, nw, nh, now)
        }

        if (mode == Mode.IDLE && shapeAlpha < 0.5f) {
            if (Hub.charging) drawRing(c, cx, nw, nh)
            if (cfg.guide) drawGuide(c, cx, nw, nh)
        }

        if (mode != Mode.IDLE || shapeAlpha > 0.01f) postInvalidateOnAnimation()
    }

    /** Liquid tab: concave meniscus fillets at the top edge, rounded bottom. */
    private fun buildBody(path: Path, cx: Float, w: Float, h: Float, r: Float, f: Float) {
        val x0 = cx - w / 2f
        val x1 = cx + w / 2f
        val rr = max(0f, min(r, min(w / 2f, h)))
        val ff = max(0f, min(f, h - rr))
        path.reset()
        path.moveTo(x0 - ff, 0f)
        path.quadTo(x0, 0f, x0, ff)
        path.lineTo(x0, h - rr)
        if (rr > 0.5f) {
            tmpR.set(x0, h - 2f * rr, x0 + 2f * rr, h)
            path.arcTo(tmpR, 180f, -90f)
        }
        path.lineTo(x1 - rr, h)
        if (rr > 0.5f) {
            tmpR.set(x1 - 2f * rr, h - 2f * rr, x1, h)
            path.arcTo(tmpR, 90f, -90f)
        }
        path.lineTo(x1, ff)
        path.quadTo(x1, 0f, x1 + ff, 0f)
    }

    private fun auroraColors(a: Int): IntArray {
        val hsv = FloatArray(3)
        Color.colorToHSV(a, hsv)
        val s = max(hsv[1], 0.55f)
        val c0 = Color.HSVToColor(floatArrayOf((hsv[0] + 360f) % 360f, s, 1f))
        val c1 = Color.HSVToColor(floatArrayOf((hsv[0] + 55f) % 360f, s, 1f))
        val c2 = Color.HSVToColor(floatArrayOf((hsv[0] + 110f) % 360f, s, 1f))
        return intArrayOf(c0, c1, c2, c1, c0)
    }

    private fun ensureSweep(): SweepGradient {
        val key = cfg.theme * 31 + accent
        val cur = sweep
        if (cur != null && key == sweepKey) return cur
        val colors = if (cfg.theme == Theme.NEON)
            intArrayOf(0xFFFF2D95.toInt(), 0xFF2DE2FF.toInt(), 0xFF8A2DFF.toInt(), 0xFFFF2D95.toInt())
        else auroraColors(accent)
        val s = SweepGradient(0f, 0f, colors, null)
        sweep = s
        sweepKey = key
        return s
    }

    private fun drawBody(c: Canvas, cx: Float, nw: Float, nh: Float, now: Long) {
        buildBody(bodyPath, cx, iw, ih, ir, fl)
        val fancy = cfg.theme == Theme.NEON || cfg.theme == Theme.AURORA
        var sg: SweepGradient? = null
        if (fancy) {
            sg = ensureSweep()
            val ang = (now % 5200L) / 5200f * 360f
            sweepM.setRotate(ang)
            sweepM.postTranslate(cx, ih / 2f)
            sg.setLocalMatrix(sweepM)
        }

        // music beat -> ripple
        if (Hub.playing && (mode == Mode.WINGS || mode == Mode.EXPANDED)) {
            val bpm = 100 + (abs(Hub.title.hashCode()) % 32)
            if (now - lastBeat > 60000L / bpm) {
                lastBeat = now
                addRipple(now)
            }
        }

        c.save()
        c.scale(1f - 0.07f * sq, 1f + 0.035f * sq, cx, 0f)

        // ripples (water rings)
        for (i in ripples.indices) {
            val s = ripples[i]
            if (s == 0L) continue
            val t = (now - s) / 1100f
            if (t >= 1f) {
                ripples[i] = 0L
                continue
            }
            rip.shader = null
            rip.color = if (cfg.theme == Theme.INK) Color.WHITE else accent
            rip.strokeWidth = (2f + t * 22f) * d
            rip.alpha = ((1f - t) * (1f - t) * 80f).toInt()
            c.drawPath(bodyPath, rip)
        }

        // glow aura
        if (cfg.glow && cfg.theme != Theme.INK) {
            val pulse = 0.5f + 0.5f * sin(now / 420f)
            glow.shader = sg
            glow.color = accent
            for (i in 1..6) {
                glow.strokeWidth = i * 2.2f * d
                glow.alpha = ((38f + 34f * pulse) / i).toInt().coerceIn(0, 255)
                c.drawPath(bodyPath, glow)
            }
        }

        fill.alpha = (shapeAlpha * 255).toInt()
        c.drawPath(bodyPath, fill)

        // rim light: hides the seam between the real notch and LCD black
        when (cfg.theme) {
            Theme.NEON, Theme.AURORA -> {
                rim.shader = sg
                rim.strokeWidth = 2f * d
                rim.alpha = 255
            }
            Theme.INK -> {
                rim.shader = null
                rim.color = Color.WHITE
                rim.alpha = 40
                rim.strokeWidth = 1f * d
            }
            else -> {
                rim.shader = null
                rim.color = accent
                rim.alpha = 120
                rim.strokeWidth = 1.2f * d
            }
        }
        c.drawPath(bodyPath, rim)
        c.restore()

        val ca = (contentAlpha * 255).toInt()
        if (ca > 4) {
            when (mode) {
                Mode.WINGS -> drawWings(c, cx, nw, nh, ca, now)
                Mode.BANNER -> drawBanner(c, cx, nh, ca, now)
                Mode.EXPANDED -> drawExpanded(c, cx, nh, ca, now)
                else -> {}
            }
        }
    }

    // ------------------------------------------------------------------ the drop buddy

    private fun drawBridge(
        c: Canvas, x1: Float, y1: Float, r1: Float, x2: Float, y2: Float, r2: Float, k: Float, paint: Paint
    ) {
        if (k <= 0.02f) return
        val dx = x2 - x1
        val dy = y2 - y1
        val dist = sqrt(dx * dx + dy * dy)
        if (dist < 1f) return
        val ux = dx / dist
        val uy = dy / dist
        val nx = -uy
        val ny = ux
        val th = 0.9f
        val cs = cos(th)
        val sn = sin(th)
        val neck = min(r1, r2) * k
        val mx = (x1 + x2) / 2f
        val my = (y1 + y2) / 2f

        val ap1x = x1 + r1 * (cs * ux + sn * nx)
        val ap1y = y1 + r1 * (cs * uy + sn * ny)
        val ap2x = x2 + r2 * (-cs * ux + sn * nx)
        val ap2y = y2 + r2 * (-cs * uy + sn * ny)
        val am_x = mx + neck * nx
        val am_y = my + neck * ny
        val acx = 2f * am_x - 0.5f * (ap1x + ap2x)
        val acy = 2f * am_y - 0.5f * (ap1y + ap2y)

        val bp1x = x1 + r1 * (cs * ux - sn * nx)
        val bp1y = y1 + r1 * (cs * uy - sn * ny)
        val bp2x = x2 + r2 * (-cs * ux - sn * nx)
        val bp2y = y2 + r2 * (-cs * uy - sn * ny)
        val bm_x = mx - neck * nx
        val bm_y = my - neck * ny
        val bcx = 2f * bm_x - 0.5f * (bp1x + bp2x)
        val bcy = 2f * bm_y - 0.5f * (bp1y + bp2y)

        tmpPath.reset()
        tmpPath.moveTo(ap1x, ap1y)
        tmpPath.quadTo(acx, acy, ap2x, ap2y)
        tmpPath.lineTo(bp2x, bp2y)
        tmpPath.quadTo(bcx, bcy, bp1x, bp1y)
        tmpPath.close()
        c.drawPath(tmpPath, paint)
    }

    private fun drawEye(c: Canvas, x: Float, y: Float, er: Float, open: Float, lx: Float, ly: Float) {
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.alpha = 255
        val h = max(er * open, er * 0.12f)
        tmpR.set(x - er, y - h, x + er, y + h)
        c.drawOval(tmpR, p)
        if (open > 0.35f) {
            p.color = Color.BLACK
            val px = x + lx * er * 0.45f
            val py = y + ly * h * 0.5f
            c.drawCircle(px, py, er * 0.52f, p)
        }
    }

    private fun drawPet(c: Canvas, cx: Float, nw: Float, nh: Float, now: Long) {
        if (petD < 0.5f) return
        val rA = petRA()
        val cyA = nh - rA
        val rd = petRd()
        val tgt = petTargetD()
        val g = (petD / tgt).coerceIn(0f, 1.3f)
        val rdE = rd * (g * 1.35f).coerceIn(0.01f, 1f)
        val cyD = cyA + petD
        val sum = rA + rdE
        val k = ((1.35f - petD / sum) * 1.6f).coerceIn(0f, 0.9f)

        fill.alpha = 255
        c.drawCircle(cx, cyA, rA + 0.6f * d, fill)
        c.drawCircle(cx, cyD, rdE, fill)
        drawBridge(c, cx, cyA, rA, cx, cyD, rdE, k, fill)
        if (rdE < rd * 0.7f) return

        // glass shine
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.alpha = 36
        c.drawCircle(cx - rd * 0.42f, cyD - rd * 0.46f, rd * 0.15f, p)

        val t = now - petStart
        val er = rd * 0.26f
        val ex = rd * 0.40f
        val ey = cyD - rd * 0.02f

        if (now > lookNext) {
            lookTx = rnd.nextFloat() * 2f - 1f
            lookTy = (rnd.nextFloat() * 2f - 1f) * 0.5f
            lookNext = now + 600L + rnd.nextInt(900)
        }
        lookX += (lookTx - lookX) * 0.12f
        lookY += (lookTy - lookY) * 0.12f
        val ph = t % 2300L
        val blink = if (ph < 160L) abs(ph - 80L) / 80f else 1f

        for (side in intArrayOf(-1, 1)) {
            val x = cx + side * ex
            when (petMood) {
                Mood.HAPPY -> {
                    eyeStroke.strokeWidth = 1.9f * d
                    tmpR.set(x - er, ey - er * 0.7f, x + er, ey + er * 0.9f)
                    c.drawArc(tmpR, 200f, 140f, false, eyeStroke)
                }
                Mood.SLEEPY -> drawEye(c, x, ey, er, 0.26f + 0.07f * sin(t / 700f), 0f, 0.4f)
                Mood.DIZZY -> {
                    p.color = Color.WHITE
                    p.alpha = 255
                    c.drawCircle(x, ey, er, p)
                    val ang = t / 110f + side * 1.6f
                    p.color = Color.BLACK
                    c.drawCircle(x + cos(ang) * er * 0.5f, ey + sin(ang) * er * 0.5f, er * 0.45f, p)
                }
                Mood.SAD -> drawEye(c, x, ey, er, 0.78f * blink, lookX * 0.3f, 0.9f)
                else -> drawEye(c, x, ey, er, blink, lookX, lookY)
            }
        }

        if (petMood == Mood.SAD) {
            val tt = (t % 1400L) / 1400f
            p.color = Color.rgb(110, 190, 255)
            p.alpha = ((1f - tt) * 255f).toInt()
            c.drawCircle(cx + ex + er * 0.6f, ey + er + tt * rd * 0.8f, er * 0.28f, p)
        }
        if (petMood == Mood.SLEEPY) {
            val tt = (t % 2200L) / 2200f
            zP.alpha = ((1f - tt) * 220f).toInt()
            c.drawText("z", cx + rd * 1.05f, cyD - rd * 0.2f - tt * rd * 0.9f, zP)
        }
    }

    // ------------------------------------------------------------------ idle extras

    private fun roundedOpenPath(left: Float, right: Float, bottom: Float, radius: Float): Path {
        val rr = max(1f, min(min(radius, (right - left) / 2f), bottom))
        tmpPath.reset()
        tmpPath.moveTo(left, 0f)
        tmpPath.lineTo(left, bottom - rr)
        tmpR.set(left, bottom - 2f * rr, left + 2f * rr, bottom)
        tmpPath.arcTo(tmpR, 180f, -90f)
        tmpPath.lineTo(right - rr, bottom)
        tmpR.set(right - 2f * rr, bottom - 2f * rr, right, bottom)
        tmpPath.arcTo(tmpR, 90f, -90f)
        tmpPath.lineTo(right, 0f)
        return tmpPath
    }

    private fun drawRing(c: Canvas, cx: Float, nw: Float, nh: Float) {
        val gap = 3f * d
        val path = roundedOpenPath(cx - nw / 2f - gap, cx + nw / 2f + gap, nh + gap, cfg.r * d + gap)
        ringP.shader = null
        ringP.strokeWidth = 2.2f * d
        ringP.color = Color.WHITE
        ringP.alpha = 45
        c.drawPath(path, ringP)
        val pm = PathMeasure(path, false)
        tmpSeg.reset()
        pm.getSegment(0f, pm.length * (Hub.battery / 100f).coerceIn(0.02f, 1f), tmpSeg, true)
        ringP.color = if (Hub.battery <= 15) Color.rgb(255, 80, 80) else Color.rgb(60, 220, 120)
        ringP.alpha = 255
        c.drawPath(tmpSeg, ringP)
    }

    private fun drawGuide(c: Canvas, cx: Float, nw: Float, nh: Float) {
        val r = min(cfg.r * d, nh)
        ringP.shader = null
        ringP.strokeWidth = 1.5f * d
        ringP.color = Color.rgb(255, 40, 80)
        ringP.alpha = 255
        tmpR.set(cx - nw / 2f, -r, cx + nw / 2f, nh)
        c.drawRoundRect(tmpR, r, r, ringP)
    }

    // ------------------------------------------------------------------ content

    private fun drawWings(c: Canvas, cx: Float, nw: Float, nh: Float, ca: Int, now: Long) {
        val wing = (iw - nw) / 2f
        val cy = nh / 2f
        val half = nh * 0.31f
        drawVinyl(c, Hub.art, cx - iw / 2f + wing / 2f, cy, half, ca)

        val bars = 4
        val bw = 2.4f * d
        val gap = 2.2f * d
        val total = bars * bw + (bars - 1) * gap
        val sx = cx + iw / 2f - wing / 2f - total / 2f
        p.style = Paint.Style.FILL
        p.color = accent
        p.alpha = ca
        for (i in 0 until bars) {
            val phase = now / (140f + i * 35f) + i * 1.7f
            val f = if (Hub.playing) 0.3f + 0.7f * abs(sin(phase)) else 0.18f
            val bh = nh * 0.5f * f
            val x = sx + i * (bw + gap)
            tmpR.set(x, cy - bh / 2f, x + bw, cy + bh / 2f)
            c.drawRoundRect(tmpR, bw / 2f, bw / 2f, p)
        }
    }

    private fun isGood(s: String): Boolean {
        val l = s.lowercase()
        return l.contains("answer") || l.contains("accept") || l.contains("reply")
    }

    private fun isBad(s: String): Boolean {
        val l = s.lowercase()
        return l.contains("decline") || l.contains("reject") || l.contains("hang") ||
            l.contains("end") || l.contains("dismiss")
    }

    private fun drawBanner(c: Canvas, cx: Float, nh: Float, ca: Int, now: Long) {
        val n = Hub.notice ?: return
        val size = 38f * d
        val l = cx - iw / 2f + 18f * d
        val rgt = cx + iw / 2f - 18f * d
        val iy = nh + 12f * d
        val icx = l + size / 2f
        val icy = iy + size / 2f
        if (n.pkg == "charging") {
            drawBatteryDrop(c, icx, icy, size * 1.15f, now, ca)
        } else {
            drawRoundBitmap(c, n.icon, iconBrush, icx, icy, size / 2f, size / 2f, ca, accent)
            ringP.shader = null
            ringP.color = accent
            ringP.alpha = (ca * 0.8f).toInt()
            ringP.strokeWidth = 1.6f * d
            c.drawCircle(icx, icy, size / 2f + 3f * d, ringP)
        }
        val tx = l + size + 14f * d
        val avail = rgt - tx
        titleP.alpha = ca
        subP.alpha = (ca * 0.62f).toInt()
        c.drawText(TextUtils.ellipsize(n.title, titleP, avail, TextUtils.TruncateAt.END).toString(), tx, iy + 15f * d, titleP)
        c.drawText(TextUtils.ellipsize(n.text.replace('\n', ' '), subP, avail, TextUtils.TruncateAt.END).toString(), tx, iy + 34f * d, subP)

        // call buttons
        act0.setEmpty()
        act1.setEmpty()
        if (bannerTall && n.actions.isNotEmpty()) {
            val top = nh + 66f * d
            val bh = 32f * d
            val count = min(2, n.actions.size)
            val gapB = 10f * d
            val bw = (rgt - l - gapB * (count - 1)) / count
            for (i in 0 until count) {
                val a = n.actions[i]
                val left = l + i * (bw + gapB)
                val rect = if (i == 0) act0 else act1
                rect.set(left, top, left + bw, top + bh)
                p.style = Paint.Style.FILL
                p.color = if (isGood(a.label)) Color.rgb(48, 190, 100)
                else if (isBad(a.label)) Color.rgb(230, 70, 70) else Color.rgb(70, 70, 80)
                p.alpha = ca
                c.drawRoundRect(rect, bh / 2f, bh / 2f, p)
                btnTextP.alpha = ca
                c.drawText(
                    TextUtils.ellipsize(a.label, btnTextP, bw - 12f * d, TextUtils.TruncateAt.END).toString(),
                    rect.centerX(), rect.centerY() + 4.5f * d, btnTextP
                )
            }
        }

        // timeout line: shrinks while the banner is alive
        val total = (Hub.noticeEnd - Hub.noticeStart).coerceAtLeast(1L)
        val frac = ((Hub.noticeEnd - now).toFloat() / total).coerceIn(0f, 1f)
        val ly = ih - 7f * d
        val lx0 = cx - iw / 2f + 30f * d
        val lx1 = cx + iw / 2f - 30f * d
        barP.shader = null
        barP.strokeWidth = 2f * d
        barP.color = accent
        barP.alpha = (ca * 0.85f).toInt()
        c.drawLine(lx0, ly, lx0 + (lx1 - lx0) * frac, ly, barP)
    }

    private fun drawExpanded(c: Canvas, cx: Float, nh: Float, ca: Int, now: Long) {
        val l = cx - iw / 2f + 20f * d
        val rgt = cx + iw / 2f - 20f * d
        val y0 = nh + 12f * d

        if (!Hub.hasMedia) {
            bigP.alpha = ca
            subCenterP.alpha = (ca * 0.65f).toInt()
            val time = DateFormat.format("HH:mm", System.currentTimeMillis()).toString()
            c.drawText(time, cx, y0 + 62f * d, bigP)
            val bat = "Battery ${Hub.battery}%" + if (Hub.charging) "  -  charging" else ""
            c.drawText(bat, cx, y0 + 94f * d, subCenterP)
            btnPrev.setEmpty(); btnPlay.setEmpty(); btnNext.setEmpty()
            barL = 0f; barR = 0f
            return
        }

        val rad = 32f * d
        drawVinyl(c, Hub.art, l + rad, y0 + rad, rad, ca)
        val tx = l + rad * 2f + 14f * d
        val avail = rgt - tx
        titleP.alpha = ca
        subP.alpha = (ca * 0.62f).toInt()
        c.drawText(TextUtils.ellipsize(Hub.title, titleP, avail, TextUtils.TruncateAt.END).toString(), tx, y0 + 28f * d, titleP)
        c.drawText(TextUtils.ellipsize(Hub.artist, subP, avail, TextUtils.TruncateAt.END).toString(), tx, y0 + 50f * d, subP)

        // wavy progress
        val py = y0 + 92f * d
        barL = l
        barR = rgt
        barY = py
        var frac = 0f
        if (Hub.durationMs > 0) {
            val pos = if (Hub.playing)
                Hub.posMs + ((now - Hub.posTime) * Hub.speed).toLong() else Hub.posMs
            frac = (pos.toFloat() / Hub.durationMs).coerceIn(0f, 1f)
        }
        drawWaveBar(c, l, rgt, py, frac, ca, now)

        // controls
        val by = y0 + 124f * d
        val hit = 28f * d
        btnPrev.set(cx - 72f * d - hit, by - hit, cx - 72f * d + hit, by + hit)
        btnPlay.set(cx - hit, by - hit, cx + hit, by + hit)
        btnNext.set(cx + 72f * d - hit, by - hit, cx + 72f * d + hit, by + hit)

        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.alpha = ca
        drawNext(c, cx - 72f * d, by, 16f * d, true)
        drawNext(c, cx + 72f * d, by, 16f * d, false)
        p.color = accent
        p.alpha = ca
        c.drawCircle(cx, by, 22f * d, p)
        p.color = Color.BLACK
        p.alpha = ca
        if (Hub.playing) drawPause(c, cx, by, 17f * d) else drawPlay(c, cx, by, 17f * d)
    }

    private fun drawWaveBar(c: Canvas, l: Float, r: Float, y: Float, frac: Float, ca: Int, now: Long) {
        val xe = l + (r - l) * frac
        val amp = if (Hub.playing) 2.4f * d else 0.6f * d
        val lambda = 20f * d
        val phase = now / 260f
        barP.shader = null
        barP.strokeWidth = 3.2f * d

        // unplayed part: straight, dim
        barP.color = Color.WHITE
        barP.alpha = (ca * 0.25f).toInt()
        c.drawLine(xe, y, r, y, barP)

        // played part: wave
        if (xe > l + 1f) {
            tmpPath.reset()
            var x = l
            tmpPath.moveTo(x, y + amp * sin((x - l) / lambda * TWO_PI - phase))
            while (x < xe) {
                x = min(x + 3f * d, xe)
                tmpPath.lineTo(x, y + amp * sin((x - l) / lambda * TWO_PI - phase))
            }
            barP.color = accent
            barP.alpha = ca
            c.drawPath(tmpPath, barP)
        }
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.alpha = ca
        c.drawCircle(xe, y + amp * sin((xe - l) / lambda * TWO_PI - phase), 5f * d, p)
    }

    private fun drawRoundBitmap(
        c: Canvas, b: Bitmap?, brush: Brush, cx: Float, cy: Float, half: Float, radius: Float, alpha: Int, fallback: Int
    ) {
        tmpR.set(cx - half, cy - half, cx + half, cy + half)
        if (b == null || b.width < 1 || b.height < 1) {
            p.style = Paint.Style.FILL
            p.color = fallback
            p.alpha = (alpha * 0.9f).toInt()
            c.drawRoundRect(tmpR, radius, radius, p)
            return
        }
        val sh = brush.get(b)
        val s = (half * 2f) / min(b.width, b.height).toFloat()
        bmpM.setScale(s, s)
        bmpM.postTranslate(tmpR.left, tmpR.top)
        sh.setLocalMatrix(bmpM)
        bmpPaint.shader = sh
        bmpPaint.alpha = alpha
        c.drawRoundRect(tmpR, radius, radius, bmpPaint)
    }

    /** Album art as a spinning record. */
    private fun drawVinyl(c: Canvas, b: Bitmap?, cx: Float, cy: Float, rad: Float, alpha: Int) {
        if (b == null || b.width < 1 || b.height < 1) {
            p.style = Paint.Style.FILL
            p.color = accent
            p.alpha = (alpha * 0.9f).toInt()
            c.drawCircle(cx, cy, rad, p)
        } else {
            val sh = artBrush.get(b)
            val s = (rad * 2f) / min(b.width, b.height).toFloat()
            bmpM.setScale(s, s)
            bmpM.postTranslate(cx - rad, cy - rad)
            bmpM.postRotate(vinylAngle, cx, cy)
            sh.setLocalMatrix(bmpM)
            bmpPaint.shader = sh
            bmpPaint.alpha = alpha
            c.drawCircle(cx, cy, rad, bmpPaint)
        }
        // centre hole + groove ring
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        p.alpha = alpha
        c.drawCircle(cx, cy, rad * 0.17f, p)
        ringP.shader = null
        ringP.color = Color.WHITE
        ringP.alpha = (alpha * 0.25f).toInt()
        ringP.strokeWidth = 1f * d
        c.drawCircle(cx, cy, rad * 0.97f, ringP)
    }

    /** Battery shown as a water drop that fills up with a moving wave. */
    private fun drawBatteryDrop(c: Canvas, cx: Float, cy: Float, s: Float, now: Long, ca: Int) {
        val rr = s * 0.36f
        val ccy = cy + s * 0.12f
        dropPath.reset()
        dropPath.addCircle(cx, ccy, rr, Path.Direction.CW)
        triPath.reset()
        triPath.moveTo(cx, cy - s * 0.5f)
        triPath.lineTo(cx - rr * 0.94f, ccy - rr * 0.34f)
        triPath.lineTo(cx + rr * 0.94f, ccy - rr * 0.34f)
        triPath.close()
        dropPath.op(triPath, Path.Op.UNION)

        val top = cy - s * 0.5f
        val bottom = ccy + rr
        val pct = (Hub.battery / 100f).coerceIn(0.08f, 1f)
        val level = bottom - (bottom - top) * pct

        c.save()
        c.clipPath(dropPath)
        tmpPath.reset()
        val x0 = cx - rr * 1.3f
        val x1 = cx + rr * 1.3f
        tmpPath.moveTo(x0, bottom + 2f)
        var x = x0
        while (x <= x1) {
            tmpPath.lineTo(x, level + sin(x * 0.35f + now / 220f) * s * 0.035f)
            x += max(1f, s / 12f)
        }
        tmpPath.lineTo(x1, bottom + 2f)
        tmpPath.close()
        p.style = Paint.Style.FILL
        p.color = Color.rgb(60, 220, 120)
        p.alpha = ca
        c.drawPath(tmpPath, p)
        c.restore()

        ringP.shader = null
        ringP.color = Color.WHITE
        ringP.alpha = (ca * 0.8f).toInt()
        ringP.strokeWidth = 1.6f * d
        c.drawPath(dropPath, ringP)
    }

    private fun drawPlay(c: Canvas, cx: Float, cy: Float, s: Float) {
        tmpPath.reset()
        tmpPath.moveTo(cx - s * 0.35f, cy - s * 0.5f)
        tmpPath.lineTo(cx - s * 0.35f, cy + s * 0.5f)
        tmpPath.lineTo(cx + s * 0.55f, cy)
        tmpPath.close()
        c.drawPath(tmpPath, p)
    }

    private fun drawPause(c: Canvas, cx: Float, cy: Float, s: Float) {
        val w = s * 0.28f
        tmpR.set(cx - s * 0.42f, cy - s * 0.5f, cx - s * 0.42f + w, cy + s * 0.5f)
        c.drawRoundRect(tmpR, w / 3f, w / 3f, p)
        tmpR.set(cx + s * 0.42f - w, cy - s * 0.5f, cx + s * 0.42f, cy + s * 0.5f)
        c.drawRoundRect(tmpR, w / 3f, w / 3f, p)
    }

    private fun drawNext(c: Canvas, cx: Float, cy: Float, s: Float, mirror: Boolean) {
        c.save()
        if (mirror) c.scale(-1f, 1f, cx, cy)
        tmpPath.reset()
        tmpPath.moveTo(cx - s * 0.5f, cy - s * 0.45f)
        tmpPath.lineTo(cx - s * 0.5f, cy + s * 0.45f)
        tmpPath.lineTo(cx + s * 0.25f, cy)
        tmpPath.close()
        c.drawPath(tmpPath, p)
        tmpR.set(cx + s * 0.32f, cy - s * 0.45f, cx + s * 0.52f, cy + s * 0.45f)
        c.drawRoundRect(tmpR, s * 0.06f, s * 0.06f, p)
        c.restore()
    }

    // ------------------------------------------------------------------ touch

    private var downX = 0f
    private var downY = 0f

    private fun insideIsland(x: Float, y: Float): Boolean {
        val cx = width / 2f
        val slack = 8f * d
        return x >= cx - iw / 2f - slack && x <= cx + iw / 2f + slack && y <= ih + slack
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (mode == Mode.EXPANDED) {
                    userExpanded = false
                    refresh()
                }
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                return insideIsland(e.x, e.y)
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > 50f * d && abs(dx) > abs(dy)) {
                    onSwipeHorizontal(dx)
                } else if (dy < -40f * d && abs(dy) > abs(dx)) {
                    onSwipeUp()
                } else {
                    onTap(e.x, e.y)
                }
                return true
            }
        }
        return true
    }

    private fun buzz() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun onSwipeHorizontal(dx: Float) {
        when (mode) {
            Mode.WINGS, Mode.EXPANDED -> {
                buzz()
                if (dx < 0) Hub.controller?.transportControls?.skipToNext()
                else Hub.controller?.transportControls?.skipToPrevious()
            }
            Mode.BANNER -> Hub.dismissNotice()
            else -> {}
        }
    }

    private fun onSwipeUp() {
        when (mode) {
            Mode.BANNER -> Hub.dismissNotice()
            Mode.EXPANDED -> {
                userExpanded = false
                refresh()
            }
            else -> {}
        }
    }

    private fun fire(a: NoticeAction?) {
        try { a?.intent?.send() } catch (e: Exception) {}
        Hub.dismissNotice()
    }

    private fun onTap(x: Float, y: Float) {
        when (mode) {
            Mode.WINGS -> {
                buzz()
                userExpanded = true
                refresh()
            }
            Mode.BANNER -> {
                buzz()
                val n = Hub.notice
                if (bannerTall && n != null && act0.contains(x, y)) {
                    fire(n.actions.getOrNull(0))
                } else if (bannerTall && n != null && act1.contains(x, y)) {
                    fire(n.actions.getOrNull(1))
                } else {
                    try { n?.intent?.send() } catch (e: Exception) {}
                    Hub.dismissNotice()
                }
            }
            Mode.EXPANDED -> {
                val tc = Hub.controller?.transportControls
                when {
                    btnPlay.contains(x, y) -> {
                        buzz()
                        if (Hub.playing) tc?.pause() else tc?.play()
                    }
                    btnNext.contains(x, y) -> { buzz(); tc?.skipToNext() }
                    btnPrev.contains(x, y) -> { buzz(); tc?.skipToPrevious() }
                    barR > barL && Hub.durationMs > 0 && abs(y - barY) < 18f * d && x >= barL - 6f * d && x <= barR + 6f * d -> {
                        buzz()
                        val f = ((x - barL) / (barR - barL)).coerceIn(0f, 1f)
                        tc?.seekTo((Hub.durationMs * f).toLong())
                    }
                    else -> {
                        userExpanded = false
                        refresh()
                    }
                }
            }
            else -> {}
        }
    }
}
