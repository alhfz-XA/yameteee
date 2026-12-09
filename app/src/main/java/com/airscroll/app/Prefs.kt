package com.airscroll.app

import android.content.Context
import android.content.SharedPreferences

/** Pengaturan sederhana, disimpan lokal di perangkat. */
object Prefs {
    private const val FILE = "airscroll"

    fun of(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun sensitivity(c: Context): Int = of(c).getInt("sensitivity", 55)
    fun setSensitivity(c: Context, v: Int) = of(c).edit().putInt("sensitivity", v).apply()

    fun invert(c: Context): Boolean = of(c).getBoolean("invert", false)
    fun setInvert(c: Context, v: Boolean) = of(c).edit().putBoolean("invert", v).apply()

    fun skinMode(c: Context): Boolean = of(c).getBoolean("skin", false)
    fun setSkinMode(c: Context, v: Boolean) = of(c).edit().putBoolean("skin", v).apply()
}
