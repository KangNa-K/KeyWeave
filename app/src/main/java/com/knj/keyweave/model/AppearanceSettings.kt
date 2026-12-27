package com.knj.keyweave.model

import kotlinx.serialization.Serializable

@Serializable
data class AppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentPalette: AccentPalette = AccentPalette.BLUE,
    val customAccentArgb: Long? = null,
    val heatPalette: HeatPalette = HeatPalette.ACCENT,
    val heatSensitivity: HeatSensitivity = HeatSensitivity.NORMAL,
    val heatNormalization: HeatNormalization = HeatNormalization.FILTERED,
    val usageLabelMode: UsageLabelMode = UsageLabelMode.COLOR_ONLY,
    val cornerStyle: CornerStyle = CornerStyle.STANDARD,
    val density: UiDensity = UiDensity.STANDARD,
    // Keep this serialized field so settings files from older versions still decode.
    val defaultUsageView: UsageViewMode = UsageViewMode.INPUT_HEAT,
    val defaultUsageRange: UsageRange = UsageRange.DAYS_7,
    val usageDetailsExpanded: Boolean = true,
)

@Serializable
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

@Serializable
enum class AccentPalette(val label: String, val argb: Long) {
    BLUE("蓝色", 0xFF2563EB),
    TEAL("青绿色", 0xFF0F8878),
    PURPLE("紫色", 0xFF7C4DCE),
    ORANGE("橙色", 0xFFBD5C16),
    RED("红色", 0xFFC23A4B),
    GRAY("灰色", 0xFF586579),
}

@Serializable
enum class HeatPalette(val label: String) {
    ACCENT("跟随主题色"),
    GREEN("绿色"),
    BLUE("蓝色"),
    ORANGE("橙色"),
    PURPLE("紫色"),
    MONOCHROME("单色高对比"),
}

@Serializable
enum class HeatSensitivity(val label: String, val exponent: Float) {
    SOFT("柔和", 1.7f),
    NORMAL("标准", 1f),
    SENSITIVE("敏感", .65f),
}

@Serializable
enum class HeatNormalization(val label: String) {
    FILTERED("按当前筛选范围"),
    ALL_HISTORY("按全部历史数据"),
}

@Serializable
enum class UsageLabelMode(val label: String) {
    COUNT("显示次数"),
    PERCENTAGE("显示占比"),
    COLOR_ONLY("仅显示颜色"),
}

@Serializable
enum class CornerStyle(val label: String, val scale: Float) {
    SHARP("锐利", .45f),
    STANDARD("标准", 1f),
    SOFT("柔和", 1.45f),
}

@Serializable
enum class UiDensity(val label: String, val scale: Float) {
    COMPACT("紧凑", .9f),
    STANDARD("标准", 1f),
    COMFORTABLE("宽松", 1.1f),
}

@Serializable
enum class UsageViewMode(val label: String) {
    INPUT_HEAT("输入热力"),
    MAPPING_EFFECT("映射效果"),
}
