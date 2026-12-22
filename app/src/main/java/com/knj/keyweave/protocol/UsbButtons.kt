package com.knj.keyweave.protocol

private fun UsbField.hasKeyboardOrMotion(): Boolean {
    if (flags and 1 != 0) return false
    if (usages.isEmpty()) return page == 1 || page == 7
    return usages.any { range ->
        range.first ushr 16 == 7L ||
            (range.first <= 0x10039L && range.last >= 0x10030L) ||
            (range.first <= 0x10046L && range.last >= 0x10040L)
    }
}

/** Only uniquely numbered, absolute one-bit Button usages can identify a control. */
internal class UsbButtons(descriptor: UsbReportDescriptor) {
    private val offsets = mutableMapOf<Int, MutableMap<Int, Int>>()
    private val sizes = mutableMapOf<Int, Int>()
    private val held = mutableSetOf<Int>()
    private val numbered = descriptor.layouts.keys.any { it.id != 0 }
    val slots: Set<Int>
    val count get() = slots.size

    init {
        // The parser records application usages per interface, without field ownership.
        val keyboardOrPointer = descriptor.applications.any {
            it == 0x10001L || it == 0x10002L || it in 0x10006L..0x10008L || it ushr 16 == 7L
        }
        val used = mutableSetOf<Int>()
        for ((key, layout) in descriptor.layouts) {
            if (keyboardOrPointer || key.kind != UsbReportKind.INPUT) continue
            if (layout.fields.any { it.hasKeyboardOrMotion() }) continue
            sizes[key.id] = layout.bytes
            for (field in layout.fields) {
                if (field.width != 1 || field.flags and 0x107 != 2) continue
                for (index in 0 until field.count) {
                    val usage = field.usage(index) ?: continue
                    if (usage !in 0x90001L..0x90080L) continue
                    val slot = usage.toInt() and 0xffff
                    require(used.add(slot)) { "报告含重复按钮编号 K$slot" }
                    offsets.getOrPut(key.id) { mutableMapOf() }[slot] = field.offset + index
                }
            }
        }
        slots = used
    }

    fun accept(packet: ByteArray, emit: (Int, Boolean) -> Unit) {
        if (packet.isEmpty()) return
        val id = if (numbered) packet[0].toInt() and 255 else 0
        val start = if (numbered) 1 else 0
        val buttons = offsets[id] ?: return
        require(packet.size >= start + sizes.getValue(id)) { "USB 按钮报告截断" }
        for ((slot, bit) in buttons) {
            val down = packet[start + bit / 8].toInt() and (1 shl (bit % 8)) != 0
            if (down == (slot in held)) continue
            if (down) held.add(slot) else held.remove(slot)
            emit(slot, down)
        }
    }
}

/** K numbers belong to the device. Report IDs and held state belong to each interface. */
internal fun usbButtonPlan(descriptors: Map<Int, UsbReportDescriptor?>): Map<Int, UsbButtons> {
    val owners = mutableMapOf<Int, Int>()
    val decoders = mutableMapOf<Int, UsbButtons>()
    for ((id, descriptor) in descriptors) {
        requireNotNull(descriptor) { "接口 $id 描述符不可读，无法核对全部按钮编号" }
        val decoder = try {
            UsbButtons(descriptor)
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException("接口 $id ${failure.message}", failure)
        }
        if (decoder.count == 0) continue
        for (slot in decoder.slots) {
            val previous = owners.put(slot, id)
            require(previous == null) { "接口 $previous 和 $id 的按钮编号 K$slot 重复" }
        }
        decoders[id] = decoder
    }
    require(decoders.isNotEmpty()) { "未发现独立 HID Button（K1–K128），已排除键鼠和含轴的报告" }
    return decoders
}
