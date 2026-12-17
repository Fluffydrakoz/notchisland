package com.notchisland

import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper

/** Tiny settings store. */
object Prefs {
    fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("island", Context.MODE_PRIVATE)
    fun int(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun bool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    fun setInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    fun setBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()
}

class IslandTheme(val name: String, val a: Int, val b: Int)

object Themes {
    val all = listOf(
        IslandTheme("Aurora", 0xFF5EE7FF.toInt(), 0xFF8B5CFF.toInt()),
        IslandTheme("Sunset", 0xFFFFB347.toInt(), 0xFFFF5E8A.toInt()),
        IslandTheme("Mint", 0xFF7CFFB2.toInt(), 0xFF2BC4C4.toInt()),
        IslandTheme("Ruby", 0xFFFF7A7A.toInt(), 0xFFC21E56.toInt()),
        IslandTheme("Mono", 0xFFFFFFFF.toInt(), 0xFF8A8F9C.toInt())
    )
    fun current(c: Context) = all[Prefs.int(c, "theme", 0).coerceIn(0, all.lastIndex)]
}

class Notice(
    val title: String,
    val text: String = "",
    val icon: Bitmap? = null,
    val kind: Kind = Kind.INFO,
    val mono: Boolean = false,
    val progress: Float = -1f,
    val intent: PendingIntent? = null
) {
    enum class Kind { INFO, CHARGING, BATTERY, NOTIF, MEDIA, HELLO }
}

/** Message bus between the listeners and the island on screen. */
object Hub {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var sink: ((Notice) -> Unit)? = null
    @Volatile var clearSink: ((Notice.Kind) -> Unit)? = null
    fun post(n: Notice) { main.post { sink?.invoke(n) } }
    fun clear(k: Notice.Kind) { main.post { clearSink?.invoke(k) } }
}

fun Drawable.toBmp(size: Int): Bitmap {
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    setBounds(0, 0, size, size)
    draw(c)
    return b
}
