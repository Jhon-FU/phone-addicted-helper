package io.github.jhonfu.daodian

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.scheduling.Alarms
import io.github.jhonfu.daodian.scheduling.TrialCountdown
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
            alarms.sync(Rules.settle(s, t), t, true)
            assertEquals(trial.end, manager.scheduledAlarms.single().triggerAtMs)
        }
    }

    @Test fun countdownUsesSilentNotificationAndStopsOnSystemTimeout() {
        val controller = Robolectric.buildService(TrialCountdown::class.java).create()
        val service = controller.get()
        val result = service.onStartCommand(Intent().putExtra("start", System.currentTimeMillis() + 60_000), 0, 7)
        assertEquals(android.app.Service.START_NOT_STICKY, result)
        val shadow = shadowOf(service)
        val note = requireNotNull(shadow.lastForegroundNotification)
        assertEquals("trial_countdown", note.channelId)
        assertEquals("白天测试倒计时", note.extras.getString(android.app.Notification.EXTRA_TITLE))
        service.onTimeout(7)
        assertEquals(7, shadow.stopSelfId)
        controller.destroy()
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
