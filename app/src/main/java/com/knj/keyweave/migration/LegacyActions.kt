package com.knj.keyweave.migration

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.OutputAction

internal class LegacyActions(private val root: JsonObject) {
    fun output(action: JsonElement): OutputAction {
        val binding = action.record("动作")
        return when (val type = binding.text("type")) {
            null, "shortcut" -> OutputAction.KeyStroke(keys(binding))
            "macro" -> macro(binding)
            "quickAccess" -> unsupported("CSP Companion 快速访问动作需要在新应用中重新配置")
            "multiChannel" -> {
                if (binding.value("quickAccess") != null) {
                    unsupported("多通道动作依赖 CSP Companion，保留完整动作以便确认键盘备选方案")
                }
                val fallback = binding.child("keyboardFallback") ?: unsupported("多通道动作缺少键盘备选动作")
                if (fallback.text("type") !in setOf(null, "shortcut", "macro")) {
                    unsupported("多通道键盘备选动作类型不兼容")
                }
                output(fallback)
            }
            else -> unsupported("不支持的动作类型 $type")
        }
    }

    fun target(target: JsonObject): JsonElement = when (val type = target.id("type")) {
        "undo" -> commandAction(root.child("undoAction"), "撤销")
        "redo" -> commandAction(root.child("redoAction"), "重做")
        "sliderNegative" -> sliderAction("slider", positive = false)
        "sliderPositive" -> sliderAction("slider", positive = true)
        "opacitySliderNegative" -> sliderAction("opacitySlider", positive = false)
        "opacitySliderPositive" -> sliderAction("opacitySlider", positive = true)
        "command" -> {
            val categoryId = target.id("categoryId")
            val commandId = target.id("commandId")
            commandAction(category(target.text("mainControlId"), categoryId)?.findRecord("commands", commandId), commandId)
        }
        "centerShortcut" -> {
            val id = target.id("id")
            commandAction(root.findRecord("centerShortcuts", id), id)
        }
        "paintWorldPro" -> paintWorldAction(target.id("id"))
        "brush" -> brushAction(target.id("profileId"), target.id("brushId"))
        "profile" -> unsupported("目标配置切换依赖 CSPDeck 的画笔库状态")
        "hudToggle", "customMenu" -> unsupported("$type 依赖 CSPDeck 悬浮界面")
        else -> unsupported("不支持的动作目标 $type")
    }

    fun sliderAction(sliderName: String, positive: Boolean): JsonElement {
        val slider = root.child(sliderName) ?: unsupported("找不到滑块 $sliderName")
        slider.requireEnabled(sliderName)
        val direction = if (positive) "positiveAction" else "negativeAction"
        return slider.value(direction) ?: unsupported("$sliderName 缺少 $direction")
    }

    fun mayRestoreTool(target: JsonObject): Boolean = when (target.text("type")) {
        "brush" -> true
        "paintWorldPro" -> {
            val id = target.id("id")
            id in SWITCH_TOOL_IDS || id.startsWith("tools.") || id.startsWith("selection_toolbar.popup.") ||
                PAINT_WORLD_TOOL_SLOT_PATHS.any { path ->
                    val paint = root.child("paintWorldPro") ?: return@any false
                    paint.readPath(path.dropLast(1))?.record(path.first())?.findRecord(path.last(), id) != null
                }
        }
        else -> false
    }

    private fun commandAction(command: JsonObject?, label: String): JsonElement {
        if (command == null) unsupported("找不到目标 $label")
        command.requireEnabled(label)
        return command.value("action") ?: if (command.value("screenTapAction") != null) {
            unsupported("目标 $label 使用旧版整屏取点，需要在新应用里重新录制")
        } else {
            unsupported("目标 $label 未配置动作")
        }
    }

    private fun category(mainId: String?, categoryId: String): JsonObject? {
        val category = if (mainId == null) {
            root.findRecord("compactOnlyCategories", categoryId)
        } else {
            val main = root.findRecord("mainControls", mainId) ?: return null
            main.requireEnabled(mainId)
            main.findRecord("categories", categoryId)
        }
        return category?.also { it.requireEnabled(categoryId) }
    }

