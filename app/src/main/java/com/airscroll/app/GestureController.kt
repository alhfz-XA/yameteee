package com.airscroll.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.ContextCompat

/** Pemeriksaan izin + start/stop layanan, dipakai oleh MainActivity dan ubin Quick Settings. */
object GestureController {

    fun hasCamera(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun hasNotifications(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun accessibilityEnabled(c: Context): Boolean {
        val expected = ComponentName(c, ScrollAccessibilityService::class.java)
        val setting = Settings.Secure.getString(
            c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(setting)
        while (splitter.hasNext()) {
            if (ComponentName.unflattenFromString(splitter.next()) == expected) return true
        }
        return false
    }

    fun batteryUnrestricted(c: Context): Boolean {
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(c.packageName)
    }

    /** Syarat minimum agar fitur bisa jalan. */
    fun ready(c: Context): Boolean = hasCamera(c) && accessibilityEnabled(c)

    fun isRunning(): Boolean = GestureForegroundService.running

    fun start(c: Context): Boolean {
        if (!ready(c)) return false
        ContextCompat.startForegroundService(c, Intent(c, GestureForegroundService::class.java))
        return true
    }

    fun stop(c: Context) {
        c.stopService(Intent(c, GestureForegroundService::class.java))
    }
}
