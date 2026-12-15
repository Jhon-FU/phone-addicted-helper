package io.github.jhonfu.daodian.enforcement

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import io.github.jhonfu.daodian.engine

class WindowService : AccessibilityService() {
    override fun onServiceConnected() = engine.attach(this)
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = engine.windowChanged()
    override fun onInterrupt() = engine.windowChanged()
    override fun onUnbind(intent: Intent?): Boolean {
        engine.detach(this)
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        engine.detach(this)
        super.onDestroy()
    }

    // Only window ownership is used. No traversal, text or view identifiers.
    @Suppress("DEPRECATION")
    fun foreground(): String? = runCatching {
        if (getSystemService(PowerManager::class.java)?.isInteractive != true ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return null
        val current = windows ?: return null
        try {
            val focused = current.singleOrNull { it.isFocused && it.isActive } ?: return null
            if (focused.type != AccessibilityWindowInfo.TYPE_APPLICATION || focused.isInPictureInPictureMode) return null
            val root = rootInActiveWindow ?: return null
            try {
                root.packageName?.toString()?.takeIf { root.windowId == focused.id }
            } finally { root.recycle() }
        } finally { current.forEach { it.recycle() } }
    }.getOrNull()

    fun home(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }.getOrDefault(false)
}
