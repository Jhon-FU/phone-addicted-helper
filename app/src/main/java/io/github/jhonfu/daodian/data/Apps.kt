package io.github.jhonfu.daodian.data

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager

data class AppItem(val pkg: String, val name: String, val protected: Boolean)

val suggestions = mapOf("com.ss.android.ugc.aweme" to "抖音", "tv.danmaku.bili" to "哔哩哔哩")

class Apps(private val context: Context) {
    private val pm = context.packageManager
    private val launcher get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

    @Suppress("DEPRECATION")
    fun protectedPackages(): Set<String> = buildSet {
        addAll(listOf(context.packageName, "android", "com.android.systemui", "com.android.phone",
            "com.android.settings", "com.android.emergency", "com.android.server.telecom",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.android.deskclock", "com.google.android.deskclock"))
        pm.resolveActivity(Intent("android.intent.action.MANAGE_PERMISSIONS"), 0)?.activityInfo?.packageName?.let(::add)
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let(::add)
        val intents = listOf(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            Intent(Settings.ACTION_SETTINGS), Intent(Intent.ACTION_DIAL), Intent(AlarmClock.ACTION_SET_ALARM),
            Intent("android.intent.action.EMERGENCY_DIAL"))
        intents.forEach { intent ->
            pm.queryIntentActivities(intent, 0).forEach { add(it.activityInfo.packageName) }
        }
        context.getSystemService(InputMethodManager::class.java)?.inputMethodList?.forEach { add(it.packageName) }
        context.getSystemService(AccessibilityManager::class.java)
            ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.forEach { add(it.resolveInfo.serviceInfo.packageName) }
    }

    @Suppress("DEPRECATION")
    fun list(): List<AppItem> {
        val protected = protectedPackages()
        return pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .distinctBy { it.activityInfo.packageName }
            .map {
                val info = it.activityInfo.applicationInfo
                AppItem(info.packageName, info.loadLabel(pm).toString(), info.packageName in protected)
            }.sortedBy { it.name }
    }

    // Re-read roles before a command. If Android refuses the check, default to no action.
    fun safe(pkg: String): Boolean = runCatching {
        pkg !in protectedPackages() && pm.getLaunchIntentForPackage(pkg) != null
    }.getOrDefault(false)
}
