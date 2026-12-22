package com.knj.keyweave.protocol

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbRequest
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/** Walk configuration descriptors by interface number, not array index. */
internal fun usbReportLength(raw: ByteArray, interfaceId: Int): Int? {
    var offset = 0
    var selected = false
    fun byte(index: Int) = raw[offset + index].toInt() and 255
    while (offset + 2 <= raw.size) {
        val length = byte(0)
        if (length < 2 || offset + length > raw.size) return null
        when (byte(1)) {
            4 -> selected = length >= 9 && byte(2) == interfaceId && byte(3) == 0 && byte(5) == 3
            0x21 -> if (selected && length >= 9) {
                for (index in 0 until byte(5)) {
                    val pos = 6 + index * 3
                    if (pos + 3 > length) return null
                    if (byte(pos) == 0x22) return byte(pos + 1) or (byte(pos + 2) shl 8)
                }
            }
        }
        offset += length
    }
    return null
}

private fun UsbDeviceConnection.descriptor(id: Int): UsbReportDescriptor {
    val expected = rawDescriptors?.let { usbReportLength(it, id) }
    val length = expected ?: 16384
    require(length in 1..16384) { "描述符长度超出 1–16384 字节" }
    val data = ByteArray(length)
    // Standard GET_DESCRIPTOR(Report), device-to-host, recipient interface.
    val received = controlTransfer(0x81, 0x06, 0x2200, id, data, length, 500)
    require(received > 0 && (expected == null || received == expected)) { "报告描述符读取失败或不完整 ($received)" }
    return parseUsbReportDescriptor(data.copyOf(received))
}

private class InputPipe(
    val label: String,
    val buffer: ByteBuffer,
    val descriptor: UsbReportDescriptor?,
    val decoder: UsbButtons?,
) {
    var nextSample = 0L
}

/** One outstanding interrupt IN per endpoint. Sample at most 20 times/s per pipe for the UI.
 * Raw fallback shows the first 32 bytes. No output reports, feature polling or protocol changes.
 */
internal suspend fun readUsbInterfaces(
    connection: UsbDeviceConnection,
    interfaces: List<UsbInterface>,
    onButton: ((Int, Boolean) -> Unit)?,
    report: suspend (String) -> Unit,
) {
    val direct = onButton != null
    val claimed = mutableListOf<UsbInterface>()
    val descriptors = mutableMapOf<Int, UsbReportDescriptor?>()
    val pipes = mutableMapOf<UsbRequest, InputPipe>()
    try {
        for (usb in interfaces) {
            currentCoroutineContext().ensureActive()
            val label = "接口 ${usb.id}"
            // Boot keyboards and mice are identifiable even when the system owns them.
            if (direct && usb.interfaceSubclass == 1 && usb.interfaceProtocol in 1..2) continue
            check(usb.id !in descriptors) { "$label 编号重复" }
            if (!connection.claimInterface(usb, false)) {
                check(!direct) { "$label 已被占用或不可访问，无法核对全部按钮编号" }
                report("$label 已被占用或不可访问，跳过")
                continue
            }
            claimed += usb
            descriptors[usb.id] = try {
                connection.descriptor(usb.id)
            } catch (failure: RuntimeException) {
                if (!direct) report("$label ${failure.message}，仅显示原始数据")
                null
            }
        }
        val decoders = if (direct) usbButtonPlan(descriptors) else emptyMap()
        for (usb in claimed.toList()) {
            val decoder = decoders[usb.id]
            if (direct && decoder == null) {
                check(connection.releaseInterface(usb)) { "无法释放非按钮接口 ${usb.id}" }
                claimed.remove(usb)
                continue
            }
            val label = "接口 ${usb.id}"
            val descriptor = descriptors[usb.id]
            val endpoints = List(usb.endpointCount) { usb.getEndpoint(it) }.filter {
                it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_INT
            }
            check(!direct || endpoints.size == 1) { "$label 有 ${endpoints.size} 个中断输入端点，直读需要恰好一个" }
            if (descriptor != null && onButton == null) report("$label ${descriptor.summary()}")
            if (endpoints.isEmpty()) report("$label 无中断输入端点")
            for (endpoint in endpoints) {
                currentCoroutineContext().ensureActive()
                val size = maxOf(endpoint.maxPacketSize, descriptor?.inputBytes ?: 0)
                val buffer = ByteBuffer.allocateDirect(size)
                val request = UsbRequest()
                val address = "$label EP %02X".format(endpoint.address)
                val queued = try {
                    request.initialize(connection, endpoint) && request.queue(buffer)
                } catch (_: RuntimeException) {
                    false
                }
                if (queued) {
                    pipes[request] = InputPipe(address, buffer, descriptor, decoder)
                    if (!direct) report("$address 正在监听中断输入")
                } else {
                    request.close()
                    check(!direct) { "$address 无法启动，已取消全部按钮读取" }
                    report("$address 无法启动读取")
                }
            }
        }
        if (pipes.isEmpty()) return report("没有可监听的独立 HID 接口")
        if (direct) {
            val total = decoders.values.sumOf { it.count }
            val skipped = interfaces.size - decoders.size
            report("直读已连接 · ${decoders.size} 个接口 · $total 个独立按钮（原 K 编号） · 跳过 $skipped 个非独立接口")
        }
        while (pipes.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val request = try {
                checkNotNull(connection.requestWait(150)) { "中断输入读取失败" }
            } catch (_: TimeoutException) {
                continue
            }
            val pipe = pipes.getValue(request)
            val buffer = pipe.buffer
            val now = SystemClock.elapsedRealtime()
            val sample = if (buffer.position() > 0 && (onButton != null || now >= pipe.nextSample)) {
                pipe.nextSample = now + 50
                buffer.flip()
                ByteArray(buffer.remaining()).also { buffer.get(it) }
            } else null
            buffer.clear()
            if (!request.queue(buffer)) {
                check(!direct) { "${pipe.label} 读取中断，已停止全部按钮读取" }
                pipes.remove(request)
                request.close()
                report("${pipe.label} 停止读取")
            }
            if (sample != null && onButton != null) {
                val changes = mutableListOf<Pair<Int, Boolean>>()
                checkNotNull(pipe.decoder).accept(sample) { slot, down -> changes += slot to down }
                if (changes.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    changes.forEach { (slot, down) -> onButton(slot, down) }
                }
            } else if (sample != null) {
                val raw = sample.joinToString(" ", limit = 32) { "%02X".format(it) }
                val decoded = pipe.descriptor?.describe(sample).orEmpty()
                report("${pipe.label} ${sample.size} B · $raw $decoded")
            }
        }
    } finally {
        pipes.keys.forEach { runCatching { it.cancel() } }
        pipes.keys.forEach { runCatching { it.close() } }
        claimed.forEach { runCatching { connection.releaseInterface(it) } }
    }
}
