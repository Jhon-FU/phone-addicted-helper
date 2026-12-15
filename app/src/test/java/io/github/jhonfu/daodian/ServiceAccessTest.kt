package io.github.jhonfu.daodian

import android.content.ComponentName
import android.os.Looper
import io.github.jhonfu.daodian.enforcement.*
import io.github.jhonfu.daodian.media.ListenerRecovery
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceAccessTest {
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun parsesOnlyOurExactComponentIncludingShortNames() {
        val component = ComponentName("example.app", "example.app.Window")
        assertEquals(true, listed("x/.Other:example.app/.Window", component))
        assertEquals(true, listed("example.app/example.app.Window:x/.Other", component))
        assertEquals(false, listed("bad:example.app/.Window2:other/example.app.Window", component))
        assertNull(listed(null, component))
    }

    @Test fun unboundUnreadableAndDisabledAreDifferent() {
        assertEquals(Grant.ENABLED, windowGrant(true, false))
        assertEquals(Grant.ENABLED, windowGrant(true, null))
        assertEquals(Grant.ENABLED, windowGrant(null, true))
        assertEquals(Grant.UNKNOWN, windowGrant(null, false))
        assertEquals(Grant.UNKNOWN, windowGrant(null, null))
        assertEquals(Grant.NOT_LISTED, windowGrant(false, false))
        assertFalse(Health(windowGrant = Grant.ENABLED).window)
    }

    @Test fun mediaDuringColdBindNeedsAffirmativePermission() {
        assertTrue(canQuerySessions(Grant.ENABLED, false))
        assertFalse(canQuerySessions(Grant.UNKNOWN, false))
        assertFalse(canQuerySessions(Grant.NOT_LISTED, true))
        assertFalse(canQuerySessions(Grant.NOT_LISTED, false))
    }

    @Test fun coldStartCoalescesChecksAndBoundsRetriesWithoutDisconnectCallback() {
        var count = 0
        var finished = 0
        val recovery = ListenerRecovery({ true }, { count++ }, { finished++ })
        repeat(8) { recovery.sync(true) }
        advance(499)
        assertEquals(0, count)
        advance(1000)
        recovery.sync(true, manual = true)
        assertEquals(1, count)
        advance(5000)
        assertEquals(2, count)
        assertEquals(1, finished)
        assertFalse(recovery.pending)
        recovery.sync(true)
        advance(5000)
        assertEquals(2, count)
        recovery.sync(true, manual = true)
        advance(600)
        assertEquals(3, count)
        recovery.sync(false)
        advance(90_000)
        assertEquals(3, count)
    }

    @Test fun reconnectAndGrantWithdrawalCancelQueuedWork() {
        var granted = true
        var count = 0
        val recovery = ListenerRecovery({ granted }, { count++ }, {})
        recovery.sync(true)
        recovery.sync(false)
        advance(10_000)
        assertEquals(0, count)
        recovery.sync(true)
        advance(600)
        granted = false
        advance(10_000)
        assertEquals(1, count)
        assertFalse(recovery.pending)
    }

    @Test fun platformDenialEndsTheAttemptWithoutLooping() {
        var count = 0
        val recovery = ListenerRecovery({ true }, { count++; throw SecurityException() }, {})
        recovery.sync(true)
        advance(120_000)
        assertEquals(1, count)
        assertFalse(recovery.pending)
    }
}
