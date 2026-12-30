package com.sidetranslator.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenTextAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun extractVisibleText(maxChars: Int = 1200): String {
        if (maxChars <= 0) return ""
        val root = rootInActiveWindow ?: return ""
        val collected = LinkedHashSet<String>()

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || collected.sumOf { it.length + 1 } >= maxChars) return
            if (node.packageName?.toString() == packageName) return

            val text = node.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) collected.add(text)
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }

        visit(root)
        return collected.joinToString("\n").take(maxChars)
    }

    companion object {
        @Volatile
        var instance: ScreenTextAccessibilityService? = null
            private set
    }
}
