package com.knj.keyweave.tourbox

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import java.io.Closeable
import java.io.IOException

internal class TourBoxUsbPort private constructor(
    private val connection: UsbDeviceConnection,
    private val control: UsbInterface,
    private val data: UsbInterface,
    private val input: UsbEndpoint,
    private val output: UsbEndpoint,
) : Closeable {
    private fun configure() {
        // 115200 baud, one stop bit, no parity, 8 data bits (CDC SET_LINE_CODING).
        val lineCoding = byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0x00, 0x00, 0x08)
        if (!controlTransfer(0x20, 0, lineCoding)) Log.d(TAG, "TourBox USB line coding was declined")
        // Some Elite firmware stalls SET_CONTROL_LINE_STATE. Bulk I/O is still available.
        if (!controlTransfer(0x22, 0x03)) Log.d(TAG, "TourBox USB DTR/RTS was declined")
    }

    private fun controlTransfer(request: Int, value: Int, payload: ByteArray? = null): Boolean {
        val length = payload?.size ?: 0
        val transferred = connection.controlTransfer(0x21, request, value, control.id, payload, length, WRITE_TIMEOUT_MS)
        return transferred == length
    }

    fun read(buffer: ByteArray, timeoutMillis: Int = 100): Int =
        connection.bulkTransfer(input, buffer, buffer.size, timeoutMillis)

    fun write(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val written = connection.bulkTransfer(output, bytes, offset, bytes.size - offset, WRITE_TIMEOUT_MS)
            if (written <= 0) throw IOException("向 TourBox 写入 USB 数据失败，请重新插拔后重试")
            offset += written
        }
    }

    override fun close() {
        try {
            connection.releaseInterface(data)
            connection.releaseInterface(control)
        } finally {
            connection.close()
        }
    }

    companion object {
        private const val TAG = "TourBoxUsb"
        private const val WRITE_TIMEOUT_MS = 500

        fun matches(device: UsbDevice): Boolean {
            val interfaces = List(device.interfaceCount, device::getInterface)
            val control = interfaces.any {
                it.interfaceClass == UsbConstants.USB_CLASS_COMM && it.interfaceSubclass == 2
            }
            val data = interfaces.any { iface ->
                val endpoints = List(iface.endpointCount, iface::getEndpoint)
                    .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
                iface.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA &&
                    endpoints.any { it.direction == UsbConstants.USB_DIR_IN } &&
                    endpoints.any { it.direction == UsbConstants.USB_DIR_OUT }
            }
            return TourBoxDeviceIdentity.matchesUsb(device.vendorId, device.productId,
                device.manufacturerName, device.productName, control && data)
        }

        fun open(manager: UsbManager, device: UsbDevice): TourBoxUsbPort {
            val interfaces = List(device.interfaceCount, device::getInterface)
            val control = interfaces.firstOrNull {
                it.interfaceClass == UsbConstants.USB_CLASS_COMM && it.interfaceSubclass == 2
            } ?: throw IOException("TourBox 缺少 USB 串口控制接口")
            val data = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
                ?: throw IOException("TourBox 缺少 USB 串口数据接口")
            val endpoints = List(data.endpointCount, data::getEndpoint).filter {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            }
            val input = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
                ?: throw IOException("TourBox 缺少 USB 输入端点")
            val output = endpoints.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
                ?: throw IOException("TourBox 缺少 USB 输出端点")
            val connection = manager.openDevice(device)
                ?: throw IOException("无法打开 TourBox USB 设备，请重新授权或插拔后重试")
            var controlClaimed = false
            var dataClaimed = false
            try {
                // Android may bind a kernel serial driver to NEO's CDC interfaces.
                // Detach that driver so this connection can read and write the endpoints.
                controlClaimed = connection.claimInterface(control, true)
                if (!controlClaimed) throw IOException("无法接管 TourBox USB 串口控制接口，请断开其他应用中的 TourBox 后重试")
                dataClaimed = connection.claimInterface(data, true)
                if (!dataClaimed) throw IOException("无法接管 TourBox USB 串口数据接口，请断开其他应用中的 TourBox 后重试")
                return TourBoxUsbPort(connection, control, data, input, output).apply { configure() }
            } catch (error: Exception) {
                try {
                    if (dataClaimed) connection.releaseInterface(data)
                    if (controlClaimed) connection.releaseInterface(control)
                } finally {
                    connection.close()
                }
                throw error
            }
        }
    }
}
