package com.knj.keyweave.tourbox

import android.bluetooth.BluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TourBoxBleDiagnosticsTest {
    @Test fun shortConnectionsKeepIncreasingDelayAndEventuallyStop() {
        var attempts = 0
        for (delay in listOf(2_000L, 5_000L, 12_000L, 25_000L, 60_000L)) {
            assertEquals(delay, TourBoxReconnect.delayMillis(attempts))
            attempts = TourBoxReconnect.attemptsAfterDisconnect(attempts + 1, 1_000L)
        }
        assertNull(TourBoxReconnect.delayMillis(attempts))
        assertEquals(0, TourBoxReconnect.attemptsAfterDisconnect(attempts, 15_000L))
    }

    @Test fun pairedKeyboardDoesNotImplySubscriptionAndAuthenticationStopsRetries() {
        val report = TourBoxBleDiagnostics(
            model = "TourBox Lite", bond = BluetoothDevice.BOND_BONDED, stage = "订阅输入通知",
            service = "已发现", commands = "已发送", error = "订阅输入通知，状态 5", retryPaused = true,
        ).summary(keyboardPresent = true, connected = false, reconnect = "已启用")
        for (expected in listOf(
            "系统 TourBox 键盘 · 已识别", "已配对", "GATT · 未就绪", "FFF0 服务 · 已发现",
            "FFF2 初始化 · 已发送", "FFF1 输入通知 · 未订阅", "状态 5", "自动重连 · 已暂停",
        )) assertTrue(report, expected in report)
    }
}
