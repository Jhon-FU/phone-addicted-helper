package io.github.jhonfu.daodian.enforcement

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process

data class ExitInfo(val time: Long, val reason: String)

internal fun startedAfterStop(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 35) return false
    return runCatching {
        context.getSystemService(ActivityManager::class.java)?.getHistoricalProcessStartReasons(1)
            ?.firstOrNull { it.pid == Process.myPid() }?.wasForceStopped() == true
    }.getOrDefault(false)
}

/** System-owned history for our own process only. Do not infer a specific user gesture from it. */
internal fun lastProcessExit(context: Context): ExitInfo? {
    if (Build.VERSION.SDK_INT < 30) return null
    return runCatching {
        val info = context.getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(context.packageName, 0, 1)?.firstOrNull() ?: return null
        val reason = when (info.reason) {
            ApplicationExitInfo.REASON_USER_REQUESTED -> "用户操作或系统清理，无法区分划掉和强停"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "系统内存不足"
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "应用崩溃"
            ApplicationExitInfo.REASON_ANR -> "应用无响应"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变动"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源使用过多"
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "应用升级"
            else -> "系统未提供具体原因（${info.reason}）"
        }
        ExitInfo(info.timestamp, reason)
    }.getOrNull()
}
