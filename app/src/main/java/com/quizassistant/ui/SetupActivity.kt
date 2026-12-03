package com.quizassistant.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.quizassistant.R
import com.quizassistant.engine.AssistantForegroundService

/**
 * Minimal setup & permission control dashboard.
 * Heavy UI is intentionally avoided; all runtime work happens in AssistantForegroundService.
 */
class SetupActivity : AppCompatActivity() {

    private lateinit var tvOverlayPermStatus: TextView
    private lateinit var tvNotifPermStatus: TextView
    private lateinit var tvServiceStatus: TextView
    private lateinit var btnToggleTouchLock: Button

    private val requestNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        tvOverlayPermStatus = findViewById(R.id.tvOverlayPermStatus)
        tvNotifPermStatus = findViewById(R.id.tvNotifPermStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        btnToggleTouchLock = findViewById(R.id.btnToggleTouchLock)

        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnGrantNotifications).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                Toast.makeText(this, "Android 13 altı için bildirim izni otomatik aktif.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnStartOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_START)
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }

        findViewById<Button>(R.id.btnStopOverlay).setOnClickListener {
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_STOP)
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }

        btnToggleTouchLock.setOnClickListener {
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TOGGLE_TOUCH_LOCK)
            tvServiceStatus.postDelayed({ refreshStatus() }, 150)
        }

        findViewById<Button>(R.id.btnTestLatency).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce Overlay iznini verin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AssistantForegroundService.sendAction(this, AssistantForegroundService.ACTION_TEST_DUAL_HUD)
            tvServiceStatus.postDelayed({ refreshStatus() }, 200)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val overlayGranted = Settings.canDrawOverlays(this)
        tvOverlayPermStatus.text = if (overlayGranted) {
            "Overlay İzni: ✅ VERİLDİ"
        } else {
            "Overlay İzni: ❌ EKSİK"
        }

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        tvNotifPermStatus.text = if (notifGranted) {
            "Bildirim İzni (Android 13): ✅ VERİLDİ"
        } else {
            "Bildirim İzni (Android 13): ⚠️ EKSİK"
        }

        tvServiceStatus.text = if (AssistantForegroundService.isRunning) {
            "HUD Durumu: 🟢 AKTİF"
        } else {
            "HUD Durumu: ⚪ KAPALI"
        }

        btnToggleTouchLock.text = if (AssistantForegroundService.isTouchLocked) {
            "HUD Dokunma Kilidi: 🔒 KİLİTLİ (Dokunma Oyuna Geçer)"
        } else {
            "HUD Dokunma Kilidi: 🔓 AÇIK (Sürüklenebilir)"
        }
    }
}
