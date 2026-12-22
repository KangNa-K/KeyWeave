package com.knj.keyweave.runtime

import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.UsageRecord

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
