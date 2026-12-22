package com.knj.keyweave.protocol

internal enum class UsbReportKind { INPUT, OUTPUT, FEATURE }

internal data class UsbReportKey(val kind: UsbReportKind, val id: Int)

internal data class UsbField(
    val offset: Int,
    val width: Int,
    val count: Int,
    val flags: Int,
    val signed: Boolean,
    val page: Int,
    val usages: List<LongRange>,
) {
    fun usage(index: Int): Long? {
        var remaining = index.toLong()
        for (range in usages) {
            if (remaining <= range.last - range.first) return range.first + remaining
            remaining -= range.last - range.first + 1
        }
        return usages.lastOrNull()?.last
    }
}

internal data class UsbReportLayout(val bits: Int, val fields: List<UsbField>) {
    val bytes get() = (bits + 7) / 8
}

private data class Globals(
    var page: Int = 0,
    var width: Int = 0,
    var count: Int = 0,
    var id: Int = 0,
    var signed: Boolean = false,
)

private fun Long.usageLabel() = "%04X/%04X".format(this ushr 16, this and 0xffff)

/** Offsets exclude the optional ID byte. Arrays show raw selectors, variables show page/usage.
 * Units, physical scaling, delimiters and vendor-specific field meanings are not inferred.
 */
internal class UsbReportDescriptor(
    val layouts: Map<UsbReportKey, UsbReportLayout>,
    val applications: List<Long>,
) {
    private val numbered = layouts.keys.any { it.id != 0 }
    val inputBytes = layouts.filterKeys { it.kind == UsbReportKind.INPUT }.values
        .maxOfOrNull { it.bytes + if (numbered) 1 else 0 } ?: 0

    fun summary(): String = buildList {
        applications.take(6).forEach { add("应用 ${it.usageLabel()}") }
        layouts.entries.take(12).forEach { (key, layout) ->
            add("${key.kind} ID=${key.id} ${layout.bits} bit")
        }
        if (layouts.size > 12) add("共 ${layouts.size} 种报告")
    }.joinToString(" · ")

    fun describe(packet: ByteArray): String {
        if (packet.isEmpty()) return "空报告"
        val id = if (numbered) packet[0].toInt() and 255 else 0
        val start = if (numbered) 1 else 0
        val layout = layouts[UsbReportKey(UsbReportKind.INPUT, id)] ?: return "未知输入 ID=$id"
        if (packet.size - start < layout.bytes) return "ID=$id 输入过短，需 ${layout.bytes + start} 字节"
        val values = mutableListOf<String>()
        for (field in layout.fields) {
            if (field.flags and 1 != 0) continue // Constant padding still contributes to offsets.
            if (field.width > 32 || field.flags and 0x100 != 0) {
                values += "原始字段 ${field.width}×${field.count}"
                if (values.size >= 24) break
                continue
            }
            for (index in 0 until field.count) {
                val offset = field.offset + index * field.width
                var value = 0L
                for (bit in 0 until field.width) {
                    val pos = offset + bit
                    val byte = packet[start + pos / 8].toInt()
                    value = value or (((byte shr (pos % 8)) and 1).toLong() shl bit)
                }
                if (field.signed && value >= (1L shl (field.width - 1))) value -= 1L shl field.width
                val label = when {
                    field.flags and 2 == 0 -> "%04X[]".format(field.page)
                    else -> field.usage(index)?.usageLabel() ?: "bit$offset"
                }
                val relative = if (field.flags and 4 != 0) "Δ" else ""
                values += "$label$relative=$value"
                if (values.size >= 24) break
            }
            if (values.size >= 24) break
        }
        return "ID=$id ${values.joinToString(" ")}".trimEnd()
    }
}

internal fun parseUsbReportDescriptor(data: ByteArray): UsbReportDescriptor {
    require(data.size in 1..16384) { "描述符长度无效" }
    val fields = linkedMapOf<UsbReportKey, MutableList<UsbField>>()
    val sizes = mutableMapOf<UsbReportKey, Int>()
    val applications = mutableListOf<Long>()
    val stack = ArrayDeque<Globals>()
    var global = Globals()
    val usages = mutableListOf<LongRange>()
    var minimum: Long? = null
    var depth = 0
    var cursor = 0
    fun next(): Int {
        require(cursor < data.size) { "描述符截断" }
        return data[cursor++].toInt() and 255
    }
    while (cursor < data.size) {
        val prefix = next()
        if (prefix == 0xfe) {
            val length = next()
            next() // Long item tag
            cursor += length
            require(cursor <= data.size) { "长项目截断" }
            continue
        }
        val length = when (val code = prefix and 3) { 3 -> 4; else -> code }
        var value = 0L
        repeat(length) { value = value or (next().toLong() shl (8 * it)) }
        val number = value.toInt()
        val usage = if (length == 4) value else (global.page.toLong() shl 16) or value
        val tag = prefix and 0xfc
        when (tag) {
            0x04 -> global.page = number.also { require(it in 0..65535) }
            0x14 -> global.signed = length > 0 && value >= (1L shl (length * 8 - 1))
            0x74 -> global.width = number
            0x94 -> global.count = number
            0x84 -> global.id = number.also { require(it in 1..255) { "无效报告 ID" } }
            0xa4 -> stack.addLast(global.copy())
            0xb4 -> global = requireNotNull(stack.removeLastOrNull()) { "全局状态栈为空" }
            0x08 -> usages += usage..usage
            0x18 -> minimum = usage
            0x28 -> {
                val first = requireNotNull(minimum)
                require(first <= usage && first shr 16 == usage shr 16) { "无效用途范围" }
                usages += first..usage
                minimum = null
            }
            0xa0 -> {
                if (number == 1) usages.firstOrNull()?.let { applications += it.first }
                depth++
            }
            0xc0 -> require(--depth >= 0) { "集合未配对" }
            0x80, 0x90, 0xb0 -> {
                val kind = when (tag) {
                    0x80 -> UsbReportKind.INPUT
                    0x90 -> UsbReportKind.OUTPUT
                    else -> UsbReportKind.FEATURE
                }
                val key = UsbReportKey(kind, global.id)
                val offset = sizes[key] ?: 0
                val bits = offset + global.width.toLong() * global.count
                require(global.width > 0 && global.count > 0 && bits <= 16384 * 8) { "无效报告长度" }
                fields.getOrPut(key) { mutableListOf() }.add(
                    UsbField(offset, global.width, global.count, number, global.signed, global.page, usages.toList()),
                )
                sizes[key] = bits.toInt()
            }
        }
        if (prefix and 0x0c == 0) {
            usages.clear()
            minimum = null
        }
    }
    require(depth == 0 && stack.isEmpty() && fields.isNotEmpty()) { "报告描述符不完整" }
    require(fields.keys.map { it.id == 0 }.distinct().size == 1) { "混用有编号与无编号报告" }
    return UsbReportDescriptor(fields.mapValues { (key, items) -> UsbReportLayout(sizes.getValue(key), items) }, applications)
}
