package io.github.jhonfu.daodian.enforcement

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import io.github.jhonfu.daodian.data.Apps
import io.github.jhonfu.daodian.data.planStore
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.media.ListenerService
import io.github.jhonfu.daodian.media.ListenerRecovery
import io.github.jhonfu.daodian.media.Sessions
import io.github.jhonfu.daodian.scheduling.Alarms
import io.github.jhonfu.daodian.scheduling.Schedule
import io.github.jhonfu.daodian.scheduling.Monitor
import io.github.jhonfu.daodian.scheduling.MonitorStatus
import io.github.jhonfu.daodian.scheduling.RestrictionService
import io.github.jhonfu.daodian.scheduling.Session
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
    val windowGrant: Grant = Grant.UNKNOWN,
    val window: Boolean = false,
    val mediaGrant: Grant = Grant.UNKNOWN,
    val listenerConnected: Boolean = false,
    val reconnecting: Boolean = false,
    val media: Boolean = false,
    val reminders: Boolean = false,
    val restricted: Boolean? = null,
    val schedule: Schedule = Schedule(false),
    val monitor: MonitorStatus = MonitorStatus.IDLE,
    val statusVisible: Boolean = false,
    val removedAt: Long? = null,
    val lastExit: ExitInfo? = null,
    val afterStop: Boolean = false,
    val focusResult: String = "尚未核对",
    val playback: Map<String, Outcome> = emptyMap(),
    val fault: String? = null,
) {
    val ready get() = window && media && schedule.exact && !schedule.failed && restricted != true &&
        monitor != MonitorStatus.UNAVAILABLE && fault == null &&
        playback.values.none { it == Outcome.DENIED || it == Outcome.UNRESPONSIVE || it == Outcome.UNKNOWN }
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
    internal val monitor = Monitor({ RestrictionService.start(context) }) { phase ->
        status.update { it.copy(monitor = phase) }
    }
    private var service: WindowService? = null
    private var listener: ListenerService? = null
    private var guard = FocusGuard()
    private var active: Restriction? = null
    private val access = ServiceAccess(context)
    private val recovery = ListenerRecovery(
        { listener == null && access.notifications() == Grant.ENABLED }, access::requestRebind,
        { submit() },
    )
    private val sessions = Sessions(context, { id, pkg ->
        allowed(id, pkg) && canQuerySessions(access.notifications(), listener != null)
    }, ::playback)
    private var followUp: Job? = null
    private var windowTail: Job? = null
    private var trialChecks: Job? = null
    private var deadline: Job? = null
    private var windowJob: Job? = null
    private var nextBoundary = Long.MIN_VALUE
    private var pendingHome: String? = null

    fun now() = Moment(System.currentTimeMillis(), ZoneId.systemDefault(), SystemClock.elapsedRealtime(), boot)

    init {
        scope.launch(Dispatchers.IO) {
            val exit = lastProcessExit(context)
            val stopped = startedAfterStop(context)
            status.update { it.copy(lastExit = exit, afterStop = stopped) }
        }
    }

    fun taskRemoved() {
        status.update { it.copy(removedAt = System.currentTimeMillis()) }
        submit(force = true)
    }

    internal fun verifyInteractive(id: String) {
        val rule = active ?: return
        if (live(id) && context.getSystemService(PowerManager::class.java)?.isInteractive == true) {
            scanMedia(rule)
            checkFocus(rule)
        }
    }

    fun attach(value: WindowService) { service = value; submit(force = true) }
    fun detach(value: WindowService) {
        if (service === value) { service = null; submit(force = true) }
    }
    fun connected(value: ListenerService) {
        listener = value
        recovery.sync(false)
        submit(force = true)
    }
    fun disconnected(value: ListenerService) {
        if (listener === value) { listener = null; submit(force = true) }
    }

    fun windowChanged() {
        if (windowJob?.isActive == true) return
        if (active == null && System.currentTimeMillis() < nextBoundary) return
        windowJob = scope.launch {
            delay(35)
            val r = active
            if (r == null || !live(r.id)) {
                submit()
            } else {
                checkFocus(r)
                // A launch event can precede the focus change. Even a valid reading of
                // the launcher needs a trailing check after the animation settles.
                windowTail?.cancel()
                windowTail = scope.launch tail@{
                    for (ms in listOf(180L, 420L, 950L)) {
                        delay(ms)
                        if (!live(r.id)) return@tail
                        checkFocus(r)
                    }
                }
            }
        }
    }

    fun submit(change: Change = Change.Refresh, force: Boolean = false, retryMonitor: Boolean = false,
               retryListener: Boolean = false,
               done: (String?) -> Unit = {}) {
        scope.launch {
            val error = try {
                mutex.withLock { transact(change, force, retryMonitor, retryListener) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                val message = "无法核对计划或系统服务，请重新检查"
                status.update { it.copy(fault = message) }
                message
            }
            done(error)
        }
    }

    private suspend fun transact(change: Change, force: Boolean, retryMonitor: Boolean, retryListener: Boolean): String? {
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
            val upcoming = CalendarRules.upcoming(saved, time)
            val boundary = listOfNotNull(upcoming?.start, saved.test?.start, rule?.end, alarms.rearmAt(saved, time))
                .filter { it > time.wall }.minOrNull()
            nextBoundary = boundary ?: Long.MAX_VALUE
            deadline?.cancel()
            // Install the independent deadline before any vendor alarm/permission calls.
            deadline = boundary?.let { at ->
                scope.launch { delay((at - System.currentTimeMillis()).coerceAtLeast(1)); submit(force = true) }
            }
            val grant = access.notifications()
            recovery.sync(grant == Grant.ENABLED && listener == null, retryListener)
            val permitted = canQuerySessions(grant, listener != null)
            reconcile(rule, force, permitted)
            val media = if (rule == null) permitted && listener != null else sessions.monitoring
            monitor.sync(Session.from(saved, time, service != null, media), retryMonitor)
            val schedule = runCatching { alarms.sync(saved, time, force) }.getOrDefault(Schedule(false, failed = true))
            refreshHealth(schedule, time, grant, media)
        }
        if (result.notify) when (change) {
            is Change.Remind -> {
                val front = service?.foreground()
                if (front != null && front.pkg in saved.plan.packages && apps.safe(front.pkg) && front == service?.foreground() &&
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

    private fun refreshHealth(schedule: Schedule, time: Moment, grant: Grant, media: Boolean) {
        val windowGrant = access.accessibility()
        val restricted = if (Build.VERSION.SDK_INT >= 28) context.getSystemService(ActivityManager::class.java)
            ?.isBackgroundRestricted else null
        val plan = internal.value?.plan
        val gap = plan != null && plan.enabled && CalendarRules.on(plan, time.day, time.zone) == null
        status.update { it.copy(checked = time.wall, windowGrant = windowGrant, window = service != null,
            mediaGrant = grant, media = media, listenerConnected = listener != null, reconnecting = recovery.pending,
            schedule = schedule, restricted = restricted,
            reminders = alarms.canNotify(), statusVisible = alarms.canNotify(RestrictionService.CHANNEL),
            fault = if (gap) "今日夏令时调整后时段无效，已跳过" else null) }
    }

    private fun reconcile(rule: Restriction?, force: Boolean, mediaPermitted: Boolean) {
        val changed = active != rule
        if (changed) {
            followUp?.cancel()
            windowTail?.cancel()
            trialChecks?.cancel()
            windowJob?.cancel()
            pendingHome = null
            guard = FocusGuard()
            active = rule
            status.update { it.copy(playback = emptyMap(), focusResult = "尚未核对") }
        }
        // The system checks our enabled component on both MediaSessionManager calls.
        // Its permission can survive process death even before the listener is rebound.
        sessions.bind(if (mediaPermitted) rule else null)
        if (rule == null) return
        if (changed && rule.testing) {
            val trial = requireNotNull(internal.value?.test)
            if (trial.observedAt == null || now().wall - trial.observedAt < 2_000) {
                val end = Instant.ofEpochMilli(rule.end).atZone(now().zone).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                val message = when {
                    service == null && !sessions.monitoring -> "白天测试已开始，退出和停播服务未连接"
                    service == null -> "白天测试已开始，无障碍服务未连接"
                    !sessions.monitoring -> "白天测试已开始，停播服务未连接"
                    else -> "白天测试已开始，$end 结束"
                }
                runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
            }
            trialChecks = scope.launch {
                // The 120 s trial also probes for dropped window and session callbacks.
                repeat(30) {
                    delay(4_000)
                    if (!live(rule.id)) return@launch
                    verifyInteractive(rule.id)
                }
            }
        }
        if (!mediaPermitted) rule.packages.forEach { playback(rule.id, it, Outcome.DENIED) }
        if (rule.testing && service == null && status.value.focusResult != "无障碍服务未连接") {
            focus(rule, rule.packages.single(), "无障碍服务未连接")
        }
        if (changed || force) {
            if (!changed && mediaPermitted) scanMedia(rule)
            checkFocus(rule)
            revisit(rule)
        }
    }

    private fun live(id: String) = internal.value?.restriction(now())?.id == id && active?.id == id
    private fun allowed(id: String, pkg: String) = active?.packages?.contains(pkg) == true &&
        apps.safe(pkg) && live(id)

    private fun scanMedia(rule: Restriction) {
        if (!live(rule.id)) return
        if (canQuerySessions(access.notifications(), listener != null)) {
            sessions.refresh(rule)
        } else if (sessions.monitoring) {
            sessions.bind(null)
            rule.packages.forEach { playback(rule.id, it, Outcome.DENIED) }
        }
        if (sessions.monitoring != status.value.media) submit()
    }

    private fun revisit(rule: Restriction) {
        if (followUp?.isActive == true) return
        followUp = scope.launch {
            for (ms in listOf(320L, 730L, 1_400L, 2_500L)) {
                delay(ms)
                if (!live(rule.id)) return@launch
                scanMedia(rule)
                checkFocus(rule)
            }
        }
    }

    private fun checkFocus(rule: Restriction) {
        if (!live(rule.id)) return
        val window = service ?: return
        val front = window.foreground()
        if (front == null) {
            val detail = "锁屏或无法确认窗口归属"
            if (rule.testing && status.value.focusResult == "尚未核对") focus(rule, rule.packages.single(), detail)
            else status.update { it.copy(focusResult = detail) }
            return
        }
        val pkg = front.pkg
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
        if (!guard.eligible(front, rule.packages, SystemClock.elapsedRealtime())) return
        if (!allowed(rule.id, pkg)) {
            if (live(rule.id) && status.value.focusResult != "应用受保护或无法核对身份") {
                focus(rule, pkg, "应用受保护或无法核对身份")
            }
            return
        }
        if (service !== window || window.foreground() != front || !live(rule.id)) return
        guard.attempted(front, SystemClock.elapsedRealtime())
        val requested = window.home()
        if (requested) pendingHome = pkg
        focus(rule, pkg, if (requested) "已请求返回桌面，待复核" else "系统拒绝返回桌面")
        scanMedia(rule)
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
