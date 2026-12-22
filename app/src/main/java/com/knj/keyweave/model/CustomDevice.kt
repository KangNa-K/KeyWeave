package com.knj.keyweave.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream
import java.util.UUID

@Serializable
enum class CustomControlKind {
    BUTTON,
    KEY,
    WHEEL,
    KNOB,
    DIAL,
}

@Serializable
data class CustomDeviceControl(
    val id: String,
    val kind: CustomControlKind,
    val label: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotation: Float = 0f,
    val press: InputControl.Key? = null,
    val positive: InputControl.Key? = null,
    val negative: InputControl.Key? = null,
)

@Serializable
data class DevicePhotoLayout(
    val scale: Float = 1f,
    val stretch: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val opacity: Float = .65f,
) {
    companion object {
        val scaleRange = .2f..5f
        val stretchRange = .5f..2f
        val offsetRange = -1f..1f
    }
}

@Serializable
data class CustomDeviceTemplate(
    val id: String,
    val name: String,
    val width: Float = 1f,
    val height: Float = DEFAULT_HEIGHT,
    val backgroundAsset: String? = null,
    val controls: List<CustomDeviceControl> = emptyList(),
    val boundDeviceIds: List<String> = emptyList(),
    val motion: CustomDeviceMotion? = null,
    val photoLayout: DevicePhotoLayout = DevicePhotoLayout(),
) {
    companion object {
        const val DEFAULT_HEIGHT = .62f
        val aspectRatioRange = .5f..4f
    }

    val aspectRatio: Float get() = (width / height).coerceIn(aspectRatioRange)

    fun effectiveMotion(global: CustomDeviceMotion): CustomDeviceMotion {
        val local = motion ?: global
        return local.copy(enabled = global.enabled && local.enabled)
    }
}

@Serializable
data class CustomDeviceBackup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val template: CustomDeviceTemplate,
) {
    companion object {
        const val FORMAT = "keyweave.custom-device"
        const val VERSION = 1
    }
}

object CustomDeviceBackupCodec {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun encode(template: CustomDeviceTemplate): String {
        validate(template)
        val text = json.encodeToString(CustomDeviceBackup.serializer(), CustomDeviceBackup(template = template))
        require(text.encodeToByteArray().size <= ConfigStore.MAX_CONFIG_BYTES) { "自定义设备备份超过 8 MB" }
        return text
    }

    fun read(input: InputStream): CustomDeviceTemplate {
        val text = ConfigStore.readText(input)
        try {
            // The serializer supplies defaults for missing headers. Require both in the file itself.
            val root = json.parseToJsonElement(text) as? JsonObject
            require(root != null && root["format"] == JsonPrimitive(CustomDeviceBackup.FORMAT)) {
                "请选择 KeyWeave 自定义设备备份"
            }
            require(root["version"] == JsonPrimitive(CustomDeviceBackup.VERSION)) { "不支持的自定义设备备份版本" }
            return json.decodeFromJsonElement(CustomDeviceBackup.serializer(), root).template.also(::validate)
        } catch (error: SerializationException) {
            throw IllegalArgumentException("自定义设备备份损坏或格式不受支持", error)
        }
    }

    private fun validate(template: CustomDeviceTemplate) {
        // Device identities belong to the exporting installation.
        require(template.boundDeviceIds.size <= 1 && template.boundDeviceIds.none { it.isBlank() }) {
            "自定义设备绑定信息无效"
        }
        ConfigValidation.validate(MappingConfig(customDevices = listOf(template.copy(boundDeviceIds = emptyList()))))
    }
}

internal fun CustomDeviceTemplate.importedCopy(photoAvailable: Boolean) = copy(
    id = UUID.randomUUID().toString(),
    name = "${name.trim()}（导入）",
    boundDeviceIds = emptyList(),
    backgroundAsset = backgroundAsset.takeIf { photoAvailable },
)

@Serializable
enum class CustomDeviceMotionPreset {
    RICH,
    RESTRAINED,
    OFF,
}

@Serializable
data class CustomDeviceMotion(
    val enabled: Boolean = true,
    val preset: CustomDeviceMotionPreset = CustomDeviceMotionPreset.RICH,
)

internal fun MappingConfig.saveCustomDevice(template: CustomDeviceTemplate, connected: List<DeviceIdentity>): MappingConfig {
    val knownDevices = (profiles.flatMap { it.devices } + connected).associateBy { it.id }
    val bound = template.boundDeviceIds.map { id ->
        val device = requireNotNull(knownDevices[id]) { "设备已断开，请重新连接后再绑定" }
        ConfigValidation.validateCustomMapping(template, device, hidSettings[id] ?: HidSettings())
        device
    }
    val templates = if (customDevices.any { it.id == template.id }) {
        customDevices.map { if (it.id == template.id) template else it }
    } else customDevices + template
    return copy(
        customDevices = templates,
        profiles = profiles.map { profile ->
            profile.copy(devices = (profile.devices + bound).distinctBy { it.id })
        },
    )
}

internal fun MappingConfig.customDeviceIdentities(): List<DeviceIdentity> {
    val ids = customDevices.flatMap { it.boundDeviceIds }.toSet()
    return profiles.flatMap { it.devices }.filter { it.id in ids }.distinctBy { it.id }
}
