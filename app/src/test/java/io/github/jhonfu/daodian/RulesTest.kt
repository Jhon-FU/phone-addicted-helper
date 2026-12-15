package io.github.jhonfu.daodian

import io.github.jhonfu.daodian.domain.*
import java.time.ZoneId
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    private val china = ZoneId.of("Asia/Shanghai")
    private val p = Plan(enabled = true, packages = setOf("video"))
    private val s = State(plan = p)
    private fun t(time: String, date: String = "2026-12-15", zone: ZoneId = china) =
        Moment(LocalDateTime.parse("${date}T$time").atZone(zone).toInstant().toEpochMilli(), zone)
    private fun run(state: State, time: String, change: Change = Change.Refresh) =
        Rules.decide(state, t(time), change).state

    @Test fun boundaries() {
        assertEquals(440, p.duration)
        assertNull(run(s, "00:59:59").active)
        assertNotNull(run(s, "01:00").active)
        assertNotNull(run(s, "08:19:59").active)
        assertNull(run(s, "08:20").active)
        val off = run(s, "00:59:59", Change.Save(p.copy(enabled = false)))
        assertNull(run(off, "01:00").active)
        assertNull(CalendarRules.upcoming(off, t("01:00", "2026-12-16")))
        assertEquals(p.packages, off.plan.packages)
    }

    @Test fun lateAlarmAndEditCannotReplaceCurrent() {
        val save = Change.Save(p.copy(startMinute = 180, endMinute = 540, packages = setOf("music")))
        for (time in listOf("01:00", "01:01", "02:00")) {
            val edited = run(s, time, save)
            assertEquals(setOf("video"), edited.active!!.packages)
            assertEquals(t("08:20").wall, edited.active!!.end)
            assertEquals(t("03:00", "2026-12-16").wall, CalendarRules.upcoming(edited, t(time))!!.start)
            assertNull(run(edited, "08:30").active)
            assertEquals(edited, run(edited, time, save))
            assertEquals(edited, run(edited, time, Change.Save(edited.plan.copy(enabled = false))))
            assertEquals(edited, run(edited, time, Change.CancelTrial))
        }
    }

    @Test fun explicitOptInAndReboot() {
        val now = t("03:00")
        assertNotNull(Rules.decide(State(), now, Change.Save(p)).error)
        val next = Rules.decide(State(), now, Change.Save(p, Choice.NEXT)).state
        assertNull(Rules.settle(next, now.copy(boot = 2)).active)
        assertEquals(t("01:00", "2026-12-16").wall, CalendarRules.upcoming(next, now)!!.start)
        assertNotNull(Rules.decide(State(), now, Change.Save(p, Choice.NOW)).state.active)
    }

    @Test fun overnightStaysOneOccurrence() {
        val night = s.copy(plan = p.copy(startMinute = 1410, endMinute = 420))
        val active = run(night, "00:00").active!!
        assertEquals(t("23:30", "2026-12-14").wall, active.start)
        val greeted = run(night, "00:00", Change.Greet(active.id))
        assertFalse(Rules.decide(greeted, t("06:59"), Change.Greet(active.id)).notify)
        assertNull(run(greeted, "07:00").active)
    }

    @Test fun invalidAndDraft() {
        for (bad in listOf(p.copy(startMinute = -1), p.copy(endMinute = 1440), p.copy(endMinute = 60),
            p.copy(leadMinutes = -1), p.copy(leadMinutes = 1000), p.copy(packages = emptySet()))) {
            assertNotNull(bad.error())
        }
        assertNull(Plan().error())
        assertNull(CalendarRules.reminder(p.copy(leadMinutes = 0), CalendarRules.next(p, t("11:00"))!!))
    }

    @Test fun previousDayReminderOnceAndStaleEvents() {
        val state = State(plan = p.copy(startMinute = 5, leadMinutes = 17))
        val now = t("23:48")
        val next = CalendarRules.upcoming(state, now)!!
        val reminder = Change.Remind(next.id, now.wall)
        assertEquals(now.wall, CalendarRules.reminder(state.plan, next))
        val first = Rules.decide(state, now, reminder)
        assertTrue(first.notify)
        assertFalse(Rules.decide(first.state, now, reminder).notify)
        assertFalse(Rules.decide(state, t("23:49"), reminder).notify)
        assertFalse(Rules.decide(s, now, reminder).notify)
    }

    @Test fun zoneAndClockChanges() {
        val now = t("07:20").copy(boot = 4, elapsed = 100)
        val locked = Rules.settle(s, now)
        val moved = now.copy(zone = ZoneId.of("Europe/Paris"))
        assertEquals(locked.active, Rules.settle(locked, moved).active)
        val expired = Rules.settle(locked, now.copy(elapsed = 3_600_101))
        assertNull(expired.active)
        assertNull(Rules.settle(expired, now).active)
        assertNull(locked.restriction(t("08:20")))
        assertNull(Rules.settle(locked, t("00:20")).active)
    }

    @Test fun daylightSavingGapAndOverlap() {
        val zone = ZoneId.of("America/New_York")
        val gap = t("00:00", "2026-03-08", zone)
        val shifted = CalendarRules.on(p.copy(startMinute = 150), gap.day, zone)!!
        assertEquals(t("03:30", "2026-03-08", zone).wall, shifted.start)
        assertNull(CalendarRules.on(p.copy(startMinute = 150, endMinute = 190), gap.day, zone))
        val fall = t("00:00", "2026-11-01", zone)
        assertEquals(fall.wall + 3_600_000, CalendarRules.next(p, fall)!!.start)
    }

    @Test fun trialIsIsolatedAndPreempted() {
        val test = Change.Trial("other")
        assertNull(run(s, "00:58", test).test)
        val running = run(s, "10:00", test)
        assertNull(running.restriction(t("10:00:59")))
        assertEquals(setOf("other"), running.restriction(t("10:02"))!!.packages)
        assertNull(run(running, "10:03").test)
        val cancelled = run(running, "10:01", Change.CancelTrial)
        assertEquals(s, cancelled.copy(tests = emptyMap()))
        assertNull(cancelled.restriction(t("10:02")))
        val overlap = run(running, "10:01", Change.Save(p.copy(startMinute = 600, endMinute = 720), Choice.NOW))
        assertNull(overlap.test)
        assertNotNull(overlap.active)
    }

    @Test fun trialOutcomesAreIndependentAndStaleCallbacksCannotRewriteResults() {
        val scheduled = run(s, "10:00", Change.Trial("other"))
        val id = scheduled.test!!.id
        fun event(type: String) = Change.Note(id, Evidence(t("10:01").wall, "other", type, "result"))
        val media = run(scheduled, "10:01", event("媒体"))
        val both = run(media, "10:01", event("前台"))
        assertEquals(setOf("前台", "媒体", "定时"), both.testResults("other").map { it.kind }.toSet())
        val cleared = run(both, "10:02", Change.Clear)
        assertEquals(both.test, cleared.test)
        assertTrue(run(cleared, "10:03", event("媒体")).tests.isEmpty())
    }

    @Test fun distinguishLateWakeFromMissedWindowAndNeverExtendTrial() {
        val waiting = run(s, "10:00", Change.Trial("other"))
        val late = run(waiting, "10:01:17")
        val result = late.testResults("other").single()
        assertTrue(result.result.contains("17 秒"))
        assertEquals(result, run(late, "10:02").testResults("other").single())
        assertNull(late.restriction(t("10:03")))
        val missed = run(waiting, "10:04")
        assertNull(missed.test)
        assertTrue(missed.testResults("other").single().result.contains("错过"))
        assertTrue(run(waiting, "10:00:30", Change.CancelTrial).tests.isEmpty())
    }

    @Test fun eventOrderDoesNotChangeTheFrozenPlan() {
        val update = Change.Save(p.copy(packages = setOf("future")))
        val changes = listOf(Change.Refresh, update, Change.Save(p.copy(enabled = false)), Change.CancelTrial)
        for (i in changes.indices) for (j in changes.indices) {
            val ordered = changes.toMutableList().apply { java.util.Collections.swap(this, i, j) }
            val state = ordered.fold(s) { acc, command -> run(acc, "01:00", command) }
            assertEquals(p.packages, state.active!!.packages)
            assertEquals(t("08:20").wall, state.active!!.end)
            assertEquals(setOf("future"), state.plan.packages)
        }
    }

    @Test fun diagnosticsAreBoundedAndNeverUnlock() {
        var state = run(s, "05:00", Change.Logging(true))
        val item = Evidence(t("05:00").wall, "video", "media", "paused")
        val note = Change.Note(state.active!!.id, item)
        repeat(210) { state = run(state, "05:00", note) }
        assertEquals(200, state.records.size)
        assertEquals(state.active, run(state, "05:00", Change.Clear).active)
        assertNull(run(state, "08:20", note).active)
        assertTrue(Rules.settle(state, t("10:00", "2026-12-23")).records.isEmpty())
    }
}
