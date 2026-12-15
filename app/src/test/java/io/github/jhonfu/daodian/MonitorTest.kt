package io.github.jhonfu.daodian

import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.scheduling.Monitor
import io.github.jhonfu.daodian.scheduling.MonitorStatus
import io.github.jhonfu.daodian.scheduling.Session
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class MonitorTest {
    private val now = Moment(86_400_000, ZoneOffset.UTC)
    private val trial = Rules.decide(State(), now, Change.Trial("video")).state
    private val daily = Plan(enabled = true, packages = setOf("video"))
    private fun session(s: State, elapsed: Long): Session? {
        val t = now.copy(wall = now.wall + elapsed, elapsed = elapsed)
        return Session.from(Rules.settle(s, t), t, window = true, media = true)
    }

    @Test fun countdownAndLastSecondOfTestRemainCoveredWithoutExtendingEnd() {
        val waiting = requireNotNull(session(trial, 0))
        assertTrue(waiting.waiting)
        assertEquals(now.wall + 60_000, waiting.until)
        val active = requireNotNull(session(trial, 60_000))
        assertFalse(active.waiting)
        assertEquals(waiting.id, active.id)
        assertEquals(active, session(trial, 179_999))
        assertNull(session(trial, 180_000))
        assertNull(session(Rules.decide(trial, now, Change.CancelTrial).state, 1))
    }

    @Test fun restoredDailyPlanOnlyRunsWithinFrozenInterval() {
        val state = State(plan = daily)
        assertNull(session(state, 0))
        val start = now.copy(wall = now.wall + 3_600_000)
        val active = Rules.settle(state, start)
        val restored = active.copy(plan = daily.copy(endMinute = 600, revision = 2, effectiveFrom = active.active!!.end))
        val live = requireNotNull(session(restored, 4_000_000))
        assertFalse(live.waiting || live.testing)
        assertEquals(active.active.end, live.until)
        assertNull(session(restored, live.until - now.wall))
    }

    @Test fun alarmOrUserCanRetryRejectedStartWithoutEventStorms() {
        var attempts = 0
        var status = MonitorStatus.IDLE
        val monitor = Monitor({ ++attempts > 1 }) { status = it }
        val pending = session(trial, 0)
        repeat(10) { monitor.sync(pending, retry = false) }
        assertEquals(1, attempts)
        assertEquals(MonitorStatus.UNAVAILABLE, status)
        repeat(10) { monitor.sync(pending, retry = true) }
        assertEquals(2, attempts)
        assertEquals(MonitorStatus.STARTING, status)
        monitor.connected()
        monitor.sync(session(trial, 80_000), retry = true)
        assertEquals(MonitorStatus.RUNNING, status)
        assertEquals(2, attempts)
        monitor.sync(null, retry = true)
        monitor.disconnected()
        assertEquals(MonitorStatus.IDLE, status)
        assertNull(monitor.session.value)
    }

    @Test fun stickyRecreationAndDailyPreemptionNeverLaunchDuplicateServices() {
        var status = MonitorStatus.IDLE
        val monitor = Monitor({ error("unexpected launch") }) { status = it }
        monitor.connected()
        monitor.sync(session(trial, 100_000), retry = false)
        val preempted = trial.copy(plan = daily.copy(startMinute = 1))
        monitor.sync(session(preempted, 100_000), retry = true)
        assertFalse(monitor.session.value!!.testing)
        monitor.disconnected()
        assertEquals(MonitorStatus.UNAVAILABLE, status)
        monitor.connected()
        assertEquals(MonitorStatus.RUNNING, status)
        monitor.sync(null, retry = true)
        assertEquals(MonitorStatus.IDLE, status)
    }
}
