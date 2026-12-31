package com.knj.keyweave.tourbox

import android.bluetooth.BluetoothDevice
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    val notificationCount: Long = 0,
    val recentNotifications: List<String> = emptyList(),
    val learningActive: Boolean = false,
    val learningNotificationCount: Long? = null,
    val learningStatus: String = "尚未开始",
) {
    internal fun recordNotification(
        value: ByteArray,
        events: List<TourBoxControlEvent>?,
        receivedAtMillis: Long = System.currentTimeMillis(),
        hasBattery: Boolean = false,
    ): TourBoxBleDiagnostics {
        val bytes = value.take(MAX_RECORDED_BYTES).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
            .ifEmpty { "空" }
        val truncated = if (value.size > MAX_RECORDED_BYTES) " …（共 ${value.size} 字节）" else ""
        val decoded = if (hasBattery) "设备状态（含电量）" else events?.joinToString(", ") { event ->
            "${event.control.name} ${if (event.pressed) "按下" else "松开"}"
        }?.ifEmpty { "无按下事件" } ?: "含未知输入码，未投递为按键"
        val time = Instant.ofEpochMilli(receivedAtMillis).atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
        val line = "通知 #${notificationCount + 1} · $time · 原始 [$bytes$truncated] · 解码 [$decoded]"
        return copy(
            notificationCount = notificationCount + 1,
            recentNotifications = (recentNotifications + line).takeLast(MAX_RECORDED_NOTIFICATIONS),
            learningNotificationCount = if (learningActive) (learningNotificationCount ?: 0) + 1 else learningNotificationCount,
        )
    }

    internal fun startLearning(): TourBoxBleDiagnostics = copy(
        learningActive = true,
        learningNotificationCount = 0,
        learningStatus = "等待输入（开始时共收到 $notificationCount 包）",
    )

    internal fun finishLearning(result: String): TourBoxBleDiagnostics =
        if (learningActive) copy(learningActive = false, learningStatus = result) else this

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
        appendLine("收到通知包 · $notificationCount")
        appendLine("最近录入 · $learningStatus")
        learningNotificationCount?.let { appendLine("本次录入期间收到通知包 · $it") }
        if (recentNotifications.isEmpty()) {
            appendLine("最近通知 · 暂无")
        } else {
            appendLine("最近通知（最多 $MAX_RECORDED_NOTIFICATIONS 条）")
            recentNotifications.forEach(::appendLine)
        }
        error?.let { appendLine("最近错误 · $it") }
        val retryStatus = when {
            retrySeconds != null -> "等待重试（间隔 $retrySeconds 秒）"
            retrying -> "正在重试"
            retryPaused -> "已暂停，请手动连接"
            else -> reconnect
        }
        append("自动重连 · $retryStatus")
    }

    private companion object {
        const val MAX_RECORDED_BYTES = 48
        const val MAX_RECORDED_NOTIFICATIONS = 12
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}

internal object TourBoxReconnect {
    // Avoid a fast loop when a peripheral disconnects immediately after subscription.
    private val delays = longArrayOf(2_000, 5_000, 12_000, 25_000, 60_000)

    fun delayMillis(attempts: Int): Long? = delays.getOrNull(attempts)

    fun attemptsAfterDisconnect(attempts: Int, readyDurationMs: Long): Int =
        if (readyDurationMs >= 15_000) 0 else attempts
}
