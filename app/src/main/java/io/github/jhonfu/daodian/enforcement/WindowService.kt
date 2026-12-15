package io.github.jhonfu.daodian.enforcement

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.jhonfu.daodian.domain.Foreground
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
    fun foreground(): Foreground? = runCatching {
        if (getSystemService(PowerManager::class.java)?.isInteractive != true ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return null
        // Never reuse the previous application's cached window during a launch animation.
        if (Build.VERSION.SDK_INT >= 33) runCatching { clearCache() }
        val current = windows ?: return null
        try {
            val focused = current.singleOrNull { it.isFocused } ?: return null
            if (focused.type != AccessibilityWindowInfo.TYPE_APPLICATION || focused.isInPictureInPictureMode) return null
            if (current.any { it.isActive && it.id != focused.id }) return null
            // Query the specific focused window first. A ROM may temporarily omit the
            // active flag. In that case require independent confirmation from the active root.
            if (focused.isActive) {
                val root = if (Build.VERSION.SDK_INT >= 33) focused.getRoot(0) else focused.root
                root?.owner(focused.id)?.let { return it }
            }
            val active = if (Build.VERSION.SDK_INT >= 33) getRootInActiveWindow(0) else rootInActiveWindow
            active?.owner(focused.id)
        } finally { current.forEach { it.recycle() } }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun AccessibilityNodeInfo.owner(expected: Int): Foreground? = try {
        packageName?.toString()?.takeIf { it.isNotBlank() && windowId == expected && expected >= 0 }
            ?.let { Foreground(it, expected) }
    } finally { recycle() }

    fun home(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }.getOrDefault(false)
}
