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

    @Test fun copiedReportContainsRawNotificationsAndDecodedControls() {
        val bytes = byteArrayOf(0x02, 0x82.toByte())
        val events = TourBoxProtocol.decodeNotification(bytes)
        val diagnostics = TourBoxBleDiagnostics().recordNotification(bytes, events)

        val report = diagnostics.summary(keyboardPresent = false, connected = true, reconnect = "已启用")

        assertTrue(report, "收到通知包 · 1" in report)
        assertTrue(report, "原始 [02 82]" in report)
        assertTrue(report, "TOP 按下, TOP 松开" in report)
    }

    @Test fun notificationHistoryKeepsOnlyTheMostRecentTwelvePackets() {
        val diagnostics = (1..15).fold(TourBoxBleDiagnostics()) { current, packet ->
            current.recordNotification(byteArrayOf(packet.toByte()), emptyList())
        }

        assertEquals(15, diagnostics.notificationCount)
        assertEquals(12, diagnostics.recentNotifications.size)
        assertTrue(diagnostics.recentNotifications.first().startsWith("通知 #4"))
        assertTrue(diagnostics.recentNotifications.last().startsWith("通知 #15"))
    }

    @Test fun reportedLitePacketsAreRetainedWithoutFakeButtonLabels() {
        val bytes = "21040e0201040000".hexToByteArray()
        val report = TourBoxBleDiagnostics()
            .recordNotification(bytes, TourBoxProtocol.decodeBleNotification(bytes))
            .summary(keyboardPresent = true, connected = true, reconnect = "已启用")

        assertTrue(report, "原始 [21 04 0E 02 01 04 00 00]" in report)
        assertTrue(report, "含未知输入码，未投递为按键" in report)
        assertTrue(report, "TALL" !in report)
    }

    @Test fun learningCountsOnlyPacketsReceivedDuringThatAttempt() {
        val bytes = "02".hexToByteArray()
        val events = TourBoxProtocol.decodeBleNotification(bytes)
        val diagnostics = TourBoxBleDiagnostics()
            .recordNotification(bytes, events)
            .startLearning()
            .recordNotification(bytes, events)
            .recordNotification(bytes, events)
            .finishLearning("等待 20 秒超时")
            .recordNotification(bytes, events)

        assertEquals(4L, diagnostics.notificationCount)
        assertEquals(2L, diagnostics.learningNotificationCount)
        assertEquals("等待 20 秒超时", diagnostics.learningStatus)
        assertEquals(diagnostics, diagnostics.finishLearning("录入已取消"))
        val nextAttempt = diagnostics.startLearning()
        assertEquals(0L, nextAttempt.learningNotificationCount)
        assertTrue(nextAttempt.learningStatus.contains("开始时共收到 4 包"))
    }
}
