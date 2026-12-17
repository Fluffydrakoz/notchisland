package com.notchisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Slowly drifting colour glow behind the settings screen. */
class AuroraView(ctx: Context, private val colA: Int, private val colB: Int) : View(ctx) {
    private val paints = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val shaders = arrayOfNulls<RadialGradient>(3)
    private val m = Matrix()
    var alive = true
    private val loop = object : Runnable {
        override fun run() { if (alive) { invalidate(); postOnAnimation(this) } }
    }

    private fun a(c: Int, alpha: Int) = (c and 0x00FFFFFF) or (alpha shl 24)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = w * 0.95f
        val cols = intArrayOf(colA, colB, 0xFF3A56FF.toInt())
        for (i in 0..2) {
            shaders[i] = RadialGradient(0f, 0f, r, a(cols[i], 70), a(cols[i], 0), Shader.TileMode.CLAMP)
            paints[i].shader = shaders[i]
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); alive = true; postOnAnimation(loop) }
    override fun onDetachedFromWindow() { alive = false; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val t = System.nanoTime() / 1e9f * 0.22f
        for (i in 0..2) {
            val ph = i * 2.1f
            val x = w * (0.5f + 0.42f * sin(t * (0.7f + i * 0.23f) + ph))
            val y = h * (0.18f + i * 0.28f + 0.14f * cos(t * (0.6f + i * 0.19f) + ph))
            m.setTranslate(x, y)
            shaders[i]?.setLocalMatrix(m)
            c.drawRect(0f, 0f, w, h, paints[i])
        }
    }
}
