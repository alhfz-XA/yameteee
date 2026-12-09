package com.airscroll.app

import androidx.camera.core.ImageProxy
import android.os.SystemClock
import kotlin.math.abs

/**
 * Pendeteksi gestur gerak tangan, 100% lokal dan ringan (tanpa model ML, tanpa jaringan).
 *
 * Cara kerja:
 *  1. Tiap frame kamera diperkecil menjadi grid 32x24 (rata-rata luma).
 *  2. Dibandingkan dengan frame sebelumnya: sel yang berubah = area gerakan.
 *     (Opsional: hanya hitung sel berwarna kulit, agar gerakan latar tidak ikut terbaca.)
 *  3. Titik berat (centroid) area gerakan dilacak dari waktu ke waktu.
 *  4. Jika centroid bergerak vertikal cukup jauh, cepat, dan lurus, itu dianggap sapuan tangan
 *     ke atas / ke bawah.
 *
 * Callback dipanggil dari thread analisis kamera.
 */
class MotionGestureDetector(private val config: () -> Config) {

    /** sensitivity 0..1, skinOnly = filter warna kulit. */
    data class Config(val sensitivity: Float, val skinOnly: Boolean)

    interface Listener {
        /** y: posisi vertikal tangan -1 (atas) .. +1 (bawah), sudah dalam orientasi layar. */
        fun onTracking(active: Boolean, y: Float)

        /** handUp = tangan bergerak ke atas. */
        fun onSwipe(handUp: Boolean)
    }

    @Volatile
    var listener: Listener? = null

    private companion object {
        const val GW = 32
        const val GH = 24
        const val MAX_SAMPLES = 64
        const val WINDOW_MS = 900L
        const val GAP_MS = 250L
        const val COOLDOWN_MS = 1100L
        const val MAX_FRACTION = 0.60f
    }

    private val prev = IntArray(GW * GH)
    private val cur = IntArray(GW * GH)
    private var hasPrev = false

    private val tT = LongArray(MAX_SAMPLES)
    private val tX = FloatArray(MAX_SAMPLES)
    private val tY = FloatArray(MAX_SAMPLES)
    private var n = 0

    private var sx = 0f
    private var sy = 0f
    private var hasSmooth = false

    private var lastMotionMs = 0L
    private var cooldownUntil = 0L
    private var trackingOn = false

    fun analyze(image: ImageProxy) {
        val cfg = config()
        val planes = image.planes
        if (planes.size < 3) return

        val w = image.width
        val h = image.height
        val bw = w / GW
        val bh = h / GH
        if (bw < 2 || bh < 2) return

        val yBuf = planes[0].buffer
        val yRow = planes[0].rowStride
        val yPix = planes[0].pixelStride
        val uBuf = planes[1].buffer
        val uRow = planes[1].rowStride
        val uPix = planes[1].pixelStride
        val vBuf = planes[2].buffer
        val vRow = planes[2].rowStride
        val vPix = planes[2].pixelStride

        val lumaThr = (44f - 28f * cfg.sensitivity).toInt() // 44 (kurang peka) .. 16 (sangat peka)
        val hadPrev = hasPrev

        var moved = 0
        var sumW = 0f
        var sumX = 0f
        var sumY = 0f

        for (gy in 0 until GH) {
            val py1 = gy * bh + bh / 4
            val py2 = gy * bh + (3 * bh) / 4
            for (gx in 0 until GW) {
                val px1 = gx * bw + bw / 4
                val px2 = gx * bw + (3 * bw) / 4
                val sum = (yBuf.get(py1 * yRow + px1 * yPix).toInt() and 0xFF) +
                    (yBuf.get(py1 * yRow + px2 * yPix).toInt() and 0xFF) +
                    (yBuf.get(py2 * yRow + px1 * yPix).toInt() and 0xFF) +
                    (yBuf.get(py2 * yRow + px2 * yPix).toInt() and 0xFF)
                val lum = sum shr 2
                val i = gy * GW + gx
                cur[i] = lum

                if (!hadPrev) continue
                val diff = abs(lum - prev[i])
                if (diff <= lumaThr) continue

                if (cfg.skinOnly) {
                    val cx = (gx * bw + bw / 2) shr 1
                    val cy = (gy * bh + bh / 2) shr 1
                    val cb = uBuf.get(cy * uRow + cx * uPix).toInt() and 0xFF
                    val cr = vBuf.get(cy * vRow + cx * vPix).toInt() and 0xFF
                    if (cb !in 77..127 || cr !in 133..173) continue
                }

                moved++
                val wgt = diff.toFloat()
                sumW += wgt
                sumX += wgt * (gx + 0.5f) / GW
                sumY += wgt * (gy + 0.5f) / GH
            }
        }

        System.arraycopy(cur, 0, prev, 0, cur.size)
        hasPrev = true
        if (!hadPrev) return

        val frac = moved / (GW * GH).toFloat()
        val rx = if (sumW > 0f) sumX / sumW else 0.5f
        val ry = if (sumW > 0f) sumY / sumW else 0.5f
        handle(SystemClock.elapsedRealtime(), frac, rx, ry, image.imageInfo.rotationDegrees, cfg)
    }

