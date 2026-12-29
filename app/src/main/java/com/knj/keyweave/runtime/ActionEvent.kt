package com.knj.keyweave.runtime

import com.knj.keyweave.model.ActionFeedbackSettings
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.UsageRecord
import java.util.Locale

private val feedbackWhitespace = Regex("\\s+")

internal fun buildActionFeedbackText(
    settings: ActionFeedbackSettings,
    successful: Boolean,
    result: String,
    actionName: String,
    shortcut: String?,
    feedbackLabel: String?,
): String {
    if (!successful || result == "PockRef 已执行") return result

    val labels = buildList {
        if (settings.showActionName) add(feedbackLabel?.trim()?.takeIf { it.isNotEmpty() } ?: actionName)
        if (settings.showShortcut) shortcut?.let { add(it) }
    }.map(String::trim).filter(String::isNotEmpty)

    val seen = mutableSetOf<String>()
    return labels.filter { label ->
        val key = label.replace(feedbackWhitespace, " ").lowercase(Locale.ROOT)
        seen.add(key)
    }.joinToString(" · ")
}

internal data class ActionEvent(
    val usage: UsageRecord,
    val actionName: String,
    val shortcut: String?,
    val result: String,
    val targetPackage: String?,
)

internal data class ActionTelemetry(
    val device: DeviceIdentity,
    val control: InputControl,
    val gesture: String,
    val rule: Rule?,
    val targetPackage: String?,
    val actionLabel: String? = null,
)
