package io.github.jhonfu.daodian

import io.github.jhonfu.daodian.data.StateCodec
import io.github.jhonfu.daodian.domain.*
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EntryRuleTest {
    private val plan = Plan(enabled = true, packages = setOf("video", "other"))
    private val saved = State(plan = plan)
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(clock: String) = Moment(LocalDateTime.parse("2026-12-16T$clock").atZone(zone).toInstant().toEpochMilli(), zone)
    private val daily = EntryDecision.Rest(at("08:20").wall, false)

    @Test fun firstTapSettlesBothBoundariesEvenWhenNoAlarmEverFired() {
        assertEquals(EntryDecision.Open, decideEntry(saved, "video", at("00:59:59.999")))
        assertEquals(daily, decideEntry(saved, "video", at("01:00")))
        assertEquals(daily, decideEntry(saved, "video", at("08:19:59.999")))
        assertEquals(EntryDecision.Open, decideEntry(saved, "video", at("08:20")))
    }

    @Test fun coldCrossMidnightEntryRespectsSkipsAndDisabledPlan() {
        val night = plan.copy(startMinute = 1320)
        assertEquals(daily, decideEntry(State(plan = night), "video", at("00:15")))
        val skipped = Rules.decide(State(), at("00:15"), Change.Save(night, Choice.NEXT)).state
        assertEquals(EntryDecision.Open, decideEntry(skipped, "video", at("01:00")))
        assertEquals(EntryDecision.Open, decideEntry(State(plan = plan.copy(enabled = false)), "video", at("01:00")))
    }

    @Test fun changedNextPlanCannotOverrideAFrozenTargetOrExtendItsDeadline() {
        val edited = Rules.decide(saved, at("02:00"), Change.Save(plan.copy(packages = setOf("music")))).state
        assertEquals(daily, decideEntry(edited, "video", at("02:05")))
        assertEquals(EntryDecision.Open, decideEntry(edited, "music", at("02:05")))
        assertEquals(EntryDecision.Unavailable, decideEntry(edited, "video", at("08:20")))
    }

    @Test fun trialOnlyInterceptsItsTargetForTwoMinutesAndRespectsCancel() {
        val trial = Rules.decide(saved, at("12:00"), Change.Trial("video")).state
        assertEquals(EntryDecision.Open, decideEntry(trial, "video", at("12:00:59")))
        assertEquals(EntryDecision.Rest(at("12:03").wall, true), decideEntry(trial, "video", at("12:01")))
        assertEquals(EntryDecision.Open, decideEntry(trial, "other", at("12:01")))
        assertEquals(EntryDecision.Open, decideEntry(trial, "video", at("12:03")))
        val cancelled = Rules.decide(trial, at("12:01"), Change.CancelTrial).state
        assertEquals(EntryDecision.Open, decideEntry(cancelled, "video", at("12:02")))
    }

    @Test fun damagedDataAndStaleOrForeignEntriesNeverRedirect() {
        listOf("", " ", "video2", "android", "other.activity").forEach {
            assertEquals(EntryDecision.Unavailable, decideEntry(saved, it, at("12:00")))
        }
        assertEquals(EntryDecision.Unavailable, decideEntry(saved.copy(damaged = true), "video", at("12:00")))
        assertEquals(EntryDecision.Unavailable, decideEntry(State(), "video", at("12:00")))
    }

    @Test fun restoringOldDataPreservesDefaultExitAndCardChoiceDoesNotChangeThePlan() = runBlocking {
        val previous = StateCodec.readFrom("""{"schema":1,"plan":{"enabled":true,"packages":["video"]}}""".byteInputStream())
        assertFalse(previous.keepCard)
        val frozen = Rules.settle(previous, at("01:00"))
        val retained = Rules.decide(frozen, at("01:15"), Change.KeepCard(true)).state
        assertEquals(frozen.copy(keepCard = true), retained)
        val data = ByteArrayOutputStream()
        StateCodec.writeTo(retained, data)
        val restored = StateCodec.readFrom(data.toByteArray().inputStream())
        assertEquals(retained, restored)
        assertEquals(frozen, Rules.decide(restored, at("01:16"), Change.KeepCard(false)).state)
    }
}
