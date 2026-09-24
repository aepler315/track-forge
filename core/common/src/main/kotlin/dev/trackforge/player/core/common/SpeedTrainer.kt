package dev.trackforge.player.core.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Speed trainer (§8.7 / §11): start % → after [Config.passesPerStep] completed loop
 * (or whole-song) passes, add [Config.incrementPct], until [Config.targetPct].
 *
 * On-complete: STOP pauses transport; CONTINUE holds target % and keeps looping.
 */
object SpeedTrainer {

    const val MIN_PCT = 25
    const val MAX_PCT = 200

    enum class OnComplete { STOP, CONTINUE }

    data class Config(
        val startPct: Int = 70,
        val incrementPct: Int = 2,
        val passesPerStep: Int = 3,
        val targetPct: Int = 100,
        val onComplete: OnComplete = OnComplete.CONTINUE,
    ) {
        fun clamp(): Config {
            val start = startPct.coerceIn(MIN_PCT, MAX_PCT)
            val target = targetPct.coerceIn(MIN_PCT, MAX_PCT)
            var inc = incrementPct.coerceIn(-50, 50)
            val delta = target - start
            if (inc == 0) inc = if (delta >= 0) 2 else -2
            if (delta > 0 && inc < 0) inc = -inc
            if (delta < 0 && inc > 0) inc = -inc
            return copy(
                startPct = start,
                incrementPct = inc,
                passesPerStep = passesPerStep.coerceIn(1, 99),
                targetPct = target,
            )
        }
    }

    data class State(
        val config: Config = Config(),
        val running: Boolean = false,
        val currentPct: Int = 70,
        val passesAtStep: Int = 0,
        val completed: Boolean = false,
    )

    fun start(config: Config = Config()): State {
        val c = config.clamp()
        return State(
            config = c,
            running = true,
            currentPct = c.startPct,
            passesAtStep = 0,
            completed = false,
        )
    }

    fun stop(state: State): State = state.copy(running = false)

    /**
     * One completed pass of the active loop (or the whole song if no loop).
     * After [Config.passesPerStep] passes the tempo steps by [Config.incrementPct].
     */
    fun onPass(state: State): State {
        if (!state.running || state.completed) return state
        val nextPasses = state.passesAtStep + 1
        if (nextPasses < state.config.passesPerStep) {
            return state.copy(passesAtStep = nextPasses)
        }
        val c = state.config
        val proposed = (state.currentPct + c.incrementPct).coerceIn(MIN_PCT, MAX_PCT)
        val reached = if (c.incrementPct >= 0) proposed >= c.targetPct else proposed <= c.targetPct
        if (reached) {
            return state.copy(
                currentPct = c.targetPct,
                passesAtStep = 0,
                completed = true,
                running = c.onComplete == OnComplete.CONTINUE,
            )
        }
        return state.copy(currentPct = proposed, passesAtStep = 0)
    }

    fun parseConfig(raw: String): Config {
        if (raw.isBlank()) return Config()
        return try {
            val obj = Json.parseToJsonElement(raw).jsonObject
            Config(
                startPct = obj["startPct"]?.jsonPrimitive?.intOrNull ?: 70,
                incrementPct = obj["incrementPct"]?.jsonPrimitive?.intOrNull ?: 2,
                passesPerStep = obj["passesPerStep"]?.jsonPrimitive?.intOrNull ?: 3,
                targetPct = obj["targetPct"]?.jsonPrimitive?.intOrNull ?: 100,
                onComplete = when (obj["onComplete"]?.jsonPrimitive?.content?.uppercase()) {
                    "STOP" -> OnComplete.STOP
                    else -> OnComplete.CONTINUE
                },
            ).clamp()
        } catch (_: Exception) {
            Config()
        }
    }

    fun encodeConfig(config: Config): String {
        val c = config.clamp()
        return buildJsonObject {
            put("startPct", c.startPct)
            put("incrementPct", c.incrementPct)
            put("passesPerStep", c.passesPerStep)
            put("targetPct", c.targetPct)
            put("onComplete", c.onComplete.name)
        }.toString()
    }
}
