package com.knj.keyweave.runtime

import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SendMode

/** Resolve outputs on press and after gesture recognition. */
internal class GestureOutput {
    private val positions = mutableMapOf<Pair<String, String>, Int>()

    fun onPress(connection: String, rule: Rule, doubleCandidate: Boolean = false): OutputAction? = when {
        rule.action is OutputAction.Q36MotionDial || rule.action is OutputAction.GyroMouseDrag ->
            rule.action.takeUnless { doubleCandidate }
        rule.sendMode == SendMode.AB -> rule.action
        rule.action.isContinuousPressOutput() && rule.sendMode == SendMode.ROTATION -> nextRotation(connection, rule)
        rule.action.isContinuousPressOutput() -> rule.action
        else -> null
    }

    fun onGesture(connection: String, rule: Rule): OutputAction? {
        // Motion dials start on press and stop with their physical trigger.
        if (rule.action is OutputAction.Q36MotionDial || rule.action is OutputAction.GyroMouseDrag) return null
        if (rule.sendMode == SendMode.AB) return rule.extraActions.single()
        if (rule.sendMode != SendMode.ROTATION) return rule.action
        return nextRotation(connection, rule)
    }

    fun onTap(connection: String, rule: Rule): List<OutputAction> = buildList {
        onPress(connection, rule)?.let(::add)
        onGesture(connection, rule)?.let(::add)
    }

    private fun nextRotation(connection: String, rule: Rule): OutputAction {
        val key = connection to rule.id
        val index = positions[key] ?: 0
        positions[key] = (index + 1) % (1 + rule.extraActions.size)
        return if (index == 0) rule.action else rule.extraActions[index - 1]
    }

    fun disconnect(connection: String) {
        positions.keys.removeAll { it.first == connection }
    }

    fun clear() = positions.clear()
}
