package com.airscroll.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Size
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground service: membuka kamera depan (tanpa preview), menganalisis frame secara lokal,
 * lalu meneruskan hasil ke ScrollAccessibilityService. Tidak ada akses jaringan.
 */
class GestureForegroundService : LifecycleService() {

    companion object {
        @Volatile
        var running = false

        const val ACTION_STOP = "com.airscroll.app.STOP"
        private const val CHANNEL = "airscroll_active"
        private const val NOTIF_ID = 1
    }

    private val main = Handler(Looper.getMainLooper())
    private var executor: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null

    @Volatile
    private var invert = false

    @Volatile
    private var cfg = MotionGestureDetector.Config(0.55f, false)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> loadPrefs() }

    private val detector = MotionGestureDetector { cfg }

    override fun onCreate() {
        super.onCreate()
        running = true
        createChannel()
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
            }
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        } catch (e: Exception) {
            running = false
            stopSelf()
            return
        }

        loadPrefs()
        Prefs.of(this).registerOnSharedPreferenceChangeListener(prefListener)

        detector.listener = object : MotionGestureDetector.Listener {
            override fun onTracking(active: Boolean, y: Float) {
                main.post { ScrollAccessibilityService.instance?.indicatorTracking(active, y) }
            }

            override fun onSwipe(handUp: Boolean) {
                val pageDown = if (invert) !handUp else handUp
                main.post {
                    val svc = ScrollAccessibilityService.instance ?: return@post
                    svc.scroll(pageDown)
                    svc.indicatorSwipe(
                        handUp,
                        getString(if (pageDown) R.string.gesture_down else R.string.gesture_up)
                    )
                }
            }
        }

        ScrollAccessibilityService.instance?.showIndicator()
        executor = Executors.newSingleThreadExecutor()
        startCamera()
        refreshTile()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        try {
            Prefs.of(this).unregisterOnSharedPreferenceChangeListener(prefListener)
        } catch (_: Exception) {
        }
        detector.listener = null
        try {
            provider?.unbindAll()
        } catch (_: Exception) {
        }
        executor?.shutdown()
        ScrollAccessibilityService.instance?.hideIndicator()
        refreshTile()
        super.onDestroy()
    }

    private fun loadPrefs() {
        cfg = MotionGestureDetector.Config(
            Prefs.sensitivity(this) / 100f,
            Prefs.skinMode(this)
        )
        invert = Prefs.invert(this)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!running) return@addListener
            try {
                val p = future.get()
                provider = p
                val selector = if (p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val resolution = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(320, 240),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(executor!!) { image ->
                    try {
                        detector.analyze(image)
                    } finally {
                        image.close()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(this@GestureForegroundService, selector, analysis)
            } catch (e: Exception) {
                Toast.makeText(this, R.string.camera_failed, Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun createChannel() {
        val ch = NotificationChannel(
            CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_tile)
        .setContentTitle(getString(R.string.notif_title))
        .setContentText(getString(R.string.notif_text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            0,
            getString(R.string.notif_stop),
            PendingIntent.getService(
                this, 1,
                Intent(this, GestureForegroundService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    private fun refreshTile() {
        try {
            TileService.requestListeningState(
                this, ComponentName(this, GestureTileService::class.java)
            )
        } catch (_: Exception) {
        }
    }
}
