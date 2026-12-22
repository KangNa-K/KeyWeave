package com.knj.keyweave.migration

import com.google.gson.JsonObject
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.MenuEntry
import com.knj.keyweave.model.PendingRule

internal class LegacyMenus(root: JsonObject, private val actions: LegacyActions) {
    val menus = mutableListOf<ActionMenu>()
    val pending = mutableListOf<PendingRule>()
    val notices = mutableListOf<String>()
    private val directions = listOf("UP", "UPPER_RIGHT", "RIGHT", "LOWER_RIGHT", "DOWN", "LOWER_LEFT", "LEFT", "UPPER_LEFT")

    init {
        val source = root.value("customMenus")
        if (source != null && !source.isJsonArray) {
            pending += PendingRule("自定义菜单", "customMenus 应为 JSON 数组", source.toString())
        }
        source?.takeIf { it.isJsonArray }?.asJsonArray?.forEachIndexed { index, raw ->
            try {
                val menu = raw.record("菜单")
                val id = menu.id("id")
                if (menus.any { it.id == id }) unsupported("菜单标识重复")
                val name = menu.id("name")
                val layout = when {
                    menu.flag("toolWheel") -> "TOOL_WHEEL"
                    menu.flag("radial") -> "RADIAL"
                    else -> menu.text("layout") ?: "LIST"
                }
                if (layout !in setOf("LIST", "GRID", "RADIAL", "TOOL_WHEEL")) unsupported("未知菜单布局 $layout")
                val wheel = layout == "TOOL_WHEEL"
                val base = ActionMenu(id, name, wheel, menu.flag("enabled", true), !wheel && !menu.flag("dismissOnExecute", true))
                val extras = menu.records("extraWheelGroups")?.map { it.record("工具轮分组") }.orEmpty()
                val groups = if (wheel) listOf(menu) + extras else listOf(menu)
                if (groups.size > 3) unsupported("工具轮分组过多")
                val names = base.groups.mapIndexed { group, default ->
                    val label = groups.getOrNull(group)?.text(if (group == 0) "wheelGroupName" else "name")
                    label?.takeIf { it.isNotBlank() } ?: default
                }
                val issues = mutableListOf<PendingRule>()
                if (!wheel) extras.forEachIndexed { index, extra ->
                    if ((extra.records("items")?.size() ?: 0) > 0) {
                        issues += PendingRule("$name · 分组 ${index + 2}", "列表无法保留未启用的工具轮分组", extra.toString())
                    }
                }
                val items = groups.flatMapIndexed { group, data -> entries(data, group, wheel, name, issues) }
                if (items.distinctBy { it.id }.size != items.size) unsupported("菜单条目标识重复")
                menus += base.copy(groups = names, items = items)
                pending += issues
                if (layout == "GRID" || layout == "RADIAL") {
                    notices += "「$name」已将${if (layout == "GRID") "双列网格" else "六向滑选"}转换为列表"
                }
            } catch (failure: LegacyRecordException) {
                pending += PendingRule("菜单 ${index + 1}", failure.message.orEmpty(), raw.toString())
            }
        }
    }

    private fun entries(
        data: JsonObject,
        group: Int,
        wheel: Boolean,
        menu: String,
        issues: MutableList<PendingRule>,
    ): List<MenuEntry> {
        val rows = data.records("items")?.map { it.record("菜单条目") }.orEmpty()
        val pins = rows.map { row ->
            if (!wheel) null else (row.text("toolWheelDirection") ?: row.text("radialDirection"))?.let {
                directions.indexOf(it).takeIf { slot -> slot >= 0 } ?: unsupported("未知工具轮方向")
            }
        }
        val fixed = pins.filterNotNull()
        if (wheel && (rows.size > 8 || fixed.distinct().size != fixed.size)) unsupported("工具轮槽位冲突")
        val free = (directions.indices - fixed.toSet()).iterator()
        return rows.mapIndexed { index, row ->
            val slot = if (wheel) group * 8 + (pins[index] ?: free.next()) else null
            val name = row.text("name")?.takeIf(String::isNotBlank) ?: "条目 ${index + 1}"
            val action = try {
                if (row.value("mouseDrag") != null) unsupported("旧菜单的鼠标拖动需要重新配置")
                if (row.value("parameter") != null) unsupported("绘画参数调节需要重新配置")
                val binding = row.child("action") ?: unsupported("条目缺少动作")
                val target = binding.child("target")
                if (target != null && binding.value("action") != null) unsupported("条目包含多个动作")
                actions.output(target?.let(actions::target) ?: binding.value("action") ?: binding)
            } catch (failure: LegacyRecordException) {
                issues += PendingRule("$menu · $name", failure.message.orEmpty(), row.toString())
                null
            }
            MenuEntry(row.id("id"), name, row.text("icon") ?: "KEYBOARD_SHORTCUT", action, row.flag("enabled", true), slot)
        }
    }
}
