package io.github.jhonfu.daodian.domain

import io.github.jhonfu.daodian.domain.CalendarRules.current
import io.github.jhonfu.daodian.domain.CalendarRules.upcoming

enum class Choice { ASK, NOW, NEXT }
sealed interface Change {
    data class Save(val draft: Plan, val choice: Choice = Choice.ASK) : Change
    data class Trial(val target: String) : Change
    data object CancelTrial : Change
    data object Clear : Change
    data class Logging(val enabled: Boolean) : Change
    data class KeepCard(val enabled: Boolean) : Change
    data class HideFromRecents(val enabled: Boolean) : Change
    data class Note(val id: String, val evidence: Evidence) : Change
    data class Greet(val id: String) : Change
    data class Remind(val id: String, val due: Long) : Change
    data object Refresh : Change
}

data class Decision(val state: State, val error: String? = null, val notify: Boolean = false)

object Rules {
    private const val WEEK = 7 * 86_400_000L

    fun settle(input: State, t: Moment): State {
        var s = input
        val active = s.active
        if (active != null && !active.live(t)) {
            // Never recreate an ended window after a clock rollback or zone change.
            s = s.copy(active = null, lastEnded = active.id,
                plan = s.plan.copy(effectiveFrom = maxOf(s.plan.effectiveFrom, active.end)))
        }
        if (s.active == null && s.plan.enabled) {
            val now = current(s.plan, t)
            if (now != null && now.id != s.lastEnded) {
                s = s.copy(active = now.copy(boot = t.boot, elapsedEnd = t.elapsed + (now.end - t.wall)))
            }
        }
        s.test?.let { trial ->
            val next = upcoming(s, t)
            val conflict = s.active != null || (next != null && next.start < trial.end)
            if (conflict || trial.start - t.wall > 60_000L) {
                s = s.copy(test = null)
            } else if (t.wall >= trial.end) {
                if (trial.observedAt == null && s.testResults(trial.target).isEmpty()) {
                    s = s.withTiming(trial, t, "错过整个测试时段，请检查精确定时和后台限制")
                }
                s = s.copy(test = null)
            } else if (t.wall >= trial.start && trial.observedAt == null) {
                val late = t.wall - trial.start
                val timing = if (late < 2_000) "已按时触发" else "延迟 ${late / 1_000} 秒触发，请检查精确定时和后台限制"
                s = s.withTiming(trial, t, timing).copy(test = trial.copy(observedAt = t.wall))
            }
        }
        if (s.records.isNotEmpty() && s.records.any { it.time < t.wall - WEEK || it.time > t.wall }) {
            s = s.copy(records = s.records.filter { it.time in t.wall - WEEK..t.wall }.takeLast(200))
        }
        return s
    }

    private fun State.withTiming(trial: TestRun, t: Moment, result: String): State {
        val item = Evidence(t.wall, trial.target, "定时", result)
        return copy(tests = tests + ("${trial.target}:${item.kind}" to item))
    }

    fun decide(input: State, t: Moment, change: Change): Decision {
        val s = settle(input, t)
        fun reject(message: String) = Decision(s, message)
        val result = when (change) {
            is Change.Save -> {
                val draft = change.draft
                if (draft.revision != s.plan.revision) return reject("计划已更新，请重新打开编辑页")
                if (s.active != null && !draft.enabled) return reject("本次规则已固定，结束后才能关闭")
                draft.error()?.let { return reject(it) }
                var plan = draft.copy(revision = s.plan.revision + 1, effectiveFrom = s.active?.end ?: 0L)
                if (plan.enabled && s.active == null && current(plan, t) != null) {
                    when (change.choice) {
                        Choice.ASK -> return reject("当前已在时段内，请选择开始方式")
                        Choice.NEXT -> plan = plan.copy(effectiveFrom = t.wall + 1)
                        Choice.NOW -> Unit
                    }
                }
                s.copy(plan = plan, damaged = false)
            }
            is Change.Trial -> {
                if (s.test != null || s.active != null || (upcoming(s, t)?.start ?: Long.MAX_VALUE) < t.wall + 180_000) {
                    return reject("与正式计划或已有测试冲突，请稍后再试")
                }
                if (change.target.isBlank()) return reject("请先选择测试应用")
                s.copy(test = TestRun(change.target, t.wall + 60_000, t.wall + 180_000),
                    tests = s.tests.filterValues { it.target != change.target })
            }
            Change.CancelTrial -> s.copy(test = null)
            Change.Clear -> s.copy(records = emptyList(), tests = emptyMap())
            is Change.Logging -> s.copy(diagnostics = change.enabled)
            is Change.KeepCard -> s.copy(keepCard = change.enabled)
            is Change.HideFromRecents -> s.copy(hideFromRecents = change.enabled)
            is Change.Note -> {
                val r = s.restriction(t) ?: return Decision(s)
                val item = change.evidence
                if (r.id != change.id || item.target !in r.packages) return Decision(s)
                val tests = if (r.testing) s.tests + ("${item.target}:${item.kind}" to item) else s.tests
                s.copy(tests = tests, records = if (s.diagnostics) (s.records + item).takeLast(200) else s.records)
            }
            is Change.Greet -> {
                if (s.active?.id != change.id || s.greeted == change.id) return Decision(s)
                return Decision(s.copy(greeted = change.id), notify = true)
            }
            is Change.Remind -> {
                val next = upcoming(s, t) ?: return Decision(s)
                if (s.active != null || next.id != change.id || s.reminded == change.id ||
                    CalendarRules.reminder(s.plan, next) != change.due ||
                    t.wall !in change.due until change.due + 30_000L) return Decision(s)
                return Decision(s.copy(reminded = change.id), notify = true)
            }
            Change.Refresh -> s
        }
        return Decision(settle(result, t))
    }
}
