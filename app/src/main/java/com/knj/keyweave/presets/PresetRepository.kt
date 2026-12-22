package com.knj.keyweave.presets

import android.content.Context
import android.view.KeyEvent
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.tourbox.TourBoxControl
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class PresetApp(
    val id: String,
    val name: String,
    val aliases: List<String>,
    val category: String,
    val packages: List<String>,
    val version: Int,
    val actions: List<AppShortcut>,
    val pairs: List<ShortcutPair>,
    val layouts: List<PresetLayout>,
    val hint: String,
    val support: String = "",
)

internal data class AppShortcut(
    val id: String,
    val name: String,
    val category: String,
    val keys: List<Int>,
    val mode: KeyMode,
)

@Serializable
internal data class ShortcutPair(val name: String, val negative: String, val positive: String)

internal data class PresetLayout(
    val id: String,
    val name: String,
    val hid: Boolean,
    val bindings: List<LayoutBinding>,
    val wheel: List<String>,
) {
    val defaults = bindings.associate { it.slot to it.action }
    val prefixes = bindings.mapNotNull { it.prefix }.distinct()
}

@Serializable
internal data class LayoutBinding(val control: String, val action: String, val prefix: String? = null) {
    val slot: String get() = if (prefix == null) control else "$prefix+$control"
}

@Serializable
private data class ApplicationFile(
    val id: String,
    val name: String,
    val aliases: List<String>,
    val category: String,
    val packages: List<String>,
    val version: Int,
    val hint: String,
    val support: String,
    val sources: List<String>,
    val actions: List<ShortcutFile>,
    val pairs: List<ShortcutPair>,
    val workflows: List<String>,
)

@Serializable
private data class ShortcutFile(
    val id: String,
    val name: String,
    val category: String,
    val keys: List<String>,
    val mode: KeyMode = KeyMode.TAP,
)

@Serializable
private data class WorkflowFile(val name: String, val layouts: List<String>, val wheel: List<String>)

@Serializable
private data class LayoutFile(val hid: Boolean, val bindings: List<LayoutBinding>)

internal object PresetRepository {
    private var cached: List<PresetApp>? = null

    @Synchronized
    fun load(context: Context): List<PresetApp> {
        cached?.let { return it }
        return load { path ->
            context.assets.open(path).bufferedReader().use { it.readText() }
        }.also { cached = it }
    }

    fun load(read: (String) -> String): List<PresetApp> {
        val catalog = Json.decodeFromString<List<String>>(read("presets/catalog.json"))
        require(catalog.isNotEmpty() && catalog.distinct().size == catalog.size) { "软件目录为空或标识重复" }
        val layouts = mutableMapOf<String, LayoutFile>()
        val packages = mutableSetOf<String>()
        return catalog.map { id ->
            val app = readAsset<ApplicationFile>(read, "applications", id)
            require(app.id == id && app.version > 0 && app.name.isNotBlank() && app.category.isNotBlank()) {
                "$id 软件信息无效"
            }
            require(app.packages.isNotEmpty() && app.packages.all { packageName.matches(it) && packages.add(it) }) {
                "$id 包名无效或重复"
            }
            require(app.support.isNotBlank() && app.hint.isNotBlank() && app.sources.isNotEmpty() &&
                app.sources.all { it.startsWith("https://") }) {
                "$id 缺少适配说明或来源"
            }
            val actions = app.actions.map { it.resolve() }
            val byId = actions.associateBy { it.id }
            require(actions.isNotEmpty() && byId.size == actions.size) { "$id 动作为空或标识重复" }
            for (pair in app.pairs) {
                require(pair.name.isNotBlank() && pair.negative != pair.positive &&
                    byId[pair.negative]?.mode == KeyMode.TAP && byId[pair.positive]?.mode == KeyMode.TAP) {
                    "$id 旋钮动作无效：${pair.name}"
                }
            }
            val recommendations = app.workflows.flatMap { workflowId ->
                val workflow = readAsset<WorkflowFile>(read, "workflows", workflowId)
                require(workflow.name.isNotBlank() && workflow.layouts.isNotEmpty()) { "$workflowId 工作流为空" }
                require(workflow.wheel.size <= 24 && workflow.wheel.distinct().size == workflow.wheel.size &&
                    workflow.wheel.all { byId[it]?.mode == KeyMode.TAP }) { "$workflowId 工具轮动作无效" }
                workflow.layouts.map { layoutId ->
                    val layout = layouts.getOrPut(layoutId) { readAsset<LayoutFile>(read, "layouts", layoutId) }
                    validateBindings(layoutId, layout, byId, workflow.wheel)
                    PresetLayout(layoutId, workflow.name, layout.hid, layout.bindings, workflow.wheel)
                }
            }
            require(recommendations.isNotEmpty() && recommendations.distinctBy { it.id }.size == recommendations.size) {
                "$id 推荐布局为空或标识重复"
            }
            PresetApp(id, app.name, app.aliases, app.category, app.packages, app.version,
                actions, app.pairs, recommendations, app.hint, app.support)
        }
    }