    private fun brushAction(profileId: String, brushId: String): JsonElement {
        val profile = root.findRecord("targetSoftwareProfiles", profileId)
            ?: unsupported("找不到画笔目标配置 $profileId")
        val activeId = root.text("activeTargetSoftwareId") ?: "target.default"
        if (profileId != activeId) unsupported("画笔 $brushId 依赖切换 CSPDeck 目标配置")
        val library = profile.child("brushLibrary") ?: unsupported("找不到画笔库 $profileId")
        val brush = library.findRecord("brushes", brushId) ?: unsupported("找不到画笔 $brushId")
        val groupId = brush.id("groupId")
        val group = library.findRecord("groups", groupId) ?: unsupported("找不到画笔组 $groupId")
        group.requireEnabled(groupId)
        brush.requireEnabled(brushId)
        return brush.value("action") ?: brush.value("shortcut") ?: unsupported("画笔 $brushId 未配置动作")
    }

    private fun paintWorldAction(id: String): JsonElement {
        if (id in LOCAL_PAINT_WORLD_TARGETS || id.startsWith("paint_world.popup.") ||
            id.startsWith("paint_world.color_workspace.")) {
            unsupported("目标 $id 依赖 CSPDeck 面板或色轮")
        }
        val paint = root.child("paintWorldPro") ?: unsupported("找不到绘画工具配置")
        val locations = paint.child("displayLocations")
        if (locations?.text(id) == "HIDDEN") unsupported("绘画目标 $id 在 CSPDeck 中已隐藏")
        val fixedPath = PAINT_WORLD_ACTIONS[id]
        if (fixedPath != null) {
            val saved = paint.readPath(fixedPath)
            if (saved != null) return saved
            val fallbackId = NAVIGATOR_FALLBACKS[id] ?: unsupported("绘画目标 $id 未配置动作")
            // The navigator fallback uses findCategory, which searches regular controls before compact-only ones.
            val canvas = paintNavigatorCategory()
            return canvas?.findRecord("commands", fallbackId)?.value("action")
                ?: unsupported("绘画目标 $id 缺少导航器快捷键")
        }
        val slot = paintWorldSlot(paint, id) ?: unsupported("找不到可迁移的绘画目标 $id")
        slot.requireEnabled(id)
        return slot.value("action") ?: if (id == MAGIC_WAND) {
            val firstEnabled = slot.records("subSlots")?.firstOrNull { it.record(id).flag("enabled", true) }
            firstEnabled?.asJsonObject?.value("action") ?: unsupported("魔棒未配置可执行动作")
        } else {
            unsupported("绘画目标 $id 未配置动作")
        }
    }

    private fun paintNavigatorCategory(): JsonObject? = root.records("mainControls")
        ?.asSequence()
        ?.filter { it.isJsonObject }
        ?.mapNotNull { it.asJsonObject.findRecord("categories", "index.canvas") }
        ?.firstOrNull() ?: root.findRecord("compactOnlyCategories", "index.canvas")

    private fun paintWorldSlot(paint: JsonObject, id: String): JsonObject? {
        for (path in PAINT_WORLD_SLOT_PATHS) {
            val parent = paint.readPath(path.dropLast(1))?.record(path.first()) ?: continue
            parent.findRecord(path.last(), id)?.let { return it }
        }
        val magicWand = paint.child("selectionToolbar")?.findRecord("popupSlots", MAGIC_WAND)
        magicWand?.findRecord("subSlots", id)?.let { return it }
        val filter = paint.findRecord("toolsSlots", "tools.filter")
        for (groups in listOf(
            paint.child("smudge")?.child("library")?.records("groups"),
            paint.child("eraser")?.child("library")?.records("groups"),
            filter?.records("subSlots"),
        )) {
            groups?.forEach { group -> group.record("绘画工具组").findRecord("subSlots", id)?.let { return it } }
        }
        return null
    }

    private fun JsonObject.readPath(path: List<String>): JsonElement? =
        path.fold(this as JsonElement?) { parent, field -> parent?.record(field)?.value(field) }

    private fun keys(action: JsonObject): List<Int> {
        val codes = action.records("keyCodes") ?: unsupported("快捷键缺少 keyCodes")
        if (codes.size() !in 1..6) unsupported("快捷键必须包含 1 至 6 个键")
        val keys = codes.map { code ->
            val number = code.integer("keyCodes")
            if (number !in 1L..1024L) unsupported("快捷键包含新应用不支持的键码 $number")
            number.toInt()
        }
        if (keys.distinct().size != keys.size || keys.dropLast(1).any { it !in OUTPUT_MODIFIERS }) {
            unsupported("快捷键含重复键，或末键之前存在非修饰键")
        }
        if ((action.number("holdMillis") ?: 8) < 0) unsupported("快捷键按压时长无效")
        return keys
    }

