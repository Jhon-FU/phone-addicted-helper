package io.github.jhonfu.daodian.media

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** One bounded recovery per disconnect or cold start, including starts with no disconnect callback. */
internal class ListenerRecovery(
    private val eligible: () -> Boolean,
    private val request: () -> Unit,
    private val finished: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var nextAutomatic = 0L
    private var attempts = 0
    var pending = false
        private set

    fun sync(needed: Boolean, manual: Boolean = false) {
        if (!needed) {
            handler.removeCallbacksAndMessages(null)
            pending = false
            nextAutomatic = 0
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (pending || (!manual && now < nextAutomatic)) return
        nextAutomatic = now + 60_000L
        pending = true
        attempts = 0
        // Allow a normal system bind to arrive first. Re-read the grant on every attempt.
        handler.postDelayed(::step, 500L)
    }

    private fun step() {
        if (!pending) return
        if (attempts == 2 || !eligible()) {
            pending = false
            finished()
            return
        }
        attempts++
        try {
            request()
        } catch (_: SecurityException) {
            pending = false
            finished()
            return
        } catch (_: RuntimeException) { /* A transient system failure gets the same bounded retry. */ }
        if (pending) handler.postDelayed(::step, 2_500L)
    }
}
