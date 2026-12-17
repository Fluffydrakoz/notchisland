package com.notchisland

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

object Mood {
    const val NORMAL = 0
    const val SLEEPY = 1
    const val HAPPY = 2
    const val DIZZY = 3
    const val SAD = 4
}

class NoticeAction(val label: String, val intent: PendingIntent?)

class Notice(
    val title: String,
    val text: String,
    val icon: Bitmap?,
    val intent: PendingIntent?,
    val pkg: String,
    val actions: List<NoticeAction> = emptyList(),
    val isCall: Boolean = false
)

/** Shared state between the listener services and the island view. */
object Hub {
    private val main = Handler(Looper.getMainLooper())

    var hasMedia = false
    var playing = false
    var title = ""
    var artist = ""
    var art: Bitmap? = null
    var accent: Int = Color.rgb(120, 170, 255)
    var durationMs = 0L
    var posMs = 0L
    var posTime = 0L      // elapsedRealtime when posMs was valid
    var speed = 1f
    var lastPlaying = 0L  // elapsedRealtime
    var controller: MediaController? = null

    var notice: Notice? = null
    var noticeStart = 0L
    var noticeEnd = 0L

    var charging = false
    var battery = 0

    var petRequest: Int? = null
    var pulseListener: ((Int) -> Unit)? = null

    private val listeners = LinkedHashSet<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun fire() { listeners.toList().forEach { it() } }

    fun changed() {
        if (Looper.myLooper() == Looper.getMainLooper()) fire() else main.post { fire() }
    }

    private val clearNotice = Runnable { notice = null; fire() }

    fun postNotice(n: Notice, ms: Long = 4500) {
        main.post {
            notice = n
            noticeStart = SystemClock.elapsedRealtime()
            noticeEnd = noticeStart + ms
            main.removeCallbacks(clearNotice)
            main.postDelayed(clearNotice, ms)
            fire()
        }
    }

    fun dismissNotice() {
        main.removeCallbacks(clearNotice)
        notice = null
        fire()
    }

    fun requestPet(mood: Int) {
        main.post {
            petRequest = mood
            fire()
        }
    }

    fun pulse(color: Int) {
        pulseListener?.invoke(color)
    }

    /** Picks the most vivid colour of an image, for the glow. */
    fun accentFrom(b: Bitmap?): Int {
        if (b == null || b.width < 2 || b.height < 2) return Color.rgb(120, 170, 255)
        return try {
            val s = Bitmap.createScaledBitmap(b, 12, 12, true)
            var best = Color.WHITE
            var bestScore = -1f
            val hsv = FloatArray(3)
            for (x in 0 until 12) for (y in 0 until 12) {
                val px = s.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val score = hsv[1] * hsv[2]
                if (score > bestScore) { bestScore = score; best = px }
            }
            Color.colorToHSV(best, hsv)
            hsv[1] = maxOf(hsv[1], 0.5f)
            hsv[2] = maxOf(hsv[2], 0.9f)
            Color.HSVToColor(hsv)
        } catch (e: Exception) {
            Color.rgb(120, 170, 255)
        }
    }
}

fun drawableToBitmap(d: Drawable, size: Int): Bitmap {
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    d.setBounds(0, 0, size, size)
    d.draw(c)
    return b
}
