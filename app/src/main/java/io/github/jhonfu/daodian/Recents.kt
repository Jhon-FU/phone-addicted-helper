package io.github.jhonfu.daodian

import android.app.ActivityManager
import android.content.Intent
import android.os.Build

/** Only change this activity's own root task. Launcher shortcuts have a separate task and policy. */
internal fun MainActivity.applyRecentsVisibility(hide: Boolean): Boolean {
    if (isFinishing || isDestroyed) return false
    return try {
        val manager = getSystemService(ActivityManager::class.java) ?: return false
        for (task in manager.appTasks) {
            // A shortcut task can disappear between listing it and reading its metadata.
            val info = try { task.taskInfo } catch (_: IllegalArgumentException) { null } ?: continue
            @Suppress("DEPRECATION")
            val id = if (Build.VERSION.SDK_INT >= 29) info.taskId else info.persistentId
            if (id != taskId || info.baseIntent.component != componentName) continue
            if (info.baseIntent.excluded == hide) return true
            task.setExcludeFromRecents(hide)
            return task.taskInfo?.baseIntent?.excluded == hide
        }
        false
    } catch (_: RuntimeException) {
        // Some launchers do not expose usable task metadata. Keep the user's preference for next start.
        false
    }
}

private val Intent.excluded get() = flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0
