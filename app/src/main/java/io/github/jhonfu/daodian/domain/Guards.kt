package io.github.jhonfu.daodian.domain

enum class Playback { PLAYING, IDLE, TRANSITION, UNKNOWN }
enum class Transport { PAUSE, STOP }
enum class Outcome(val text: String) {
    IDLE("播放器报告已暂停或停止"), PENDING("已请求，待确认"),
    WAITING("等待播放状态"), UNAVAILABLE("没有可控会话"), DENIED("未获授权或服务断开"),
    UNRESPONSIVE("请求后仍在播放"), UNKNOWN("无法确认播放状态")
}

data class Sample(val playback: Playback, val pause: Boolean = false, val stop: Boolean = false)
data class Step(val outcome: Outcome, val command: Transport? = null)

/** One instance per session token. Only an observed idle state rearms a continuous play. */
class PlaybackGuard {
    private var pauseAt: Long? = null
    private var stopAt: Long? = null

    fun inspect(sample: Sample, elapsed: Long, canSend: () -> Boolean = { true }): Step {
        when (sample.playback) {
            Playback.IDLE -> {
                pauseAt = null
                stopAt = null
                return Step(Outcome.IDLE)
            }
            Playback.UNKNOWN -> return Step(Outcome.UNKNOWN)
            Playback.TRANSITION -> return Step(Outcome.WAITING)
            Playback.PLAYING -> Unit
        }
        val last = stopAt ?: pauseAt
        if (last != null && elapsed - last < 280) return Step(Outcome.PENDING)
        if (last == null && sample.pause) {
            if (!canSend()) return Step(Outcome.UNAVAILABLE)
            pauseAt = elapsed
            return Step(Outcome.PENDING, Transport.PAUSE)
        }
        if (stopAt == null && sample.stop) {
            if (!canSend()) return Step(Outcome.UNAVAILABLE)
            stopAt = elapsed
            return Step(Outcome.PENDING, Transport.STOP)
        }
        return Step(if (last != null) Outcome.UNRESPONSIVE else Outcome.UNAVAILABLE)
    }
}

fun matches(packageName: String, local: Boolean, allowed: Set<String>) = local && packageName in allowed

data class Foreground(val pkg: String, val windowId: Int)

/** Throttle actual requests, not observations. A lost launcher event must never disarm a rule. */
class FocusGuard {
    private var last: Foreground? = null
    private var nextRequest = 0L

    fun eligible(focus: Foreground?, allowed: Set<String>, elapsed: Long): Boolean {
        if (focus == null) return false
        if (focus != last) last = null
        return focus.pkg in allowed && (last == null || elapsed >= nextRequest)
    }

    fun attempted(focus: Foreground, elapsed: Long) {
        val repeated = last == focus && elapsed - nextRequest < 1_500
        last = focus
        nextRequest = elapsed + if (repeated) 1_200 else 300
    }
}
