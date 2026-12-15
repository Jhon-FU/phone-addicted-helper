package io.github.jhonfu.daodian.domain

/** A launcher entry is valid only for a saved target. No service or cached health is needed. */
internal sealed interface EntryDecision {
    data object Open : EntryDecision
    data class Rest(val until: Long, val testing: Boolean) : EntryDecision
    data object Unavailable : EntryDecision
}

internal val State.entryTargets get() = plan.packages + active?.packages.orEmpty()

internal fun decideEntry(state: State, target: String, time: Moment): EntryDecision {
    if (state.damaged || target.isBlank()) return EntryDecision.Unavailable
    // A cold launch can be the first event after the start or end of an interval.
    val settled = Rules.settle(state, time)
    if (target !in settled.entryTargets) return EntryDecision.Unavailable
    val rule = settled.restriction(time)
    return if (rule != null && target in rule.packages) EntryDecision.Rest(rule.end, rule.testing)
    else EntryDecision.Open
}
