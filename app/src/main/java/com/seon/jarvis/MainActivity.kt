package com.seon.jarvis

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private companion object {
        const val REQ_PERMISSIONS = 100
    }

    private lateinit var status: TextView
    private lateinit var btnToggle: Button
    private lateinit var switchBt: Switch
    private lateinit var batteryStatus: TextView
    private lateinit var btnBattery: Button

    /** Memperbarui tampilan tiap detik selama layar terbuka (status siaga/aktif bisa berubah lewat suara). */
    private val ticker = object : Runnable {
        override fun run() {
            refreshUi()
            status.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        btnToggle = findViewById(R.id.btnToggle)
        switchBt = findViewById(R.id.switchBt)
        batteryStatus = findViewById(R.id.batteryStatus)
        btnBattery = findViewById(R.id.btnBattery)

        btnToggle.setOnClickListener {
            if (JarvisService.running) stopAssistant() else startAssistant()
        }
        btnBattery.setOnClickListener { openBatteryOptimization() }

        val prefs = getSharedPreferences(JarvisService.PREFS, Context.MODE_PRIVATE)
        switchBt.isChecked = prefs.getBoolean(JarvisService.PREF_USE_BT, true)
        switchBt.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(JarvisService.PREF_USE_BT, checked).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        status.post(ticker)
    }

    override fun onPause() {
        status.removeCallbacks(ticker)
        super.onPause()
    }

    // ---------------------------------------------------------------- start / stop

    private fun startAssistant() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, R.string.toast_no_recognizer, Toast.LENGTH_LONG).show()
            return
        }

        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.BLUETOOTH_CONNECT
        }

        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMISSIONS)
        } else {
            launchService()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMISSIONS) return

        // Mikrofon wajib; notifikasi dan Bluetooth boleh ditolak (layanan tetap jalan di mikrofon HP).
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            launchService()
        } else {
            Toast.makeText(this, R.string.toast_no_permission, Toast.LENGTH_LONG).show()
        }
    }

    private fun launchService() {
        val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_START)
        startForegroundService(intent)
        // Beri waktu layanan menyala; ticker akan memperbarui tampilan.
        btnToggle.postDelayed({ refreshUi() }, 600)
    }

    private fun stopAssistant() {
        startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
        btnToggle.postDelayed({ refreshUi() }, 400)
    }

    // ---------------------------------------------------------------- optimasi baterai

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openBatteryOptimization() {
        if (isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, R.string.battery_ok, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            // Dialog langsung "Izinkan aplikasi ini berjalan tanpa dibatasi baterai?"
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            try {
                // Cadangan: daftar semua aplikasi di pengaturan optimasi baterai.
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                Toast.makeText(this, R.string.toast_battery_open_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------------------------------------------------------------- UI

    private fun refreshUi() {
        when {
            !JarvisService.running -> {
                status.setText(R.string.status_off)
                btnToggle.setText(R.string.btn_start)
            }
            JarvisService.active -> {
                status.setText(R.string.status_active)
                btnToggle.setText(R.string.btn_stop)
            }
            else -> {
                status.setText(R.string.status_standby)
                btnToggle.setText(R.string.btn_stop)
            }
        }
        batteryStatus.setText(
            if (isIgnoringBatteryOptimizations()) R.string.battery_ok else R.string.battery_not_ok
        )
    }
}
