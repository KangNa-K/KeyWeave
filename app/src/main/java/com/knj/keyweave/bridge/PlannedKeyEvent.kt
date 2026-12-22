package com.knj.keyweave.bridge

data class PlannedKeyEvent(
    val downTime: Long,
    val eventTime: Long,
    val action: Int,
    val keyCode: Int,
    val metaState: Int,
    val repeatCount: Int = 0,
    val flags: Int = 0,
)
