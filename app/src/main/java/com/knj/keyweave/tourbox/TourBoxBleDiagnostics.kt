package com.knj.keyweave.tourbox

import android.bluetooth.BluetoothDevice

/** One attempt only. Preserve the last completed steps when the client closes. */
data class TourBoxBleDiagnostics(
    val model: String = "TourBox",
    val bond: Int = BluetoothDevice.ERROR,
    val stage: String = "未发起连接",
    val service: String = "未读取",
    val commands: String = "未写入",
    val notifications: String = "未订阅",
    val error: String? = null,
    val retrySeconds: Long? = null,
    val retryPaused: Boolean = false,
    val retrying: Boolean = false,
) {
    fun summary(keyboardPresent: Boolean, connected: Boolean, reconnect: String): String = buildString {
        val pairing = when (bond) {
            BluetoothDevice.BOND_NONE -> "未配对"
            BluetoothDevice.BOND_BONDING -> "配对中"
            BluetoothDevice.BOND_BONDED -> "已配对"
            else -> "未知"
        }
        appendLine(model)
        appendLine("系统 TourBox 键盘 · " + if (keyboardPresent) "已识别" else "未检测到")
        appendLine("系统配对（最近状态） · $pairing")
        appendLine("蓝牙专用通道 GATT · " + if (connected) "已就绪" else "未就绪")
        appendLine("最近阶段 · $stage")
        appendLine("FFF0 服务 · $service")
        appendLine("FFF2 初始化 · $commands")
        appendLine("FFF1 输入通知 · $notifications")
        error?.let { appendLine("最近错误 · $it") }
        val retryStatus = when {
            retrySeconds != null -> "等待重试（间隔 $retrySeconds 秒）"
            retrying -> "正在重试"
            retryPaused -> "已暂停，请手动连接"
            else -> reconnect
        }
        append("自动重连 · $retryStatus")
    }
}

internal object TourBoxReconnect {
    // Avoid a fast loop when a peripheral disconnects immediately after subscription.
    private val delays = longArrayOf(2_000, 5_000, 12_000, 25_000, 60_000)

    fun delayMillis(attempts: Int): Long? = delays.getOrNull(attempts)

    fun attemptsAfterDisconnect(attempts: Int, readyDurationMs: Long): Int =
        if (readyDurationMs >= 15_000) 0 else attempts
}
