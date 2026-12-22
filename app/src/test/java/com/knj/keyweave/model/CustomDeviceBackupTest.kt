package com.knj.keyweave.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomDeviceBackupTest {
    private val device = DeviceIdentity("keyboard", "Keyboard", Transport.HID)
    private val key = CustomDeviceControl(
        "a", CustomControlKind.KEY, "A", .1f, .2f, .3f, .15f, press = InputControl.Key(29, 30),
    )
    private val template = CustomDeviceTemplate(
        "existing", "工作台", controls = listOf(key), boundDeviceIds = listOf(device.id),
        backgroundAsset = "content://photos/board", photoLayout = DevicePhotoLayout(scale = 1.8f),
        motion = CustomDeviceMotion(preset = CustomDeviceMotionPreset.RESTRAINED),
    )

    @Test
    fun exportedBackupCanBeImportedTwiceWithoutChangingExistingBindingsOrProfiles() {
        val existing = MappingConfig(paused = true).saveCustomDevice(template, listOf(device))
        val text = CustomDeviceBackupCodec.encode(template)
        val backup = CustomDeviceBackupCodec.read(("\uFEFF" + text).byteInputStream())
        assertEquals(template, backup)

        val first = backup.importedCopy(photoAvailable = true)
        val second = backup.importedCopy(photoAvailable = false)
        assertNotEquals(template.id, first.id)
        assertNotEquals(first.id, second.id)
        assertEquals(template.backgroundAsset, first.backgroundAsset)
        assertNull(second.backgroundAsset)
        assertEquals(template.photoLayout, second.photoLayout)
        for (copy in listOf(first, second)) {
            assertEquals(emptyList<String>(), copy.boundDeviceIds)
            assertEquals(template.controls, copy.controls)
            assertEquals(template.motion, copy.motion)
        }
        val saved = existing.saveCustomDevice(first, emptyList()).saveCustomDevice(second, emptyList())
        assertEquals(existing.copy(customDevices = listOf(template, first, second)), ConfigStore.decode(ConfigStore.encode(saved)))
    }

    @Test
    fun requiresExplicitVersionOneAndDeviceFormat() {
        val body = """"template":{"id":"old","name":"Pad"}"""
        val format = """"format":"keyweave.custom-device""""
        val valid = """{$format,"version":1,$body}"""
        assertEquals("Pad", CustomDeviceBackupCodec.read(valid.byteInputStream()).name)
        listOf(
            """{"version":1,$body}""",
            """{$format,$body}""",
            valid.replace("keyweave.custom-device", "keyweave.plan.v1"),
            """{$format,"version":2,$body}""",
            """{$format,"version":"1",$body}""",
            """{$format,"version":1}""",
            ConfigStore.encode(MappingConfig()),
            valid.dropLast(1),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { CustomDeviceBackupCodec.read(invalid.byteInputStream()) }
        }
    }

    @Test
    fun rejectsInvalidTemplatesBeforeCreatingDrafts() {
        val json = Json { encodeDefaults = true }
        listOf(
            template.copy(id = ""),
            template.copy(name = " "),
            template.copy(boundDeviceIds = listOf("a", "b")),
            template.copy(boundDeviceIds = listOf(" ")),
            template.copy(photoLayout = DevicePhotoLayout(opacity = 2f)),
            template.copy(controls = listOf(key.copy(x = .9f))),
            template.copy(controls = listOf(key, key.copy(id = "b"))),
            template.copy(controls = listOf(key, key.copy(press = null))),
        ).forEach { invalid ->
            val text = json.encodeToString(CustomDeviceBackup.serializer(), CustomDeviceBackup(template = invalid))
            assertThrows(IllegalArgumentException::class.java) { CustomDeviceBackupCodec.read(text.byteInputStream()) }
        }
    }

    @Test
    fun rejectsOversizedFiles() {
        val input = ByteArray(ConfigStore.MAX_CONFIG_BYTES + 1).inputStream()
        val error = assertThrows(IllegalArgumentException::class.java) { CustomDeviceBackupCodec.read(input) }
        assertEquals("配置文件超过 8 MB", error.message)
    }
}