    private fun macro(action: JsonObject): OutputAction.Macro {
        val rawSteps = action.records("steps") ?: unsupported("宏缺少 steps")
        val count = action.int("repeatCount") ?: 1
        if (count !in 1..10 || rawSteps.size() !in 1..MAX_MACRO_STEPS / count) {
            unsupported("宏的重复次数无效，或展开后的步数超出 1 至 $MAX_MACRO_STEPS 步")
        }
        val steps = rawSteps.mapIndexed { index, raw ->
            val label = "宏第 ${index + 1} 步"
            try {
                val step = raw.record(label)
                when (val type = step.id("type")) {
                    "keyboard" -> MacroStep.Keys(keys(step))
                    "delay" -> {
                        val millis = step.number("millis") ?: unsupported("等待时长缺失")
                        if (millis !in 0L..5_000L) unsupported("等待超出 0 至 5000 毫秒")
                        MacroStep.Wait(millis)
                    }
                    else -> unsupported("不支持的步骤类型 $type")
                }
            } catch (failure: LegacyRecordException) {
                unsupported("$label ${failure.message}")
            }
        }
        if (steps.none { it is MacroStep.Keys }) unsupported("宏没有键盘动作")
        if (steps.filterIsInstance<MacroStep.Wait>().sumOf { it.millis } * count > 60_000L) {
            unsupported("宏的总等待时间超过 60 秒")
        }
        return OutputAction.Macro(List(count) { steps }.flatten())
    }

    private companion object {
        const val MAX_MACRO_STEPS = 50
        const val MAGIC_WAND = "selection_toolbar.popup.magic_wand"
        val OUTPUT_MODIFIERS = setOf(57, 58, 59, 60, 113, 114, 117, 118, 119)
        val LOCAL_PAINT_WORLD_TARGETS = setOf(
            "paint_world.action.materials", "paint_world.action.layer_open", "paint_world.action.color_wheel",
        )
        val PAINT_WORLD_ACTIONS = mapOf(
            "paint_world.action.brush_switch" to listOf("brushSwitchAction"),
            "paint_world.action.smudge_switch" to listOf("smudge", "switchAction"),
            "paint_world.action.eraser_switch" to listOf("eraser", "switchAction"),
            "paint_world.action.fill_switch" to listOf("fill", "switchAction"),
            "paint_world.action.gradient_switch" to listOf("gradient", "switchAction"),
            "paint_world.action.materials_close" to listOf("materialsCloseAction"),
            "paint_world.action.layer_close" to listOf("layer", "closeAction"),
            "paint_world.action.layer_group" to listOf("layer", "groupAction"),
            "paint_world.action.layer_group_delete" to listOf("layer", "deleteGroupAction"),
            "paint_world.action.layer_new" to listOf("layer", "newLayerAction"),
            "paint_world.action.close_file" to listOf("closeFileAction"),
            "paint_world.action.navigator_flip" to listOf("navigatorFlipAction"),
            "paint_world.action.navigator_fit" to listOf("navigatorFitAction"),
        )
        val NAVIGATOR_FALLBACKS = mapOf(
            "paint_world.action.navigator_flip" to "index.canvas.flip",
            "paint_world.action.navigator_fit" to "index.canvas.fit",
        )
        val SWITCH_TOOL_IDS = setOf(
            "paint_world.action.brush_switch", "paint_world.action.smudge_switch", "paint_world.action.eraser_switch",
            "paint_world.action.fill_switch", "paint_world.action.gradient_switch",
        )
        val PAINT_WORLD_TOOL_SLOT_PATHS = listOf(
            "smudge.menu", "eraser.menu", "fill.menu", "gradient.menu", "rulerPopupSlots",
            "connectorLinePopupSlots", "textPopupSlots", "shapePopupSlots", "operationPopupSlots",
        ).map { it.split('.') }
        val PAINT_WORLD_SLOT_PATHS = listOf(
            "smudge.menu", "eraser.menu", "fill.menu", "gradient.menu", "toolsSlots", "rulerPopupSlots",
            "connectorLinePopupSlots", "textPopupSlots", "shapePopupSlots", "operationPopupSlots",
            "selectionToolbar.popupSlots", "selectionToolbar.selectionSlots", "selectionToolbar.editSlots",
            "selectionToolbar.transformSlots", "layer.menu", "layer.contextActions", "layer.maskActions",
            "layer.rulerActions", "layer.newLayerActions", "layer.adjustmentLayerActions", "settingsMenu.canvasSlots",
            "settingsMenu.exportSlots", "settingsMenu.windowSlots", "settingsMenu.settingsSlots",
        ).map { it.split('.') }
    }
}
