package com.sidetranslator.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class FloatingTranslateService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var translator: Translator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSource: String? = null
    private var activeTarget: String? = null
    private var lastTranslation = ""
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var translationRequestId = 0L
    private var screenshotPending = false
    private var screenshotRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = false
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_LONG).show()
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
        try {
            showBubble()
            isRunning = true
        } catch (_: WindowManager.BadTokenException) {
            isRunning = false
            Toast.makeText(this, R.string.overlay_start_failed, Toast.LENGTH_LONG).show()
            stopSelf()
        } catch (_: SecurityException) {
            isRunning = false
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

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
        var initialTouchX = 0f
        var initialTouchY = 0f
        var initialX = 0
        var initialY = 0
        var dragged = false
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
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
                    if (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop) {
                        dragged = true
                    }
                    if (dragged) {
                        val display = DisplayMetrics()
                        @Suppress("DEPRECATION")
                        windowManager.defaultDisplay.getMetrics(display)
                        val bubbleWidth = view.width.takeIf { it > 0 } ?: dpToPx(56)
                        val bubbleHeight = view.height.takeIf { it > 0 } ?: dpToPx(56)
                        params.x = (initialX - dx).coerceIn(0, (display.widthPixels - bubbleWidth).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(0, (display.heightPixels - bubbleHeight).coerceAtLeast(0))
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    true
                }
                else -> true
            }
        }
        view.setOnClickListener { togglePanel() }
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
        val display = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(display)
        val params = WindowManager.LayoutParams(
            minOf(dpToPx(340), display.widthPixels - dpToPx(24)),
            minOf(dpToPx(560), display.heightPixels - dpToPx(32)),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dpToPx(72)
            y = (bubbleParams?.y ?: dpToPx(120))
                .coerceIn(0, (display.heightPixels - height).coerceAtLeast(0))
        }
        val (source, target) = selectedLanguages()
        val languagePairTextView = view.findViewById<TextView>(R.id.languagePairText)
        languagePairTextView.textDirection = View.TEXT_DIRECTION_LTR
        languagePairTextView.text = getString(
            R.string.language_pair,
            source.displayName,
            target.displayName
        )
        view.findViewById<Button>(R.id.closePanelButton).setOnClickListener { removePanel() }
        view.findViewById<Button>(R.id.translateScreenButton).setOnClickListener {
            val text = ScreenTextAccessibilityService.instance?.extractVisibleText().orEmpty()
            if (text.isBlank()) {
                showMessage(getString(R.string.accessibility_disabled_message))
            } else {
                translate(text)
            }
        }
        view.findViewById<Button>(R.id.captureScreenImageButton).setOnClickListener {
            captureAndTranslateScreenImage()
        }
        view.findViewById<Button>(R.id.translateClipboardButton).setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (text.isBlank()) showMessage(getString(R.string.no_clipboard_text)) else translate(text)
        }
        view.findViewById<Button>(R.id.copyTranslationButton).setOnClickListener {
            if (lastTranslation.isBlank()) {
                showMessage(getString(R.string.translation_not_ready))
            } else {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("translation", lastTranslation))
                Toast.makeText(this, R.string.translation_copied, Toast.LENGTH_SHORT).show()
            }
        }
        try {
            windowManager.addView(view, params)
            panel = view
            panelParams = params
        } catch (_: WindowManager.BadTokenException) {
            Toast.makeText(this, R.string.overlay_start_failed, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    private fun captureAndTranslateScreenImage() {
        if (screenshotPending) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            showMessage(getString(R.string.screenshot_api_unavailable))
            return
        }
        val accessibilityService = ScreenTextAccessibilityService.instance
        if (accessibilityService == null) {
            showMessage(getString(R.string.screenshot_permission_required))
            return
        }

        screenshotPending = true
        showMessage(getString(R.string.screenshot_capturing))
        detachOverlaysForCapture()
        val runnable = Runnable {
            screenshotRunnable = null
            if (!isRunning || !screenshotPending) return@Runnable
            accessibilityService.captureScreen { result ->
                if (!isRunning) {
                    result.getOrNull()?.recycle()
                    return@captureScreen
                }
                attachOverlaysAfterCapture()
                screenshotPending = false
                result.fold(
                    onSuccess = ::recognizeScreenshot,
                    onFailure = { error ->
                        val failureDetails = error.message?.let { "\n$it" }.orEmpty()
                        showMessage(getString(R.string.screenshot_failed) + failureDetails)
                    }
                )
            }
        }
        screenshotRunnable = runnable
        mainHandler.postDelayed(runnable, SCREENSHOT_SETTLE_DELAY_MS)
    }

    private fun detachOverlaysForCapture() {
        panel?.takeIf { it.isAttachedToWindow }?.let(windowManager::removeViewImmediate)
        bubble?.takeIf { it.isAttachedToWindow }?.let(windowManager::removeViewImmediate)
    }

    private fun attachOverlaysAfterCapture() {
        if (!isRunning) return
        try {
            bubble?.takeIf { !it.isAttachedToWindow }?.let { view ->
                bubbleParams?.let { windowManager.addView(view, it) }
            }
            panel?.takeIf { !it.isAttachedToWindow }?.let { view ->
                panelParams?.let { windowManager.addView(view, it) }
            }
        } catch (_: WindowManager.BadTokenException) {
            Toast.makeText(this, R.string.overlay_start_failed, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.overlay_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    private fun recognizeScreenshot(bitmap: android.graphics.Bitmap) {
        val sourceLanguage = selectedLanguages().first
        val recognizer: TextRecognizer = when (sourceLanguage.mlKitCode) {
            "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            "en", "fr", "es", "de", "tr", "it" ->
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            else -> {
                bitmap.recycle()
                showMessage(getString(R.string.screenshot_ocr_unsupported))
                return
            }
        }

        showMessage(getString(R.string.screenshot_processing))
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { visionText ->
                val recognizedText = visionText.text.trim()
                if (recognizedText.isEmpty()) {
                    showMessage(getString(R.string.screenshot_no_text))
                } else {
                    translate(recognizedText)
                }
            }
            .addOnFailureListener {
                showMessage(getString(R.string.screenshot_ocr_failed))
            }
            .addOnCompleteListener {
                recognizer.close()
                bitmap.recycle()
            }
    }

    private fun translate(text: String) {
        val input = text.trim()
        val targetPanel = panel ?: return
        val originalView = targetPanel.findViewById<TextView>(R.id.originalText)
        val translatedView = targetPanel.findViewById<TextView>(R.id.translatedText)
        val requestId = ++translationRequestId
        lastTranslation = ""
        if (input.isEmpty()) {
            translatedView.text = getString(R.string.empty_text)
            return
        }

        val (source, target) = selectedLanguages()
        originalView.text = input
        if (activeSource != source.mlKitCode || activeTarget != target.mlKitCode) {
            translator?.close()
            translator = null
            activeSource = source.mlKitCode
            activeTarget = target.mlKitCode
        }
        if (source.mlKitCode == target.mlKitCode) {
            lastTranslation = input
            translatedView.text = getString(R.string.same_language_result, target.displayName, input)
            return
        }
        translatedView.text = getString(R.string.translation_preparing)
        val currentTranslator = translator ?: Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source.mlKitCode)
                .setTargetLanguage(target.mlKitCode)
                .build()
        ).also { translator = it }

        currentTranslator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener modelDownloaded@{
                if (!isCurrentRequest(requestId, targetPanel)) return@modelDownloaded
                translatedView.text = getString(R.string.translation_in_progress)
                currentTranslator.translate(input)
                    .addOnSuccessListener translationSucceeded@{ result ->
                        if (!isCurrentRequest(requestId, targetPanel)) return@translationSucceeded
                        lastTranslation = result
                        translatedView.text = result
                    }
                    .addOnFailureListener translationFailed@{ error ->
                        if (!isCurrentRequest(requestId, targetPanel)) return@translationFailed
                        translatedView.text = getString(
                            R.string.translation_failed,
                            error.localizedMessage ?: getString(R.string.unknown_error)
                        )
                    }
            }
            .addOnFailureListener modelDownloadFailed@{ error ->
                if (!isCurrentRequest(requestId, targetPanel)) return@modelDownloadFailed
                translatedView.text = getString(
                    R.string.model_download_failed,
                    error.localizedMessage ?: getString(R.string.unknown_error)
                )
            }
    }

    private fun isCurrentRequest(requestId: Long, targetPanel: View): Boolean =
        requestId == translationRequestId && panel === targetPanel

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
        translationRequestId++
        panel?.takeIf { it.isAttachedToWindow }?.let { windowManager.removeView(it) }
        panel = null
        panelParams = null
    }

    override fun onDestroy() {
        screenshotPending = false
        screenshotRunnable?.let(mainHandler::removeCallbacks)
        screenshotRunnable = null
        if (::windowManager.isInitialized) {
            removePanel()
            bubble?.takeIf { it.isAttachedToWindow }?.let { windowManager.removeView(it) }
        }
        bubble = null
        translator?.close()
        translator = null
        isRunning = false
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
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
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_content))
            .setContentIntent(openApp)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.stop_floating_button),
                PendingIntent.getService(
                    this,
                    STOP_REQUEST_CODE,
                    Intent(this, FloatingTranslateService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setOngoing(true)
            .build()
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    companion object {
        @Volatile
        var isRunning = false
            private set

        private const val CHANNEL_ID = "floating_translation"
        private const val NOTIFICATION_ID = 101
        private const val STOP_REQUEST_CODE = 102
        private const val ACTION_STOP = "com.sidetranslator.app.action.STOP_FLOATING"
        private const val SCREENSHOT_SETTLE_DELAY_MS = 250L
    }
}
