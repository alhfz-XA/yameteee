package com.airscroll.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Dua tugas:
 *  1. Menjalankan gulir dengan mensimulasikan sapuan jari (dispatchGesture).
 *  2. Menampilkan indikator bulat di tengah atas layar lewat jendela overlay aksesibilitas
 *     (tidak perlu izin "tampil di atas aplikasi lain").
 *
 * Layanan ini tidak membaca isi layar. Event aksesibilitas diabaikan.
 */
class ScrollAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScrollAccessibilityService? = null
    }

    private var overlay: GestureOverlayView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        if (GestureForegroundService.running) showIndicator()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Sengaja kosong
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        hideIndicator()
        stopService(Intent(this, GestureForegroundService::class.java))
        return super.onUnbind(intent)
    }

    // ---- Indikator ----

    fun showIndicator() {
        if (overlay != null) return
        val view = GestureOverlayView(this)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = resources.displayMetrics.density
        val lp = WindowManager.LayoutParams(
            (150 * d).toInt(),
            (86 * d).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 0
        }
        try {
            wm.addView(view, lp)
            overlay = view
        } catch (_: Exception) {
        }
    }

    fun hideIndicator() {
        val v = overlay ?: return
        overlay = null
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Exception) {
        }
    }

    fun indicatorTracking(active: Boolean, y: Float) {
        overlay?.setTracking(active, y)
    }

    fun indicatorSwipe(handUp: Boolean, text: String) {
        overlay?.showSwipe(handUp, text)
    }

    // ---- Gulir ----

    /** pageDown = true: tampilkan konten di bawah (jari menyapu ke atas). */
    @Suppress("DEPRECATION")
    fun scroll(pageDown: Boolean) {
        val dm = DisplayMetrics()
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val x = dm.widthPixels * 0.5f
        val from = dm.heightPixels * (if (pageDown) 0.70f else 0.30f)
        val to = dm.heightPixels * (if (pageDown) 0.32f else 0.68f)

        val path = Path().apply {
            moveTo(x, from)
            lineTo(x, to)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
            .build()
        dispatchGesture(gesture, null, null)
    }
}
