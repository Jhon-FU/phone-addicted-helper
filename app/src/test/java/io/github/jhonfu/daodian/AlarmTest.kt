package io.github.jhonfu.daodian

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.scheduling.Alarms
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmTest {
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
