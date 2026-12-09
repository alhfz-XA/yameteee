package com.airscroll.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.abs

/**
 * Indikator bulat di tengah atas layar. Bukan tampilan kamera: hanya menampilkan
 * terjemahan gerakan.
 *  - Siaga   : cincin kecil berdenyut pelan.
 *  - Membaca : bulatan membesar, titik di dalamnya mengikuti posisi vertikal tangan.
 *  - Dikenali: cincin hijau + panah arah gerak tangan + label aksi (mis. "Gulir ke bawah").
 */
class GestureOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IDLE_COLOR
    }
    private val chevPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = HIT_COLOR
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    private val chev = Path().apply {
        moveTo(-dp(6f), dp(2f))
        lineTo(0f, -dp(4f))
        lineTo(dp(6f), dp(2f))
    }
    private val pillRect = RectF()

    private var pulse = 0f
    private var expand = 0f
    private var expandTarget = 0f
    private var handY = 0f
    private var handYTarget = 0f

    private var flashStart = 0L
    private var flashHandUp = true
    private var label = ""

    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    // ---- API (panggil dari main thread) ----

    fun setTracking(active: Boolean, y: Float) {
        expandTarget = if (active) 1f else 0f
        if (active) handYTarget = y.coerceIn(-1f, 1f)
    }

    fun showSwipe(handUp: Boolean, text: String) {
        flashStart = SystemClock.uptimeMillis()
        flashHandUp = handUp
        label = text
    }

    // ---- View ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pulseAnim.start()
    }

    override fun onDetachedFromWindow() {
        pulseAnim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(150f).toInt(), dp(86f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        expand += (expandTarget - expand) * 0.22f
        handY += (handYTarget - handY) * 0.35f

        val ft = if (flashStart == 0L) 1f else ((now - flashStart).toFloat() / FLASH_MS).coerceIn(0f, 1f)
        val flashing = flashStart != 0L && ft < 1f
        val flashAmt = when {
            !flashing -> 0f
            ft < 0.15f -> ft / 0.15f
            ft > 0.75f -> (1f - ft) / 0.25f
            else -> 1f
        }
        val e = maxOf(expand, flashAmt)

        val cx = width / 2f
        val cy = dp(28f)
        val r = dp(10f) + dp(14f) * e + pulse * dp(1.2f) * (1f - e)

        fillPaint.color = Color.argb((140 + 100 * e).toInt(), 0, 0, 0)
        canvas.drawCircle(cx, cy, r, fillPaint)

        ringPaint.color = blend(IDLE_COLOR, HIT_COLOR, flashAmt)
        ringPaint.alpha = (150 + 60 * pulse * (1f - e) + 45 * e).toInt().coerceAtMost(255)
        canvas.drawCircle(cx, cy, r, ringPaint)

        // Pemantauan: titik mengikuti posisi vertikal tangan
        if (expand > 0.3f && flashAmt < 0.5f) {
            dotPaint.alpha = (255 * expand).toInt()
            canvas.drawCircle(cx, cy + handY * (r - dp(7f)), dp(3.5f), dotPaint)
        }

        // Terjemahan gerakan: panah + label
        if (flashing) {
            val sign = if (flashHandUp) -1f else 1f
            for (k in 0..1) {
                val yOff = sign * (ft * dp(12f) + k * dp(7f) - dp(3f))
                chevPaint.alpha = (255 * flashAmt * (if (k == 0) 1f else 0.5f)).toInt()
                canvas.save()
                canvas.translate(cx, cy + yOff)
                canvas.scale(1f, -sign)
                canvas.drawPath(chev, chevPaint)
                canvas.restore()
            }

            val tw = textPaint.measureText(label)
            val top = cy + dp(24f) + dp(5f)
            pillRect.set(cx - tw / 2f - dp(10f), top, cx + tw / 2f + dp(10f), top + dp(20f))
            pillPaint.alpha = (190 * flashAmt).toInt()
            canvas.drawRoundRect(pillRect, dp(10f), dp(10f), pillPaint)
            textPaint.alpha = (255 * flashAmt).toInt()
            canvas.drawText(label, cx, top + dp(14f), textPaint)
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = abs(t).coerceIn(0f, 1f)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        return Color.rgb(r, g, bl)
    }

    private companion object {
        const val FLASH_MS = 800L
        val IDLE_COLOR = Color.parseColor("#4DD0E1")
        val HIT_COLOR = Color.parseColor("#69F0AE")
    }
}
