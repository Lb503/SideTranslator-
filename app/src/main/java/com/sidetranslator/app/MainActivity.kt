package com.sidetranslator.app

import android.Manifest
import android.content.Intent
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
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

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
            preferences.edit().putInt(Languages.SOURCE_INDEX_KEY, sourceSpinner.selectedItemPosition).apply()
        }
        targetSpinner.onItemSelectedListener = LanguageSelectionListener {
            preferences.edit().putInt(Languages.TARGET_INDEX_KEY, targetSpinner.selectedItemPosition).apply()
        }

        findViewById<Button>(R.id.overlayPermissionButton).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
        }
        findViewById<Button>(R.id.accessibilitySettingsButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.startFloatingButton).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                status("يرجى السماح بالظهور فوق التطبيقات أولاً")
                return@setOnClickListener
            }
            val serviceIntent = Intent(this, FloatingTranslateService::class.java)
            ContextCompat.startForegroundService(this, serviceIntent)
            status("تم تشغيل الزر العائم")
        }
        findViewById<Button>(R.id.stopFloatingButton).setOnClickListener {
            stopService(Intent(this, FloatingTranslateService::class.java))
            status("تم إيقاف الزر العائم")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        val overlayStatus = if (Settings.canDrawOverlays(this)) "مسموح" else "غير مسموح"
        val accessibilityStatus =
            if (ScreenTextAccessibilityService.instance != null) "مفعّلة" else "غير مفعّلة"
        status("الظهور فوق التطبيقات: $overlayStatus\nإمكانية الوصول: $accessibilityStatus")
    }

    private fun status(message: String) {
        findViewById<TextView>(R.id.statusText)?.text = message
    }
}