    private fun handle(now: Long, frac: Float, rx: Float, ry: Float, rot: Int, cfg: Config) {
        if (now < cooldownUntil) {
            setTracking(false, 0f)
            return
        }
        if (frac > MAX_FRACTION) { // perubahan global (kamera goyang / exposure berubah)
            reset()
            setTracking(false, 0f)
            return
        }

        val minFrac = 0.045f - 0.03f * cfg.sensitivity // 0.045 .. 0.015
        if (frac >= minFrac) {
            // Ubah koordinat sensor menjadi koordinat layar tegak (titik tengah = 0).
            val px = rx - 0.5f
            val py = ry - 0.5f
            val ux: Float
            val uy: Float
            when (rot) {
                90 -> { ux = -py; uy = px }
                180 -> { ux = -px; uy = -py }
                270 -> { ux = py; uy = -px }
                else -> { ux = px; uy = py }
            }
            if (!hasSmooth) {
                sx = ux; sy = uy; hasSmooth = true
            } else {
                sx += 0.6f * (ux - sx)
                sy += 0.6f * (uy - sy)
            }
            push(now, sx, sy)
            lastMotionMs = now
            setTracking(true, (sy * 2f).coerceIn(-1f, 1f))
            evaluate(now, cfg)
        } else if (n > 0 && now - lastMotionMs > GAP_MS) {
            reset()
            setTracking(false, 0f)
        } else if (n == 0) {
            setTracking(false, 0f)
        }
    }

    private fun push(now: Long, x: Float, y: Float) {
        var drop = 0
        while (drop < n && now - tT[drop] > WINDOW_MS) drop++
        if (n - drop >= MAX_SAMPLES) drop = n - MAX_SAMPLES + 1
        if (drop > 0) {
            val keep = n - drop
            System.arraycopy(tT, drop, tT, 0, keep)
            System.arraycopy(tX, drop, tX, 0, keep)
            System.arraycopy(tY, drop, tY, 0, keep)
            n = keep
        }
        tT[n] = now
        tX[n] = x
        tY[n] = y
        n++
    }

    private fun evaluate(now: Long, cfg: Config) {
        if (n < 4) return
        val dur = tT[n - 1] - tT[0]
        if (dur < 120) return

        val dy = tY[n - 1] - tY[0]
        val dx = tX[n - 1] - tX[0]
        var path = 0f
        for (i in 1 until n) path += abs(tY[i] - tY[i - 1])

        val travel = abs(dy)
        val minTravel = 0.34f - 0.16f * cfg.sensitivity // 0.34 .. 0.18
        if (travel >= minTravel &&
            travel >= 1.5f * abs(dx) &&
            travel / (path + 1e-4f) >= 0.55f
        ) {
            val handUp = dy < 0f
            cooldownUntil = now + COOLDOWN_MS
            reset()
            setTracking(false, 0f)
            listener?.onSwipe(handUp)
        }
    }

    private fun reset() {
        n = 0
        hasSmooth = false
    }

    private fun setTracking(active: Boolean, y: Float) {
        if (!active && !trackingOn) return
        trackingOn = active
        listener?.onTracking(active, y)
    }
}
