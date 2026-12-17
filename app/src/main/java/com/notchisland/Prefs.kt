package com.notchisland

import android.content.Context

object Theme {
    const val WATER = 0
    const val INK = 1
    const val NEON = 2
    const val AURORA = 3
}

/** All sizes are stored in dp so they survive density changes. */
data class Config(
    val w: Float,
    val h: Float,
    val dx: Float,
    val dy: Float,
    val r: Float,
    val guide: Boolean,
    val enabled: Boolean,
    val glow: Boolean,
    val theme: Int,
    val pet: Boolean,
    val edge: Boolean
)

object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    fun load(c: Context): Config {
        val s = sp(c)
        return Config(
            w = s.getFloat("w", 40f),
            h = s.getFloat("h", 28f),
            dx = s.getFloat("dx", 0f),
            dy = s.getFloat("dy", 0f),
            r = s.getFloat("r", 14f),
            guide = s.getBoolean("guide", false),
            enabled = s.getBoolean("enabled", true),
            glow = s.getBoolean("glow", true),
            theme = s.getInt("theme", Theme.WATER),
            pet = s.getBoolean("pet", true),
            edge = s.getBoolean("edge", true)
        )
    }

    fun saveFloat(c: Context, key: String, v: Float) = sp(c).edit().putFloat(key, v).apply()
    fun saveBool(c: Context, key: String, v: Boolean) = sp(c).edit().putBoolean(key, v).apply()
    fun saveInt(c: Context, key: String, v: Int) = sp(c).edit().putInt(key, v).apply()
}
