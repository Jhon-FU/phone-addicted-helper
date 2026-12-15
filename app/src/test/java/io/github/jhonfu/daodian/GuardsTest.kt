package io.github.jhonfu.daodian

import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.data.StateCodec
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GuardsTest {
    private val playing = Sample(Playback.PLAYING, pause = true, stop = true)
    private val targets = setOf("video", "video2")

    @Test fun filterAllLocalTokensIncludingNewOnes() {
        val sessions = mutableListOf("other" to true, "video" to false, "video" to true, "video.fake" to true)
        fun matched() = sessions.filter { matches(it.first, it.second, targets) }
        assertEquals(listOf("video" to true), matched())
        sessions += "video2" to true
        assertEquals(2, matched().size)
        sessions.clear()
        assertTrue(matched().isEmpty())
    }

    @Test fun repeatedPlayAndFallbackAreBounded() {
        val guard = PlaybackGuard()
        assertEquals(Transport.PAUSE, guard.inspect(playing, 0).command)
        assertNull(guard.inspect(playing, 50).command)
        assertEquals(Transport.STOP, guard.inspect(playing, 300).command)
        assertEquals(Outcome.UNRESPONSIVE, guard.inspect(playing, 1000).outcome)
        repeat(100) { assertNull(guard.inspect(playing, 2000L + it).command) }
        assertEquals(Outcome.IDLE, guard.inspect(Sample(Playback.IDLE), 2222).outcome)
        assertEquals(Transport.PAUSE, guard.inspect(playing, 2223).command)
    }

    @Test fun noToggleOrBlindStop() {
        val guard = PlaybackGuard()
        assertNull(guard.inspect(Sample(Playback.UNKNOWN, true), 0).command)
        assertNull(guard.inspect(Sample(Playback.TRANSITION, true), 1).command)
        assertNull(guard.inspect(Sample(Playback.PLAYING), 2).command)
        assertEquals(Transport.STOP, guard.inspect(playing.copy(pause = false), 3).command)
        assertNull(guard.inspect(playing, 900).command)
    }

    @Test fun focusSwitchRearmsWithoutGracePeriod() {
        val guard = FocusGuard()
        assertFalse(guard.observe(null, targets, 12))
        assertTrue(guard.observe("video", targets, 13))
        assertFalse(guard.observe("video", targets, 14))
        assertFalse(guard.observe("wechat", targets, 15))
        assertTrue(guard.observe("video", targets, 16))
        assertTrue(guard.observe("video", targets, 319))
        assertFalse(guard.observe("video", targets, 2000))
        assertFalse(guard.observe("dialer", targets, 2001))
    }

    @Test fun malformedExecutionStateOnlyRecoversADisabledDraft() = runBlocking {
        val data = """{"plan":{"enabled":true,"packages":["video"]},"active":{"invalid":true}}"""
        val state = StateCodec.readFrom(data.byteInputStream())
        assertEquals(setOf("video"), state.plan.packages)
        assertTrue(state.damaged)
        assertFalse(state.plan.enabled)
        assertNull(state.active)
    }

    @Test fun migrationAndRoundTrip() = runBlocking {
        val old = StateCodec.readFrom("""{"schema":0,"plan":{"startMinute":45}}""".byteInputStream())
        assertEquals(1, old.schema)
        assertEquals(45, old.plan.startMinute)
        val frozen = Rules.settle(old.copy(plan = old.plan.copy(enabled = true, packages = targets)),
            Moment(3600_000, java.time.ZoneOffset.UTC))
        val bytes = ByteArrayOutputStream()
        StateCodec.writeTo(frozen, bytes)
        assertEquals(frozen, StateCodec.readFrom(bytes.toByteArray().inputStream()))
    }
}
