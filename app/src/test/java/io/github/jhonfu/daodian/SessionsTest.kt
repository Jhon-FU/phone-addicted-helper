package io.github.jhonfu.daodian

import android.content.Context
import android.media.AudioAttributes
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.jhonfu.daodian.domain.Outcome
import io.github.jhonfu.daodian.domain.Restriction
import io.github.jhonfu.daodian.enforcement.Grant
import io.github.jhonfu.daodian.enforcement.canQuerySessions
import io.github.jhonfu.daodian.media.Sessions
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.PlaybackInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val manager get() = shadowOf(requireNotNull(context.getSystemService(MediaSessionManager::class.java)))
    private val rule = Restriction("night", Long.MAX_VALUE, setOf("one", "two"), false)
    private fun player(pkg: String, remote: Boolean = false): MediaController {
        val controller = MediaController(context, MediaSession(context, pkg).sessionToken)
        shadowOf(controller).apply {
            setPackageName(pkg)
            setPlaybackInfo(PlaybackInfoBuilder.newBuilder().setAudioAttributes(AudioAttributes.Builder().build())
                .setVolumeType(if (remote) 2 else 1).build())
            setPlaybackState(state(PlaybackState.STATE_PLAYING))
        }
        manager.addController(controller)
        return controller
    }
    private fun state(code: Int) = PlaybackState.Builder().setState(code, 0, 1f)
        .setActions(PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP).build()
    private fun action(c: MediaController) = shadowOf(c.transportControls).lastPerformedAction
    private fun change(c: MediaController, code: Int) {
        shadowOf(c).setPlaybackState(state(code))
        shadowOf(c).executeOnPlaybackStateChanged(state(code))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun controlsOnlyLocalTargetsIncludingLaterSessions() {
        val other = player("other")
        val one = player("one")
        val remote = player("two", remote = true)
        val sessions = Sessions(context, { _, _ -> true }) { _, _, _ -> }
        sessions.bind(rule)
        assertEquals(PlaybackState.ACTION_PAUSE, action(one))
        assertNotEquals(PlaybackState.ACTION_PAUSE, action(other))
        assertNotEquals(PlaybackState.ACTION_PAUSE, action(remote))
        val two = player("two")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(PlaybackState.ACTION_PAUSE, action(two))
        assertEquals(1, shadowOf(one).callbacks.size)
        sessions.bind(null)
        assertTrue(shadowOf(one).callbacks.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(PlaybackState.ACTION_PAUSE, action(one))
    }

    @Test fun pausedSecondarySessionDoesNotHideUnresponsivePlayback() {
        val outcomes = mutableListOf<Outcome>()
        val sessions = Sessions(context, { _, _ -> true }) { _, name, value -> if (name == "one") outcomes += value }
        player("one")
        sessions.bind(rule)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(Outcome.UNRESPONSIVE, outcomes.last())
        val second = player("one")
        change(second, PlaybackState.STATE_PAUSED)
        assertEquals(Outcome.UNRESPONSIVE, outcomes.last())
        sessions.bind(null)
    }

    @Test fun sameTokenResumesAndLateRetryDoesNothing() {
        val outcomes = mutableListOf<Outcome>()
        var allow = true
        val sessions = Sessions(context, { _, _ -> allow }) { _, name, value -> if (name == "one") outcomes += value }
        sessions.bind(rule)
        assertTrue(Outcome.UNAVAILABLE in outcomes)
        val controller = player("one")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        assertEquals(PlaybackState.ACTION_STOP, action(controller))
        change(controller, PlaybackState.STATE_PAUSED)
        assertEquals(Outcome.IDLE, outcomes.last())
        change(controller, PlaybackState.STATE_PLAYING)
        assertEquals(PlaybackState.ACTION_PAUSE, action(controller))
        allow = false
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(PlaybackState.ACTION_PAUSE, action(controller))
        sessions.bind(null)
    }

    @Test fun temporaryIdentityFailureDoesNotConsumePauseOrSendStopFirst() {
        val controller = player("one")
        var allow = false
        val sessions = Sessions(context, { _, _ -> allow }) { _, _, _ -> }
        sessions.bind(rule)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        assertNotEquals(PlaybackState.ACTION_PAUSE, action(controller))
        assertNotEquals(PlaybackState.ACTION_STOP, action(controller))
        allow = true
        sessions.refresh(rule)
        assertEquals(PlaybackState.ACTION_PAUSE, action(controller))
        assertEquals(1, shadowOf(controller).callbacks.size)
        sessions.bind(null)
    }

    @Test fun recheckRestoresMissingListenerAndDetectsDroppedCallback() {
        val controller = player("one")
        shadowOf(controller).setPlaybackState(state(PlaybackState.STATE_PAUSED))
        val sessions = Sessions(context, { _, _ -> true }) { _, _, _ -> }
        sessions.refresh(rule)
        assertEquals(1, shadowOf(controller).callbacks.size)
        shadowOf(controller).setPlaybackState(state(PlaybackState.STATE_PLAYING))
        sessions.refresh(rule)
        assertEquals(PlaybackState.ACTION_PAUSE, action(controller))
        sessions.bind(null)
        assertTrue(shadowOf(controller).callbacks.isEmpty())
    }

    @Test fun enabledListenerCanUseSessionApiWhileDisconnectedButRevocationBlocksResume() {
        val controller = player("one")
        var grant = Grant.ENABLED
        val sessions = Sessions(context, { _, _ ->
            canQuerySessions(grant, connected = false)
        }) { _, _, _ -> }
        sessions.bind(rule)
        assertTrue(sessions.monitoring)
        assertEquals(PlaybackState.ACTION_PAUSE, action(controller))
        grant = Grant.NOT_LISTED
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertNotEquals(PlaybackState.ACTION_STOP, action(controller))
        sessions.bind(null)
        assertFalse(sessions.monitoring)
        assertTrue(shadowOf(controller).callbacks.isEmpty())
    }
}
