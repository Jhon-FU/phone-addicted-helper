package io.github.jhonfu.daodian

import io.github.jhonfu.daodian.data.StateCodec
import io.github.jhonfu.daodian.domain.*
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CardModeTest {
    private val time = Moment(1_800_000_000_000, ZoneId.of("UTC"))

    @Test fun beta5ChoicesAreRetainedWhileHiddenAndRestoredOnOptOut() = runBlocking {
        for (keep in listOf(false, true)) {
            val old = StateCodec.readFrom("""{"schema":1,"keepCard":$keep}""".byteInputStream())
            assertEquals(if (keep) CardMode.KEEP else CardMode.REMOVE, old.cardMode)
            val hidden = Rules.decide(old, time, Change.HideFromRecents(true)).state
            assertEquals(CardMode.HIDE, hidden.cardMode)
            val data = ByteArrayOutputStream()
            StateCodec.writeTo(hidden, data)
            val restored = StateCodec.readFrom(data.toByteArray().inputStream())
            assertEquals(hidden, restored)
            assertEquals(old, Rules.decide(restored, time, Change.HideFromRecents(false)).state)
        }
    }

    @Test fun changingCardVisibilityDoesNotInterruptATrialOrChangeAFrozenPlan() {
        val trial = Rules.decide(State(), time, Change.Trial("video")).state
        val plan = Plan(enabled = true, packages = setOf("video"), startMinute = 0, endMinute = 1439, leadMinutes = 0)
        val current = Rules.settle(State(plan = plan), time)
        assertNotNull(current.active)
        assertNotNull(trial.test)
        for (state in listOf(current, trial)) {
            val hidden = Rules.decide(state, time, Change.HideFromRecents(true)).state
            assertEquals(state.copy(hideFromRecents = true), hidden)
            assertEquals(state, Rules.decide(hidden, time, Change.HideFromRecents(false)).state)
        }
    }
}
