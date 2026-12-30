package com.sidetranslator.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import java.util.ArrayDeque

class ScreenTextAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    @RequiresApi(Build.VERSION_CODES.R)
    fun captureScreen(onResult: (Result<Bitmap>) -> Unit) {
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback() {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        try {
                            val hardwareBitmap = Bitmap.wrapHardwareBuffer(
                                hardwareBuffer,
                                screenshot.colorSpace
                            )
                            val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            if (bitmap == null) {
                                onResult(
                                    Result.failure(IllegalStateException("Unable to copy screenshot"))
                                )
                            } else {
                                onResult(Result.success(bitmap))
                            }
                        } catch (error: IllegalStateException) {
                            onResult(Result.failure(error))
                        } catch (error: IllegalArgumentException) {
                            onResult(Result.failure(error))
                        } finally {
                            hardwareBuffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        onResult(
                            Result.failure(
                                IllegalStateException(
                                    getString(R.string.screenshot_error_code, errorCode)
                                )
                            )
                        )
                    }
                }
            )
        } catch (error: SecurityException) {
            onResult(Result.failure(error))
        } catch (error: IllegalStateException) {
            onResult(Result.failure(error))
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun extractVisibleText(maxChars: Int = 1200): String {
        if (maxChars <= 0) return ""
        val roots = ArrayList<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { root ->
            if (root.packageName?.toString() != packageName) roots.add(root)
        }
        for (window in windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() != packageName && roots.none { it == root }) {
                roots.add(root)
            }
        }
        if (roots.isEmpty()) return ""

        val collected = LinkedHashSet<String>()
        val output = ArrayList<String>()
        var charCount = 0
        val pending = ArrayDeque<AccessibilityNodeInfo>()

        for (root in roots) {
            pending.addLast(root)
            while (pending.isNotEmpty() && charCount < maxChars) {
                val node = pending.removeLast()
                if (node.packageName?.toString() == packageName) continue

                val text = node.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty() && collected.add(text)) {
                    val separatorSize = if (output.isEmpty()) 0 else 1
                    val remaining = maxChars - charCount - separatorSize
                    if (remaining <= 0) break
                    output.add(text.take(remaining))
                    charCount += separatorSize + minOf(text.length, remaining)
                }
                for (index in node.childCount - 1 downTo 0) {
                    node.getChild(index)?.let(pending::addLast)
                }
            }
            if (charCount >= maxChars) break
        }
        return output.joinToString("\n")
    }

    companion object {
        @Volatile
        var instance: ScreenTextAccessibilityService? = null
            private set
    }
}
