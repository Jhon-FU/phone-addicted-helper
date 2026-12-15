package io.github.jhonfu.daodian.scheduling

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.jhonfu.daodian.R
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.engine

private enum class Kind { START, END, REMINDER, TEST_START, TEST_END }
private data class Tick(val kind: Kind, val time: Long, val id: String)
data class Schedule(val exact: Boolean, val next: Long? = null, val failed: Boolean = false)

class Alarms(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(AlarmManager::class.java))
    private val notifications = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val channel = "reminder"
    private var previous: List<Tick>? = null
    private var result = Schedule(false)

    init {
        notifications.createNotificationChannel(NotificationChannel(channel, "提前提醒",
            NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) })
    }

    fun canNotify(id: String = channel) = runCatching {
        notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    fun exact() = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    // An in-process timer may win the race with the exact alarm that permits the
    // background foreground-service launch. Leave that PendingIntent intact briefly.
    fun rearmAt(s: State, t: Moment): Long? = (s.active?.start ?: s.test?.start)
        ?.takeIf { t.wall in it until it + 5_000L }?.plus(5_000L)

    private fun intent(kind: Kind, tick: Tick? = null): PendingIntent {
        val intent = Intent(context, TickReceiver::class.java).setAction(kind.name)
        if (kind == Kind.TEST_START || kind == Kind.START) intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        if (tick != null) intent.putExtra("id", tick.id).putExtra("due", tick.time)
        return PendingIntent.getBroadcast(context, kind.ordinal, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    @SuppressLint("ScheduleExactAlarm")
    fun sync(s: State, t: Moment, force: Boolean): Schedule {
        val ticks = buildList {
            CalendarRules.upcoming(s, t)?.let { next ->
                add(Tick(Kind.START, next.start, next.id))
                CalendarRules.reminder(s.plan, next)?.takeIf {
                    it > t.wall && next.id != s.reminded && it >= (s.active?.end ?: 0L)
                }?.let { add(Tick(Kind.REMINDER, it, next.id)) }
            }
            s.active?.let { add(Tick(Kind.END, it.end, it.id)) }
            s.test?.let {
                if (it.start > t.wall) add(Tick(Kind.TEST_START, it.start, it.id))
                add(Tick(Kind.TEST_END, it.end, it.id))
            }
        }
        var precise = exact()
        if (!force && previous == ticks && result.exact == precise && !result.failed) return result
        var failed = false
        for (kind in Kind.entries) {
            if (precise && rearmAt(s, t) != null &&
                ((kind == Kind.START && s.active != null) || (kind == Kind.TEST_START && s.test != null))) continue
            val tick = ticks.find { it.kind == kind }
            try {
                val pi = intent(kind, tick)
                if (tick == null) {
                    manager.cancel(pi)
                    continue
                }
                val wake = kind == Kind.START || kind == Kind.TEST_START
                if (precise) {
                    try {
                        if (wake) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, tick.time, pi)
                        else manager.setExact(AlarmManager.RTC, tick.time, pi)
                        continue
                    } catch (_: SecurityException) {
                        precise = false
                    }
                }
                if (wake) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, tick.time, pi)
                else manager.set(AlarmManager.RTC, tick.time, pi)
            } catch (_: RuntimeException) { failed = true }
        }
        previous = if (rearmAt(s, t) == null) ticks else null
        result = Schedule(precise, ticks.minOfOrNull { it.time }, failed)
        return result
    }

    @SuppressLint("MissingPermission")
    fun showReminder(plan: Plan) {
        if (!canNotify()) return
        val time = "%02d:%02d".format(plan.startMinute / 60, plan.startMinute % 60)
        val note = Notification.Builder(context, channel).setSmallIcon(R.drawable.notification)
            .setContentTitle("还有 ${plan.leadMinutes} 分钟，$time 暂停使用")
            .setOnlyAlertOnce(true).setTimeoutAfter(30_000).setShowWhen(false).build()
        runCatching { notifications.notify(1, note) }
    }
}

class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val change = if (intent.action == Kind.REMINDER.name) {
            Change.Remind(intent.getStringExtra("id").orEmpty(), intent.getLongExtra("due", -1))
        } else Change.Refresh
        val pending = goAsync()
        val start = intent.action == Kind.START.name || intent.action == Kind.TEST_START.name
        context.engine.submit(change, force = true, retryMonitor = start) { pending.finish() }
    }
}

class RecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT, Intent.ACTION_USER_UNLOCKED, Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val pending = goAsync()
        val restart = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        context.engine.submit(force = true, retryMonitor = restart) { pending.finish() }
    }
}
