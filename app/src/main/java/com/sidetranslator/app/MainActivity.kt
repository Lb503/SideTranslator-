package com.sidetranslator.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private var startAfterNotificationRequest = false
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (startAfterNotificationRequest) {
                startAfterNotificationRequest = false
                startFloatingService()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val preferences = getSharedPreferences(Languages.PREFERENCES_NAME, MODE_PRIVATE)
        val sourceSpinner = findViewById<Spinner>(R.id.sourceSpinner)
        val targetSpinner = findViewById<Spinner>(R.id.targetSpinner)
        val languageAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            Languages.all.map { it.displayName }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        sourceSpinner.adapter = languageAdapter
        targetSpinner.adapter = languageAdapter
        sourceSpinner.setSelection(
            preferences.getInt(Languages.SOURCE_INDEX_KEY, Languages.DEFAULT_SOURCE_INDEX)
                .coerceIn(Languages.all.indices)
        )
        targetSpinner.setSelection(
            preferences.getInt(Languages.TARGET_INDEX_KEY, Languages.DEFAULT_TARGET_INDEX)
                .coerceIn(Languages.all.indices)
        )
        sourceSpinner.onItemSelectedListener = LanguageSelectionListener {
            preferences.edit()
                .putInt(Languages.SOURCE_INDEX_KEY, sourceSpinner.selectedItemPosition)
                .apply()
        }
        targetSpinner.onItemSelectedListener = LanguageSelectionListener {
            preferences.edit()
                .putInt(Languages.TARGET_INDEX_KEY, targetSpinner.selectedItemPosition)
                .apply()
        }
        findViewById<Button>(R.id.swapLanguagesButton).setOnClickListener {
            val sourceIndex = sourceSpinner.selectedItemPosition
            sourceSpinner.setSelection(targetSpinner.selectedItemPosition)
            targetSpinner.setSelection(sourceIndex)
        }

        findViewById<Button>(R.id.overlayPermissionButton).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            } else {
                status(getString(R.string.status_overlay, getString(R.string.status_allowed)))
            }
        }
        findViewById<Button>(R.id.accessibilitySettingsButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.startFloatingButton).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                status(getString(R.string.overlay_permission_required))
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                startAfterNotificationRequest = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                startFloatingService()
            }
        }
        findViewById<Button>(R.id.stopFloatingButton).setOnClickListener {
            stopService(Intent(this, FloatingTranslateService::class.java))
            status(getString(R.string.status_stopped))
        }
    }

    override fun onResume() {
        super.onResume()
        val overlayStatus = if (Settings.canDrawOverlays(this)) {
            getString(R.string.status_allowed)
        } else {
            getString(R.string.status_not_allowed)
        }
        val accessibilityStatus = if (ScreenTextAccessibilityService.instance != null) {
            getString(R.string.status_allowed)
        } else {
            getString(R.string.status_not_allowed)
        }
        val floatingStatus = if (FloatingTranslateService.isRunning) {
            getString(R.string.status_allowed)
        } else {
            getString(R.string.status_not_allowed)
        }
        val notificationStatus = if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            getString(R.string.status_allowed)
        } else {
            getString(R.string.status_not_allowed)
        }
        status(
            listOf(
                getString(R.string.status_overlay, overlayStatus),
                getString(R.string.status_accessibility, accessibilityStatus),
                getString(R.string.status_floating, floatingStatus),
                getString(R.string.status_notifications, notificationStatus)
            ).joinToString("\n")
        )
    }

    private fun startFloatingService() {
        ContextCompat.startForegroundService(
            this,
            Intent(this, FloatingTranslateService::class.java)
        )
        status(getString(R.string.status_running))
    }

    private fun status(message: String) {
        findViewById<TextView>(R.id.statusText)?.text = message
    }
}
