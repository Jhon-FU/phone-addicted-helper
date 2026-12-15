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

    fun inspect(sample: Sample, elapsed: Long): Step {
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
            pauseAt = elapsed
            return Step(Outcome.PENDING, Transport.PAUSE)
        }
        if (stopAt == null && sample.stop) {
            stopAt = elapsed
            return Step(Outcome.PENDING, Transport.STOP)
        }
        return Step(if (last != null) Outcome.UNRESPONSIVE else Outcome.UNAVAILABLE)
    }
}

fun matches(packageName: String, local: Boolean, allowed: Set<String>) = local && packageName in allowed

/** Null means uncertain focus. A confirmed departure permits an immediate real re-entry. */
class FocusGuard {
    private var target: String? = null
    private var lastRequest = 0L
    private var count = 0

    fun observe(focus: String?, allowed: Set<String>, elapsed: Long): Boolean {
        if (focus == null) return false
        if (focus != target) {
            target = focus
            count = 0
        }
        if (focus !in allowed || count >= 2 || count > 0 && elapsed - lastRequest < 280) return false
        count++
        lastRequest = elapsed
        return true
    }
}
