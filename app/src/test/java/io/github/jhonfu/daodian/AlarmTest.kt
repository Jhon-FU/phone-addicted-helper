package io.github.jhonfu.daodian

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.scheduling.Alarms
import io.github.jhonfu.daodian.scheduling.RestrictionService
import io.github.jhonfu.daodian.scheduling.Session
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmTest {
    @Test fun trialStartsWithExplicitWakeupAndLeavesOnlyEndAlarm() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = shadowOf(requireNotNull(context.getSystemService(AlarmManager::class.java)))
        val alarms = Alarms(context)
        val now = Moment(86_400_000, ZoneOffset.UTC)
        val s = Rules.decide(State(), now, Change.Trial("player")).state
        val trial = requireNotNull(s.test)
        for (exact in listOf(false, true)) {
            ShadowAlarmManager.setCanScheduleExactAlarms(exact)
            val result = alarms.sync(s, now, true)
            assertEquals(exact, result.exact)
            assertEquals(trial.start, result.next)
            val start = manager.scheduledAlarms.single { it.triggerAtMs == trial.start }
            assertEquals(AlarmManager.RTC_WAKEUP, start.getType())
            @Suppress("DEPRECATION") // Robolectric exposes the PendingIntent only as a field.
            val intent = shadowOf(requireNotNull(start.operation)).savedIntent
            assertEquals("TEST_START", intent.action)
            assertEquals(context.packageName, intent.component?.packageName)
            assertTrue(intent.flags and Intent.FLAG_RECEIVER_FOREGROUND != 0)
            val t = now.copy(wall = trial.start)
            val running = Rules.settle(s, t)
            alarms.sync(running, t, true)
            assertEquals(exact, manager.scheduledAlarms.any { it.triggerAtMs == trial.start })
            alarms.sync(running, t.copy(wall = requireNotNull(alarms.rearmAt(running, t))), false)
            assertEquals(trial.end, manager.scheduledAlarms.single().triggerAtMs)
        }
    }

    @Test fun stickyRestartDoesNotTrustStaleIntentAndTaskRemovalDoesNotStopService() {
        val controller = Robolectric.buildService(RestrictionService::class.java).create()
        val service = controller.get()
        val result = service.onStartCommand(null, 0, 7)
        assertEquals(android.app.Service.START_STICKY, result)
        val shadow = shadowOf(service)
        val note = requireNotNull(shadow.lastForegroundNotification)
        assertEquals("restriction_status", note.channelId)
        assertEquals("正在核对限制时段", note.extras.getString(android.app.Notification.EXTRA_TITLE))
        service.onTaskRemoved(Intent())
        assertNotNull(service.engine.health.value.removedAt)
        assertFalse(shadow.isStoppedBySelf)
        controller.destroy()
    }

    @Test fun noticeShowsPhaseAndConnectionLossWithoutTargetNames() {
        val controller = Robolectric.buildService(RestrictionService::class.java).create()
        val service = controller.get()
        val waiting = Session("test", 80_000, testing = true, waiting = true, window = true, media = true)
        fun title(s: Session) = service.notification(s).extras.getString(android.app.Notification.EXTRA_TITLE)
        assertEquals("白天测试倒计时", title(waiting))
        assertEquals("白天测试中", title(waiting.copy(waiting = false)))
        assertEquals("已进入限制时段", title(waiting.copy(waiting = false, testing = false)))
        val warning = service.notification(waiting.copy(window = false))
        assertTrue(warning.extras.getString(android.app.Notification.EXTRA_TEXT)!!.contains("无障碍服务未连接"))
        controller.destroy()
    }

    @Test fun inProcessDeadlineLeavesExactStartDeliverableThenRearmsTomorrow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = shadowOf(requireNotNull(context.getSystemService(AlarmManager::class.java)))
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarms = Alarms(context)
        val t = Moment(86_400_000, ZoneOffset.UTC)
        val plan = State(plan = Plan(enabled = true, packages = setOf("video"), leadMinutes = 0))
        val start = requireNotNull(alarms.sync(plan, t, true).next)
        val due = t.copy(wall = start)
        val active = Rules.settle(plan, due)
        alarms.sync(active, due, true)
        assertTrue(manager.scheduledAlarms.any { it.triggerAtMs == start })
        val after = due.copy(wall = requireNotNull(alarms.rearmAt(active, due)))
        alarms.sync(active, after, false)
        assertEquals(setOf(start + 86_400_000, active.active!!.end), manager.scheduledAlarms.map { it.triggerAtMs }.toSet())
    }

    @Test fun independentTimersAndCancellation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = shadowOf(requireNotNull(context.getSystemService(AlarmManager::class.java)))
        val alarms = Alarms(context)
        val now = Moment(86_400_000, ZoneOffset.UTC)
        val state = State(plan = Plan(enabled = true, packages = setOf("video")))
        alarms.sync(state, now, true)
        assertEquals(2, manager.scheduledAlarms.size)
        alarms.sync(state, now, true)
        assertEquals(2, manager.scheduledAlarms.size)
        val trial = Rules.decide(state, now, Change.Trial("another")).state
        alarms.sync(trial, now, true)
        assertEquals(4, manager.scheduledAlarms.size)
        alarms.sync(State(), now, true)
        assertTrue(manager.scheduledAlarms.isEmpty())
    }
}
