package com.notchisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** A thin strip on the very top edge of the screen. Light "comets" run out of the notch to both edges. */
class EdgeView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var color = Color.WHITE
    private var t0 = 0L
    private var running = false

    fun sweep(c: Int) {
        color = c
        t0 = SystemClock.elapsedRealtime()
        running = true
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (!running) return
        val t = (SystemClock.elapsedRealtime() - t0) / 1000f
        if (t >= 1f) {
            running = false
            return
        }
        val half = width / 2f
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        val head = half * e
        val tail = half * 0.45f
        val fade = (1f - t * t).coerceIn(0f, 1f)
        val clear = color and 0x00FFFFFF
        val h = 3f * d
        for (dir in intArrayOf(-1, 1)) {
            val xh = half + dir * head
            val xt = half + dir * max(0f, head - tail)
            val x0 = min(xh, xt)
            val x1 = max(xh, xt)
            if (x1 - x0 < 1f) continue
            paint.shader = LinearGradient(xt, 0f, xh, 0f, clear, color, Shader.TileMode.CLAMP)
            paint.alpha = (fade * 90f).toInt()
            c.drawRoundRect(x0, 0f, x1, h * 2f, h, h, paint)
            paint.alpha = (fade * 255f).toInt()
            c.drawRoundRect(x0, 0f, x1, h, h / 2f, h / 2f, paint)
            dot.alpha = (fade * 255f).toInt()
            c.drawCircle(xh, h / 2f, h * 0.8f, dot)
        }
        postInvalidateOnAnimation()
    }
}