    private val assetId = Regex("[a-z0-9_]+")
    private val packageName = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private val hidSlot = Regex("slot[1-9][0-9]*")

    private inline fun <reified T> readAsset(read: (String) -> String, directory: String, id: String): T {
        require(assetId.matches(id)) { "预设资源标识无效：$id" }
        val path = "presets/$directory/$id.json"
        return Json.decodeFromString<T>(read(path))
    }

    private fun validateBindings(
        id: String,
        layout: LayoutFile,
        actions: Map<String, AppShortcut>,
        wheel: List<String>,
    ) {
        val bindings = layout.bindings
        require(bindings.isNotEmpty() && bindings.distinctBy { it.slot }.size == bindings.size) {
            "$id 控件为空或重复"
        }
        require(bindings.any { it.action == "@wheel" } == wheel.isNotEmpty()) { "$id 工具轮与入口不匹配" }
        val singles = bindings.filter { it.prefix == null }.map { it.control }.toSet()
        for ((control, action, prefix) in bindings) {
            if (prefix != null) {
                require(prefix != control && prefix !in singles) { "$id 组合前缀冲突：$prefix" }
                require(if (layout.hid) hidSlot.matches(prefix) else !TourBoxControl.valueOf(prefix).rotary) {
                    "$id 无效的组合前缀：$prefix"
                }
            }
            val rotary = if (layout.hid) {
                require(hidSlot.matches(control)) { "$id 无效的 HID 槽位：$control" }
                false
            } else {
                TourBoxControl.valueOf(control).rotary
            }
            if (action == "@wheel") {
                require(!rotary) { "$id 旋钮方向不能打开工具轮" }
            } else {
                val shortcut = requireNotNull(actions[action]) { "$id 未知动作：$action" }
                require(!rotary || shortcut.mode == KeyMode.TAP) { "$id 旋钮只支持点按：$control" }
            }
        }
    }

    private fun ShortcutFile.resolve(): AppShortcut {
        require(id.isNotBlank() && !id.startsWith('@') && name.isNotBlank() && category.isNotBlank()) {
            "动作信息无效：$id"
        }
        val codes = keys.map { key -> requireNotNull(keyCodes[key]) { "$id 未知按键：$key" } }
        require(codes.size in 1..8 && codes.distinct().size == codes.size) { "$id 按键数量无效或重复" }
        return AppShortcut(id, name, category, codes, mode)
    }

    // Only compile-time constants here. Android's keyCodeFromString is a stub in local JVM tests.
    private val keyCodes = buildMap {
        for (letter in 'A'..'Z') put(letter.toString(), KeyEvent.KEYCODE_A + (letter - 'A'))
        for (digit in 0..9) put(digit.toString(), KeyEvent.KEYCODE_0 + digit)
        for (number in 1..12) put("F$number", KeyEvent.KEYCODE_F1 + number - 1)
        put("CTRL_LEFT", KeyEvent.KEYCODE_CTRL_LEFT)
        put("SHIFT_LEFT", KeyEvent.KEYCODE_SHIFT_LEFT)
        put("ALT_LEFT", KeyEvent.KEYCODE_ALT_LEFT)
        put("SPACE", KeyEvent.KEYCODE_SPACE)
        put("TAB", KeyEvent.KEYCODE_TAB)
        put("ENTER", KeyEvent.KEYCODE_ENTER)
        put("DEL", KeyEvent.KEYCODE_DEL)
        put("FORWARD_DEL", KeyEvent.KEYCODE_FORWARD_DEL)
        put("ESCAPE", KeyEvent.KEYCODE_ESCAPE)
        put("DPAD_LEFT", KeyEvent.KEYCODE_DPAD_LEFT)
        put("DPAD_RIGHT", KeyEvent.KEYCODE_DPAD_RIGHT)
        put("DPAD_UP", KeyEvent.KEYCODE_DPAD_UP)
        put("DPAD_DOWN", KeyEvent.KEYCODE_DPAD_DOWN)
        put("PLUS", KeyEvent.KEYCODE_PLUS)
        put("INSERT", KeyEvent.KEYCODE_INSERT)
        put("PAGE_UP", KeyEvent.KEYCODE_PAGE_UP)
        put("PAGE_DOWN", KeyEvent.KEYCODE_PAGE_DOWN)
        put("LEFT_BRACKET", KeyEvent.KEYCODE_LEFT_BRACKET)
        put("RIGHT_BRACKET", KeyEvent.KEYCODE_RIGHT_BRACKET)
        put("MINUS", KeyEvent.KEYCODE_MINUS)
        put("EQUALS", KeyEvent.KEYCODE_EQUALS)
        put("SEMICOLON", KeyEvent.KEYCODE_SEMICOLON)
        put("COMMA", KeyEvent.KEYCODE_COMMA)
        put("PERIOD", KeyEvent.KEYCODE_PERIOD)
        put("SLASH", KeyEvent.KEYCODE_SLASH)
    }
}
