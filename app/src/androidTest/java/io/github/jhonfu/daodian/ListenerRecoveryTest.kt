package io.github.jhonfu.daodian

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jhonfu.daodian.enforcement.Grant
import io.github.jhonfu.daodian.media.ListenerService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in only on a disposable device with notification access already granted to the debug app. */
@RunWith(AndroidJUnit4::class)
class ListenerRecoveryTest {
    @Test fun reconnectAfterSystemUnbind() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("exerciseListener") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "io.github.jhonfu.daodian.debug")
        val engine = context.engine
        runBlocking {
            withTimeout(20_000) { engine.health.first { it.listenerConnected } }
            instrumentation.runOnMainSync {
                // Read our own debug field in the test APK. No release test hook or hidden framework APIs.
                val field = engine.javaClass.getDeclaredField("listener").apply { isAccessible = true }
                (field.get(engine) as ListenerService).requestUnbind()
            }
            val disconnected = withTimeout(15_000) { engine.health.first { !it.listenerConnected } }
            assertEquals(Grant.ENABLED, disconnected.mediaGrant)
            val connected = withTimeout(20_000) { engine.health.first { it.listenerConnected && !it.reconnecting } }
            assertEquals(Grant.ENABLED, connected.mediaGrant)
        }
    }
}
