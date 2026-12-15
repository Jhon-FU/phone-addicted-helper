package io.github.jhonfu.daodian.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import io.github.jhonfu.daodian.domain.Plan
import io.github.jhonfu.daodian.domain.State
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal object StateCodec : Serializer<State> {
    private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    override val defaultValue = State()

    override suspend fun readFrom(input: InputStream): State {
        val text = input.readBytes().decodeToString()
        val decoded = try {
            codec.decodeFromString<State>(text)
        } catch (error: SerializationException) {
            val plan = runCatching {
                val element = codec.parseToJsonElement(text).jsonObject.getValue("plan")
                codec.decodeFromJsonElement<Plan>(element)
            }.getOrNull() ?: throw CorruptionException("计划文件无法读取", error)
            return recover(plan)
        }
        // v0 predates optional test results. The schema defaults fill those fields.
        val state = if (decoded.schema == 0) decoded.copy(schema = 1) else decoded
        val active = state.active
        val trial = state.test
        if (state.schema != 1 || state.plan.error() != null ||
            (active != null && (!state.plan.enabled || active.packages.isEmpty() || active.end <= active.start ||
                active.end - active.start > 48 * 3600_000L)) ||
            (trial != null && (trial.target.isBlank() || trial.end - trial.start != 120_000L))) {
            return recover(state.plan)
        }
        return state
    }

    private fun recover(plan: Plan): State {
        val draft = plan.copy(enabled = false, effectiveFrom = 0, revision = plan.revision.coerceAtLeast(1))
        return State(plan = if (draft.error() == null) draft else Plan(packages = draft.packages, revision = 1),
            damaged = true)
    }

    override suspend fun writeTo(t: State, output: OutputStream) {
        output.write(codec.encodeToString(t).encodeToByteArray())
    }
}

val Context.planStore by dataStore(
    fileName = "plan.json",
    serializer = StateCodec,
    corruptionHandler = ReplaceFileCorruptionHandler { State(damaged = true) },
)
