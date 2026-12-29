package com.knj.keyweave.model

import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

class ConfigStore(directory: File) {
    private val file = AtomicFile(directory.resolve("mapping-v1.json"))
    private val mutableConfig = MutableStateFlow(MappingConfig())
    val config = mutableConfig.asStateFlow()
    private val mutableLoadError = MutableStateFlow<String?>(null)
    val loadError = mutableLoadError.asStateFlow()

    init {
        mutableLoadError.value = try {
            mutableConfig.value = decode(file.readFully().decodeToString())
            null
        } catch (_: FileNotFoundException) {
            null
        } catch (error: Exception) {
            "读取本地配置失败。可从设置恢复备份。${error.message.orEmpty()}"
        }
    }

    @Synchronized
    fun update(transform: (MappingConfig) -> MappingConfig) {
        val updated = transform(mutableConfig.value)
        ConfigValidation.validate(updated)
        if (updated == mutableConfig.value && mutableLoadError.value == null) return
        val contents = encode(updated).encodeToByteArray()
        require(contents.size <= MAX_CONFIG_BYTES) { "配置文件超过 8 MB" }
        val stream = file.startWrite()
        try {
            stream.write(contents)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        mutableConfig.value = updated
        mutableLoadError.value = null
    }

    companion object {
        const val MAX_CONFIG_BYTES = 8 * 1024 * 1024
        fun readText(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                require(bytes.size() + count <= MAX_CONFIG_BYTES) { "配置文件超过 8 MB" }
                bytes.write(buffer, 0, count)
            }
            return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        }

        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
        fun encode(config: MappingConfig): String = json.encodeToString(config)
        fun decodeBackup(contents: String): MappingConfig {
            val root = json.parseToJsonElement(contents).jsonObject
            require("profiles" in root) { "文件不是有效的 KeyWeave 备份。" }
            return decode(contents)
        }
        fun decode(contents: String): MappingConfig {
            val config = json.decodeFromString<MappingConfig>(contents)
            if (config.version !in 1..4) return config.also(ConfigValidation::validate)
            val upgraded = config.copy(version = 5).also(ConfigValidation::validate)
            return upgraded.migrateLegacyMicro()
        }
    }
}
