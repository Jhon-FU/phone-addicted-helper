package io.github.jhonfu.daodian.enforcement

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.data.planStore
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.media.ListenerService
import io.github.jhonfu.daodian.media.Sessions
import io.github.jhonfu.daodian.scheduling.Alarms
import io.github.jhonfu.daodian.scheduling.Schedule
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Health(
    val checked: Long = 0,
    val windowGranted: Boolean = false,
    val window: Boolean = false,
    val mediaGranted: Boolean = false,
    val media: Boolean = false,
    val reminders: Boolean = false,
    val restricted: Boolean? = null,
    val schedule: Schedule = Schedule(false),
    val focusResult: String = "尚未核对",
    val playback: Map<String, Outcome> = emptyMap(),
    val fault: String? = null,
) {
    val ready get() = window && media && schedule.exact && !schedule.failed && restricted != true &&
        fault == null && playback.values.none { it == Outcome.DENIED || it == Outcome.UNRESPONSIVE || it == Outcome.UNKNOWN }
}

class Engine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private val alarms = Alarms(context)
    private val apps = Apps(context)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private val internal = MutableStateFlow<State?>(null)
    val state = internal.asStateFlow()
    private val status = MutableStateFlow(Health())
    val health = status.asStateFlow()
    private var service: WindowService? = null
    private var listener: ListenerService? = null
    private var guard = FocusGuard()
    private var active: Restriction? = null
    private val sessions = Sessions(context, ::allowed, ::playback)
    private var followUp: Job? = null
    private var deadline: Job? = null
    private var windowJob: Job? = null
    private var nextBoundary = Long.MIN_VALUE
    private var pendingHome: String? = null

    fun now() = Moment(System.currentTimeMillis(), ZoneId.systemDefault(), SystemClock.elapsedRealtime(), boot)

    fun attach(value: WindowService) { service = value; submit(force = true) }
    fun detach(value: WindowService) {
        if (service === value) { service = null; submit(force = true) }
    }
    fun connected(value: ListenerService) { listener = value; submit(force = true) }
    fun disconnected(value: ListenerService) {
        if (listener === value) { listener = null; sessions.bind(null); submit(force = true) }
    }

    fun windowChanged() {
        if (windowJob?.isActive == true) return
        if (active == null && System.currentTimeMillis() < nextBoundary) return
        windowJob = scope.launch {
            delay(35)
            val r = active
            if (r == null || !live(r.id)) submit() else checkFocus(r, retry = true)
        }
    }

    fun submit(change: Change = Change.Refresh, force: Boolean = false, done: (String?) -> Unit = {}) {
        scope.launch {
            val error = try {
                mutex.withLock { transact(change, force) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                val message = "无法核对计划或系统服务，请重新检查"
                status.update { it.copy(fault = message) }
                message
            }
            done(error)
        }
    }

    private suspend fun transact(change: Change, force: Boolean): String? {
        val unsafe = when (change) {
            is Change.Trial -> !apps.safe(change.target)
            is Change.Save -> change.draft.enabled && change.draft.packages.any { !apps.safe(it) }
            else -> false
        }
        var decision: Decision? = null
        val saved = context.planStore.updateData { old ->
            val result = if (unsafe) Decision(Rules.settle(old, now()), "含受保护或已卸载应用，请重新选择")
            else Rules.decide(old, now(), change)
            decision = result
            result.state
        }
        val result = requireNotNull(decision)
        val time = now()
        val old = internal.value
        internal.value = saved
        val rule = saved.restriction(time)
        if (force || old?.plan != saved.plan || old?.active != saved.active || old?.test != saved.test ||
            rule != active || change is Change.Remind || change == Change.Refresh) {
            val schedule = alarms.sync(saved, time, force)
            refreshHealth(schedule, time)
            val upcoming = CalendarRules.upcoming(saved, time)
            nextBoundary = listOfNotNull(upcoming?.start, saved.test?.start, rule?.end).minOrNull() ?: Long.MAX_VALUE
            deadline?.cancel()
            // A non-waking in-process fallback for an awake device without exact alarm access.
            deadline = listOfNotNull(upcoming?.start, saved.test?.start, rule?.end)
                .filter { it > time.wall }.minOrNull()?.let { at ->
                    scope.launch { delay((at - System.currentTimeMillis()).coerceAtLeast(1)); submit() }
                }
            reconcile(rule, force)
        }
        if (result.notify) when (change) {
            is Change.Remind -> {
                val pkg = service?.foreground()
                if (pkg != null && pkg in saved.plan.packages && apps.safe(pkg) && pkg == service?.foreground() &&
                    now().wall < change.due + 30_000L) alarms.showReminder(saved.plan)
            }
            is Change.Greet -> if (rule != null && live(change.id)) {
                val end = Instant.ofEpochMilli(rule.end).atZone(time.zone).format(DateTimeFormatter.ofPattern("HH:mm"))
                Toast.makeText(context, "到点了，晚安。$end 恢复使用。", Toast.LENGTH_SHORT).show()
            }
            else -> Unit
        }
        // A disk write may itself straddle a boundary. Do not wait for another event.
        if (Rules.settle(saved, time) != saved) submit()
        return result.error
    }

    private fun refreshHealth(schedule: Schedule, time: Moment) {
        val access = ComponentName(context, WindowService::class.java)
        val media = ComponentName(context, ListenerService::class.java)
        val hasAccess = runCatching {
            context.getSystemService(AccessibilityManager::class.java)?.getEnabledAccessibilityServiceList(-1)
                ?.any { ComponentName.unflattenFromString(it.id) == access } == true
        }.getOrDefault(false)
        val hasMedia = runCatching {
            if (Build.VERSION.SDK_INT >= 27) context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(media) == true
            else Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == media } == true
        }.getOrDefault(false)
        val restricted = if (Build.VERSION.SDK_INT >= 28) context.getSystemService(ActivityManager::class.java)
            ?.isBackgroundRestricted else null
        val plan = internal.value?.plan
        val gap = plan != null && plan.enabled && CalendarRules.on(plan, time.day, time.zone) == null
        status.update { it.copy(checked = time.wall, windowGranted = hasAccess, window = service != null,
            mediaGranted = hasMedia, media = listener != null, schedule = schedule, restricted = restricted,
            reminders = alarms.canNotify(), fault = if (gap) "今日夏令时调整后时段无效，已跳过" else null) }
    }

    private fun reconcile(rule: Restriction?, force: Boolean) {
        val changed = active != rule
        if (changed) {
            followUp?.cancel()
            pendingHome = null
            guard = FocusGuard()
            active = rule
            status.update { it.copy(playback = emptyMap(), focusResult = "尚未核对") }
        }
        sessions.bind(if (listener != null) rule else null)
        if (rule == null) return
        if (listener == null) rule.packages.forEach { playback(rule.id, it, Outcome.DENIED) }
        if (rule.testing && service == null) focus(rule, rule.packages.single(), "无障碍服务未连接")
        if (changed || force) {
            if (!changed) sessions.scan()
            checkFocus(rule, retry = false)
            revisit(rule)
        }
    }

    private fun live(id: String) = internal.value?.restriction(now())?.id == id && active?.id == id
    private fun allowed(id: String, pkg: String) = active?.packages?.contains(pkg) == true &&
        apps.safe(pkg) && live(id)

    private fun revisit(rule: Restriction) {
        if (followUp?.isActive == true) return
        followUp = scope.launch {
            for (ms in listOf(300L, 750L)) {
                delay(ms)
                if (!live(rule.id)) return@launch
                sessions.scan()
                checkFocus(rule, retry = false)
            }
        }
    }

    private fun checkFocus(rule: Restriction, retry: Boolean) {
        val window = service ?: return
        val pkg = window.foreground()
        if (pkg == null) {
            val detail = "锁屏或无法确认窗口归属"
            if (rule.testing && status.value.focusResult == "尚未核对") focus(rule, rule.packages.single(), detail)
            else status.update { it.copy(focusResult = detail) }
            if (retry) revisit(rule)
            return
        }
        val previous = pendingHome
        if (previous != null && pkg != previous) {
            pendingHome = null
            focus(rule, previous, "目标已离开前台")
            if (!rule.testing && internal.value?.greeted != rule.id) submit(Change.Greet(rule.id))
        }
        if (pkg !in rule.packages && previous == null) {
            if (rule.testing && status.value.focusResult == "尚未核对") {
                focus(rule, rule.packages.single(), "目标未在前台，未请求退出")
            } else status.update { it.copy(focusResult = "当前为非目标应用") }
        }
        if (!guard.observe(pkg, rule.packages, SystemClock.elapsedRealtime())) return
        if (!allowed(rule.id, pkg) || service !== window || window.foreground() != pkg || !live(rule.id)) return
        val requested = window.home()
        if (requested) pendingHome = pkg
        focus(rule, pkg, if (requested) "已请求返回桌面，待复核" else "系统拒绝返回桌面")
        sessions.scan()
        revisit(rule)
    }

    private fun focus(rule: Restriction, pkg: String, text: String) {
        status.update { it.copy(focusResult = text) }
        note(rule.id, pkg, "前台", text)
    }

    private fun playback(id: String, pkg: String, value: Outcome) {
        if (!live(id) || status.value.playback[pkg] == value) return
        status.update { it.copy(playback = it.playback + (pkg to value)) }
        note(id, pkg, "媒体", value.text)
    }

    private fun note(id: String, pkg: String, type: String, text: String) {
        if (active?.testing == true || internal.value?.diagnostics == true) {
            submit(Change.Note(id, Evidence(System.currentTimeMillis(), pkg, type, text)))
        }
    }
}
