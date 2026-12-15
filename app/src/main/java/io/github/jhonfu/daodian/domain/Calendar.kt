package io.github.jhonfu.daodian.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

@Serializable
data class Plan(
    val enabled: Boolean = false,
    val revision: Long = 0,
    val startMinute: Int = 60,
    val endMinute: Int = 500,
    val leadMinutes: Int = 5,
    val packages: Set<String> = emptySet(),
    val effectiveFrom: Long = 0,
) {
    val duration get() = (endMinute - startMinute + 1440) % 1440
    fun error(): String? = when {
        startMinute !in 0..1439 || endMinute !in 0..1439 -> "请使用 00:00 至 23:59 的时间"
        startMinute == endMinute -> "开始和恢复时间不能相同"
        leadMinutes !in 0 until (1440 - duration) -> "提前量须小于 ${1440 - duration} 分钟，或关闭提醒"
        enabled && packages.isEmpty() -> "请先选择至少一个限制应用"
        else -> null
    }
}

@Serializable
data class Occurrence(
    val id: String,
    val sourceRevision: Long,
    val start: Long,
    val end: Long,
    val zoneId: String,
    val packages: Set<String>,
    val boot: Int = -1,
    val elapsedEnd: Long = Long.MAX_VALUE,
) {
    fun live(t: Moment) = t.wall in start until end &&
        (boot < 0 || boot != t.boot || t.elapsed < elapsedEnd)
}

@Serializable
data class TestRun(val target: String, val start: Long, val end: Long, val observedAt: Long? = null) {
    val id get() = "test-$start"
}

@Serializable
data class Evidence(val time: Long, val target: String, val kind: String, val result: String)

enum class CardMode { REMOVE, KEEP, HIDE }

@Serializable
data class State(
    val schema: Int = 1,
    val plan: Plan = Plan(),
    val active: Occurrence? = null,
    val test: TestRun? = null,
    val lastEnded: String? = null,
    val reminded: String? = null,
    val greeted: String? = null,
    val damaged: Boolean = false,
    val diagnostics: Boolean = false,
    val records: List<Evidence> = emptyList(),
    val tests: Map<String, Evidence> = emptyMap(),
    val keepCard: Boolean = false,
    val hideFromRecents: Boolean = false,
) {
    // Retain the previous exit choice when the user temporarily hides the card.
    val cardMode get() = when {
        hideFromRecents -> CardMode.HIDE
        keepCard -> CardMode.KEEP
        else -> CardMode.REMOVE
    }

    fun testResults(pkg: String) = tests.values.filter { it.target == pkg }.sortedBy { it.kind }
    val testedPackages get() = tests.values.map { it.target }.toSet()

    fun restriction(t: Moment): Restriction? {
        active?.let { return if (it.live(t)) Restriction(it.id, it.end, it.packages, false) else null }
        return test?.takeIf { t.wall in it.start until it.end }?.let {
            Restriction(it.id, it.end, setOf(it.target), true)
        }
    }
}

data class Restriction(val id: String, val end: Long, val packages: Set<String>, val testing: Boolean)

data class Moment(val wall: Long, val zone: ZoneId, val elapsed: Long = 0, val boot: Int = -1) {
    val day: LocalDate get() = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()
}

object CalendarRules {
    // atZone shifts gaps forward and picks the earlier offset for an overlap.
    fun on(plan: Plan, day: LocalDate, zone: ZoneId): Occurrence? {
        fun local(d: LocalDate, minute: Int) = d.atTime(minute / 60, minute % 60)
            .atZone(zone).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
        val start = local(day, plan.startMinute)
        val end = local(if (plan.endMinute < plan.startMinute) day.plusDays(1) else day, plan.endMinute)
        if (end <= start) return null
        return Occurrence("${plan.revision}:$day", plan.revision, start, end, zone.id, plan.packages)
    }

    fun current(plan: Plan, t: Moment): Occurrence? = sequenceOf(t.day.minusDays(1), t.day)
        .mapNotNull { on(plan, it, t.zone) }
        .firstOrNull { it.start >= plan.effectiveFrom && it.live(t) }

    fun next(plan: Plan, t: Moment, after: Long = 0): Occurrence? {
        if (plan.error() != null) return null
        val lower = maxOf(t.wall + 1, plan.effectiveFrom, after)
        val day = Instant.ofEpochMilli(lower).atZone(t.zone).toLocalDate()
        return (0L..3L).asSequence().mapNotNull { on(plan, day.plusDays(it), t.zone) }
            .firstOrNull { it.start >= lower }
    }

    fun upcoming(state: State, t: Moment) = if (state.plan.enabled) {
        next(state.plan, t, state.active?.end ?: 0)
    } else null

    fun reminder(plan: Plan, next: Occurrence): Long? = if (plan.leadMinutes > 0) {
        next.start - plan.leadMinutes * 60_000L
    } else null
}
