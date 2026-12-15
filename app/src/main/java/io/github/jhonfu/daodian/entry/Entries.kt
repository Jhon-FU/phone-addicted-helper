package io.github.jhonfu.daodian.entry

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.data.planStore
import io.github.jhonfu.daodian.domain.entryTargets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal const val TARGET = "io.github.jhonfu.daodian.entry.TARGET"
private fun id(pkg: String) = "entry.$pkg"

internal fun Context.entryIntent(pkg: String) = Intent(this, EntryActivity::class.java)
    .setAction(Intent.ACTION_VIEW).putExtra(TARGET, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

internal data class EntryStatus(
    val supportsPinning: Boolean,
    val pinned: Set<String>,
    val suspended: Map<String, Boolean?>,
    val checkedAt: Long,
)

/** Only inspect the plan's targets while the user is on the setup page. A snapshot is not a schedule. */
internal suspend fun Context.entryStatus(targets: Set<String>) = withContext(Dispatchers.IO) {
    val shortcuts = getSystemService(ShortcutManager::class.java)
    val pins = runCatching { shortcuts?.pinnedShortcuts?.map { it.id }?.toSet() }.getOrNull().orEmpty()
    EntryStatus(
        runCatching { shortcuts?.isRequestPinShortcutSupported == true }.getOrDefault(false),
        targets.filterTo(mutableSetOf()) { id(it) in pins },
        targets.associateWith { pkg ->
            if (Build.VERSION.SDK_INT >= 29) runCatching { packageManager.isPackageSuspended(pkg) }.getOrNull()
            else null
        },
        System.currentTimeMillis(),
    )
}

internal suspend fun Context.pinEntry(app: AppItem): Boolean = withContext(Dispatchers.IO) {
    val state = planStore.data.first()
    if (state.damaged || app.pkg !in state.entryTargets || !Apps(this@pinEntry).safe(app.pkg)) return@withContext false
    val manager = getSystemService(ShortcutManager::class.java) ?: return@withContext false
    if (!manager.isRequestPinShortcutSupported) return@withContext false
    val icon = packageManager.getApplicationIcon(app.pkg).toBitmap(144, 144)
    val shortcut = ShortcutInfo.Builder(this@pinEntry, id(app.pkg))
        .setShortLabel("到点·${app.name}").setLongLabel("通过到点打开${app.name}")
        .setIcon(Icon.createWithBitmap(icon)).setIntent(entryIntent(app.pkg)).build()
    // True means only that the launcher accepted the request. Query actual pins separately.
    manager.requestPinShortcut(shortcut, null)
}
