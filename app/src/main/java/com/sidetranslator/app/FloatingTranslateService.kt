package com.sidetranslator.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

class FloatingTranslateService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var translator: Translator? = null
    private var activeSource: String? = null
    private var activeTarget: String? = null
    private var lastTranslation = ""
    private var bubbleParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        if (!android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun showBubble() {
        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_bubble, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 240
        }
        var initialTouchX: Float = 0f
        var initialTouchY: Float = 0f
        var initialX: Int = 0
        var initialY: Int = 0
        var dragged = false
        view.setOnTouchListener { _: View, event: MotionEvent ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    initialX = params.x
                    initialY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx: Int = (event.rawX - initialTouchX).toInt()
                    val dy: Int = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) dragged = true
                    if (dragged) {
                        params.x = (initialX - dx).coerceAtLeast(0)
                        params.y = (initialY + dy).coerceAtLeast(0)
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) togglePanel()
                    true
                }
                else -> true
            }
        }
        windowManager.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    private fun togglePanel() {
        if (panel != null) {
            removePanel()
            return
        }
        val view = LayoutInflater.from(this).inflate(R.layout.layout_floating_panel, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 76
            y = (bubbleParams?.y ?: 240).coerceAtLeast(0)
        }
        val (source, target) = selectedLanguages()
        val languagePairTextView = view.findViewById<TextView>(R.id.languagePairText)
        languagePairTextView.setText("${source.displayName} ← ${target.displayName}")
        view.findViewById<Button>(R.id.closePanelButton).setOnClickListener { removePanel() }
        view.findViewById<Button>(R.id.translateScreenButton).setOnClickListener {
            val text = ScreenTextAccessibilityService.instance?.extractVisibleText().orEmpty()
            if (text.isBlank()) {
                showMessage("تعذر قراءة النص. فعّل خدمة إمكانية الوصول أو استخدم النص المنسوخ.")
            } else {
                translate(text)
            }
        }
        view.findViewById<Button>(R.id.translateClipboardButton).setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (text.isBlank()) showMessage("لا يوجد نص في الحافظة") else translate(text)
        }
        view.findViewById<Button>(R.id.copyTranslationButton).setOnClickListener {
            if (lastTranslation.isBlank()) {
                showMessage("لا توجد ترجمة لنسخها")
            } else {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("translation", lastTranslation))
                showMessage("تم نسخ الترجمة")
            }
        }
        windowManager.addView(view, params)
        panel = view
    }

    private fun translate(text: String) {
        val (source, target) = selectedLanguages()
        val originalView = panel?.findViewById<TextView>(R.id.originalText)
        val translatedView = panel?.findViewById<TextView>(R.id.translatedText)
        originalView?.text = text
        translatedView?.text = "جارٍ تجهيز نموذج الترجمة..."
        if (activeSource != source.mlKitCode || activeTarget != target.mlKitCode) {
            translator?.close()
            translator = null
            activeSource = source.mlKitCode
            activeTarget = target.mlKitCode
        }
        val currentTranslator = translator ?: Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source.mlKitCode)
                .setTargetLanguage(target.mlKitCode)
                .build()
        ).also { translator = it }

        currentTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                currentTranslator.translate(text)
                    .addOnSuccessListener { result ->
                        lastTranslation = result
                        translatedView?.text = result
                    }
                    .addOnFailureListener { error ->
                        translatedView?.text = "فشلت الترجمة: ${error.localizedMessage ?: "خطأ غير معروف"}"
                    }
            }
            .addOnFailureListener { error ->
                translatedView?.text =
                    "تعذر تنزيل نموذج اللغة. تحقق من اتصال الإنترنت ثم أعد المحاولة: " +
                        (error.localizedMessage ?: "خطأ غير معروف")
            }
    }

    private fun selectedLanguages(): Pair<SupportedLanguage, SupportedLanguage> {
        val preferences = getSharedPreferences(Languages.PREFERENCES_NAME, MODE_PRIVATE)
        val sourceIndex = preferences.getInt(
            Languages.SOURCE_INDEX_KEY,
            Languages.DEFAULT_SOURCE_INDEX
        ).coerceIn(Languages.all.indices)
        val targetIndex = preferences.getInt(
            Languages.TARGET_INDEX_KEY,
            Languages.DEFAULT_TARGET_INDEX
        ).coerceIn(Languages.all.indices)
        return Languages.all[sourceIndex] to Languages.all[targetIndex]
    }

    private fun showMessage(message: String) {
        panel?.findViewById<TextView>(R.id.translatedText)?.text = message
    }

    private fun removePanel() {
        panel?.let { windowManager.removeView(it) }
        panel = null
    }

    override fun onDestroy() {
        removePanel()
        bubble?.let { windowManager.removeView(it) }
        bubble = null
        translator?.close()
        translator = null
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "الترجمة العائمة",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setContentTitle("المترجم الجانبي")
            .setContentText("الزر العائم جاهز للترجمة")
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "floating_translation"
        private const val NOTIFICATION_ID = 101
    }
}
