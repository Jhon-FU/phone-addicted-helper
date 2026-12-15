package io.github.jhonfu.daodian.enforcement

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.accessibility.AccessibilityManager
import io.github.jhonfu.daodian.media.ListenerService

enum class Grant { ENABLED, NOT_LISTED, UNKNOWN }

internal fun listed(value: String?, component: ComponentName): Boolean? = value?.splitToSequence(':')
    ?.any { ComponentName.unflattenFromString(it.trim()) == component }

// Some systems omit unbound services from AccessibilityManager. A missing or unreadable
// setting alone cannot establish that the user turned the switch off.
internal fun windowGrant(configured: Boolean?, reported: Boolean?): Grant = when {
    configured == true || reported == true -> Grant.ENABLED
    configured == false -> Grant.NOT_LISTED
    else -> Grant.UNKNOWN
}

internal fun canQuerySessions(grant: Grant, connected: Boolean) =
    grant == Grant.ENABLED || (grant == Grant.UNKNOWN && connected)

internal class ServiceAccess(private val context: Context) {
    private val window = ComponentName(context, WindowService::class.java)
    private val listener = ComponentName(context, ListenerService::class.java)

    fun accessibility(): Grant {
        val configured = runCatching {
            listed(Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), window)
        }.getOrNull()
        val reported = runCatching {
            context.getSystemService(AccessibilityManager::class.java)?.getEnabledAccessibilityServiceList(-1)
                ?.any { ComponentName.unflattenFromString(it.id) == window }
        }.getOrNull()
        return windowGrant(configured, reported)
    }

    fun notifications(): Grant {
        val granted = runCatching {
            if (Build.VERSION.SDK_INT >= 27) context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(listener)
            else listed(Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners"), listener)
        }.getOrNull()
        return when (granted) {
            true -> Grant.ENABLED
            false -> Grant.NOT_LISTED
            null -> Grant.UNKNOWN
        }
    }

    fun requestRebind() = NotificationListenerService.requestRebind(listener)
}
