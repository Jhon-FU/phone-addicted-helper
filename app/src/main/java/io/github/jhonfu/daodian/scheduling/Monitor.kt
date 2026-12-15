package io.github.jhonfu.daodian.scheduling

import io.github.jhonfu.daodian.domain.Moment
import io.github.jhonfu.daodian.domain.State
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MonitorStatus { IDLE, STARTING, RUNNING, UNAVAILABLE }

/** Only the settled, current interval can authorize foreground work. No package names in notifications. */
internal data class Session(
    val id: String,
    val until: Long,
    val testing: Boolean,
    val waiting: Boolean,
    val window: Boolean,
    val media: Boolean,
) {
    companion object {
        fun from(s: State, t: Moment, window: Boolean, media: Boolean): Session? {
            val rule = s.restriction(t)
            if (rule != null) return Session(rule.id, rule.end, rule.testing, false, window, media)
            val trial = s.test ?: return null
            if (s.active != null || trial.start - t.wall !in 1L..60_000L) return null
            return Session(trial.id, trial.start, true, true, window, media)
        }
    }
}

/** Main thread only. The notification and service lifecycle follow one source of truth. */
internal class Monitor(private val start: () -> Boolean, private val report: (MonitorStatus) -> Unit) {
    private val current = MutableStateFlow<Session?>(null)
    val session = current.asStateFlow()
    private var status = MonitorStatus.IDLE
        set(value) { field = value; report(value) }
    private var attached = false

    fun sync(next: Session?, retry: Boolean) {
        val old = current.value
        current.value = next
        when {
            next == null -> status = MonitorStatus.IDLE
            attached -> status = MonitorStatus.RUNNING
            status == MonitorStatus.STARTING -> return
            status == MonitorStatus.UNAVAILABLE && !retry && next.id == old?.id && next.waiting == old.waiting -> return
            else -> {
                status = MonitorStatus.STARTING
                if (!start()) status = MonitorStatus.UNAVAILABLE
            }
        }
    }

    fun connected() {
        attached = true
        if (current.value != null) status = MonitorStatus.RUNNING
    }

    fun disconnected() {
        attached = false
        status = if (current.value == null) MonitorStatus.IDLE else MonitorStatus.UNAVAILABLE
    }
}
