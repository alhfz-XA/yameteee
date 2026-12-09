package com.airscroll.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private class Row(root: View) {
        val title: TextView = root.findViewById(R.id.permTitle)
        val desc: TextView = root.findViewById(R.id.permDesc)
        val status: TextView = root.findViewById(R.id.permStatus)
        val button: Button = root.findViewById(R.id.permButton)
        val view: View = root
    }

    private lateinit var swMain: SwitchCompat
    private lateinit var tvMainStatus: TextView
    private lateinit var rowCamera: Row
    private lateinit var rowNotif: Row
    private lateinit var rowAcc: Row
    private lateinit var rowBattery: Row

    private val handler = Handler(Looper.getMainLooper())
    private var updating = false
    private var stage = 0
    private var awaitingSettings = false

    private val camLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refresh()
            if (!granted && !ActivityCompat.shouldShowRequestPermissionRationale(
                    this, Manifest.permission.CAMERA
                )
            ) {
                awaitingSettings = true
                openAppSettings()
            } else {
                runOnboarding()
            }
        }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refresh()
            runOnboarding()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        swMain = findViewById(R.id.swMain)
        tvMainStatus = findViewById(R.id.tvMainStatus)
        rowCamera = Row(findViewById(R.id.rowCamera))
        rowNotif = Row(findViewById(R.id.rowNotif))
        rowAcc = Row(findViewById(R.id.rowAcc))
        rowBattery = Row(findViewById(R.id.rowBattery))

        rowCamera.title.setText(R.string.perm_camera)
        rowCamera.desc.setText(R.string.perm_camera_desc)
        rowNotif.title.setText(R.string.perm_notif)
        rowNotif.desc.setText(R.string.perm_notif_desc)
        rowAcc.title.setText(R.string.perm_acc)
        rowAcc.desc.setText(R.string.perm_acc_desc)
        rowBattery.title.setText(R.string.perm_battery)
        rowBattery.desc.setText(R.string.perm_battery_desc)

        rowCamera.button.setOnClickListener { camLauncher.launch(Manifest.permission.CAMERA) }
        rowNotif.button.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        rowAcc.button.setOnClickListener { openAccessibilitySettings() }
        rowBattery.button.setOnClickListener { requestBattery() }

        if (Build.VERSION.SDK_INT < 33) rowNotif.view.visibility = View.GONE

        swMain.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            if (checked) {
                if (!GestureController.start(this)) {
                    Toast.makeText(this, R.string.need_perms, Toast.LENGTH_LONG).show()
                    setMainSwitch(false)
                    stage = 0
                    runOnboarding()
                }
            } else {
                GestureController.stop(this)
            }
            handler.postDelayed({ refresh() }, 400)
        }

        val sbSens: SeekBar = findViewById(R.id.sbSens)
        val tvSens: TextView = findViewById(R.id.tvSens)
        val swInvert: SwitchCompat = findViewById(R.id.swInvert)
        val swSkin: SwitchCompat = findViewById(R.id.swSkin)

        sbSens.progress = Prefs.sensitivity(this)
        tvSens.text = getString(R.string.sens_label, sbSens.progress)
        sbSens.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                tvSens.text = getString(R.string.sens_label, value)
                if (fromUser) Prefs.setSensitivity(this@MainActivity, value)
            }

            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        swInvert.isChecked = Prefs.invert(this)
        swInvert.setOnCheckedChangeListener { _, v -> Prefs.setInvert(this, v) }
        swSkin.isChecked = Prefs.skinMode(this)
        swSkin.setOnCheckedChangeListener { _, v -> Prefs.setSkinMode(this, v) }

        refresh()
        if (savedInstanceState == null) runOnboarding()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (awaitingSettings) {
            awaitingSettings = false
            runOnboarding()
        }
    }

    /** Meminta semua akses satu per satu saat aplikasi dibuka. */
    private fun runOnboarding() {
        while (stage < 4) {
            val s = stage++
            when (s) {
                0 -> if (!GestureController.hasCamera(this)) {
                    camLauncher.launch(Manifest.permission.CAMERA)
                    return
                }
                1 -> if (!GestureController.hasNotifications(this)) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    return
                }
                2 -> if (!GestureController.accessibilityEnabled(this)) {
                    showAccessibilityDialog()
                    return
                }
                3 -> if (!GestureController.batteryUnrestricted(this)) {
                    requestBattery()
                    return
                }
            }
        }
    }

    private fun showAccessibilityDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dlg_acc_title)
            .setMessage(R.string.dlg_acc_msg)
            .setCancelable(false)
            .setPositiveButton(R.string.open_settings) { _, _ -> openAccessibilitySettings() }
            .setNegativeButton(R.string.later) { _, _ -> runOnboarding() }
            .show()
    }

    private fun openAccessibilitySettings() {
        awaitingSettings = true
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }

    private fun requestBattery() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            try {
                awaitingSettings = true
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                awaitingSettings = false
            }
        }
    }

    private fun setMainSwitch(on: Boolean) {
        updating = true
        swMain.isChecked = on
        updating = false
    }

    private fun refresh() {
        setRow(rowCamera, GestureController.hasCamera(this))
        setRow(rowNotif, GestureController.hasNotifications(this))
        setRow(rowAcc, GestureController.accessibilityEnabled(this))
        setRow(rowBattery, GestureController.batteryUnrestricted(this))

        val running = GestureController.isRunning()
        setMainSwitch(running)
        tvMainStatus.setText(if (running) R.string.main_on else R.string.main_off)
    }

    private fun setRow(row: Row, ok: Boolean) {
        row.status.setText(if (ok) R.string.status_ok else R.string.status_no)
        row.status.setTextColor(ContextCompat.getColor(this, if (ok) R.color.ok else R.color.warn))
        row.button.visibility = if (ok) View.GONE else View.VISIBLE
    }
}
