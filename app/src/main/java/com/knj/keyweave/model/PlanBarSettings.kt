package com.knj.keyweave.model

import kotlinx.serialization.Serializable

@Serializable
data class PlanBarSettings(
    val packageName: String = "",
    val deviceId: String,
    val enabled: Boolean = false,
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val horizontal: Boolean = false,
    val size: PlanBarSize = PlanBarSize.MEDIUM,
    val opacity: Float = .75f,
    val haptics: Boolean = true,
    val collapsed: Boolean = false,
    val portrait: PlanBarPosition = PlanBarPosition(),
    val landscape: PlanBarPosition = PlanBarPosition(),
)

@Serializable
enum class PlanBarSize { SMALL, MEDIUM, LARGE }

@Serializable
data class PlanBarPosition(val end: Boolean = false, val fraction: Float = .5f)

fun PlanBarSettings.positionFor(target: com.knj.keyweave.runtime.WindowTarget?): PlanBarPosition =
    if (target?.layout?.let { it == TouchLayout.PORTRAIT || it == TouchLayout.SPLIT_PORTRAIT } == true) {
        portrait
    } else {
        landscape
    }
