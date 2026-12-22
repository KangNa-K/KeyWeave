package com.knj.keyweave.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomDeviceTest {
    private val keyboard = DeviceIdentity("keyboard", "Keyboard", Transport.HID)

    @Test
    fun templatesRoundTripWithAllControlKindsAndMotionSettings() {
        val template = CustomDeviceTemplate(
            id = "template",
            name = "桌面键盘",
            width = .5f,
            height = 1f,
            backgroundAsset = "content://reference/photo",
            photoLayout = DevicePhotoLayout(1.3f, .8f, -.1f, .25f, .4f),
            boundDeviceIds = listOf(keyboard.id),
            controls = listOf(
                CustomDeviceControl("button", CustomControlKind.BUTTON, "确认", .08f, .12f, .16f, .12f,
                    press = InputControl.Key(29)),
                CustomDeviceControl("wheel", CustomControlKind.WHEEL, "滚轮", .34f, .12f, .14f, .14f,
                    positive = axisKey(8, true), negative = axisKey(8, false)),
                CustomDeviceControl("knob", CustomControlKind.KNOB, "旋钮", .58f, .12f, .14f, .14f,
                    rotation = 18f, press = InputControl.Key(30),
                    positive = slotKey(130), negative = slotKey(131)),
                CustomDeviceControl("key", CustomControlKind.KEY, "A", .08f, .45f, .15f, .19f,
                    press = InputControl.Key(31)),
                CustomDeviceControl("dial", CustomControlKind.DIAL, "转盘", .34f, .45f, .23f, .371f,
                    press = slotKey(1),
                    positive = axisKey(7, true), negative = axisKey(7, false)),
            ),
            motion = CustomDeviceMotion(preset = CustomDeviceMotionPreset.OFF, enabled = false),
        )
        val config = MappingConfig(
            profiles = listOf(
                Profile("default", "默认", devices = listOf(keyboard)),
                Profile("other", "其他", devices = listOf(keyboard)),
            ),
            customDevices = listOf(template),
            customDeviceMotion = CustomDeviceMotion(preset = CustomDeviceMotionPreset.RESTRAINED),
        )

        ConfigValidation.validate(config)
        val restored = ConfigStore.decode(ConfigStore.encode(config))

        assertEquals(5, restored.version)
        assertEquals(template, restored.customDevices.single())
        assertEquals(CustomDeviceMotionPreset.OFF, restored.customDevices.single().motion?.preset)
        assertEquals(CustomDeviceMotionPreset.RESTRAINED, restored.customDeviceMotion.preset)
    }

    @Test
    fun oldConfigMigratesToCustomDeviceSchema() {
        val restored = ConfigStore.decode("""{"version":4}""")

        assertEquals(5, restored.version)
        assertEquals(emptyList<CustomDeviceTemplate>(), restored.customDevices)
    }

    @Test
    fun templateCanBeBoundAfterOfflineDesignAndReusedAcrossProfiles() {
        val template = CustomDeviceTemplate("id", "离线设计", controls = listOf(
            CustomDeviceControl("knob", CustomControlKind.KNOB, "旋钮", .1f, .1f, .2f, .2f,
                positive = InputControl.Key(29), negative = InputControl.Key(0, 30), press = slotKey(1)),
        ))
        val offline = MappingConfig(profiles = listOf(Profile("default", "默认"), Profile("two", "其他")))
            .saveCustomDevice(template, emptyList())
        ConfigValidation.validate(offline)
        val bound = offline.saveCustomDevice(template.copy(boundDeviceIds = listOf(keyboard.id)), listOf(keyboard))
        ConfigValidation.validate(bound)
        assertEquals(1, bound.customDevices.size)
        assertEquals(listOf(keyboard), bound.customDeviceIdentities())
        bound.profiles.forEach { assertEquals(listOf(keyboard), it.devices) }
        val detached = bound.saveCustomDevice(template, emptyList())
        assertEquals(emptyList<DeviceIdentity>(), detached.customDeviceIdentities())
        assertEquals(bound.profiles, detached.profiles)
    }

    @Test
    fun directionSignalsMustMatchTheControlKind() {
        val invalid = validConfig(
            CustomDeviceControl(
                "wheel", CustomControlKind.WHEEL, "滚轮", .1f, .1f, .2f, .2f,
                positive = axisKey(7, true), negative = axisKey(7, false),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(invalid) }
        val dial = CustomDeviceControl("dial", CustomControlKind.DIAL, "转盘", .1f, .1f, .23f, .371f,
            positive = axisKey(7, true), negative = axisKey(7, false))
        ConfigValidation.validate(validConfig(dial))
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(validConfig(dial.copy(positive = axisKey(8, true))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(validConfig(dial.copy(positive = dial.negative, negative = dial.positive)))
        }
    }

    @Test
    fun duplicateSignalsAndNonHidBindingsAreRejected() {
        val duplicate = validConfig(
            CustomDeviceControl("one", CustomControlKind.BUTTON, "一", .1f, .1f, .15f, .15f,
                press = InputControl.Key(29)),
            CustomDeviceControl("two", CustomControlKind.KEY, "二", .3f, .1f, .15f, .15f,
                press = InputControl.Key(29)),
        )
        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(duplicate) }

        val tourBox = DeviceIdentity("tourbox", "TourBox", Transport.TOURBOX_USB)
        val invalidBinding = validConfig(
            CustomDeviceControl("one", CustomControlKind.BUTTON, "一", .1f, .1f, .15f, .15f),
            device = tourBox,
        )
        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(invalidBinding) }
    }

    @Test
    fun usbSlotSignalsAreValidButtonSignals() {
        val config = validConfig(
            CustomDeviceControl(
                "usb-button", CustomControlKind.BUTTON, "USB 按钮", .1f, .1f, .15f, .15f,
                press = InputControl.Key(0x4001),
            ),
        )

        ConfigValidation.validate(config)
    }

    @Test
    fun boundSignalsMustRemainDistinctAfterRuntimeNormalization() {
        val template = validConfig(
            CustomDeviceControl("a", CustomControlKind.BUTTON, "A", .1f, .1f, .15f, .15f, press = InputControl.Key(29, 30)),
            CustomDeviceControl("b", CustomControlKind.BUTTON, "B", .3f, .1f, .15f, .15f, press = InputControl.Key(29, 31)),
        ).customDevices.single()
        assertThrows(IllegalArgumentException::class.java) {
            MappingConfig().saveCustomDevice(template, listOf(keyboard))
        }
        val calibrated = HidSettings(bindings = listOf(PhysicalControl(1, InputControl.Key(29, 30))))
        val saved = MappingConfig(hidSettings = mapOf(keyboard.id to calibrated))
            .saveCustomDevice(template, listOf(keyboard))
        assertThrows(IllegalArgumentException::class.java) {
            saved.withHidSettings(keyboard, HidSettings(HidMode.KEY_CODE), false)
        }
        ConfigValidation.validate(saved.withHidSettings(keyboard, HidSettings(HidMode.SCAN_CODE), false))
    }

    @Test
    fun directUsbOnlyAcceptsPhysicalButtonSlots() {
        val settings = HidSettings(HidMode.USB_BUTTONS)
        assertEquals(null, keyboard.resolveCustomSignal(settings, InputControl.Key(29, 30)))
        assertEquals(null, keyboard.resolveCustomSignal(settings, slotKey(129)))
        assertEquals(slotKey(128), keyboard.resolveCustomSignal(settings, slotKey(128)))
    }

    @Test
    fun oneHidCannotBeBoundToTwoTemplates() {
        val config = MappingConfig(
            profiles = listOf(Profile("default", "默认", devices = listOf(keyboard))),
            customDevices = listOf(
                CustomDeviceTemplate("one", "一个", boundDeviceIds = listOf(keyboard.id)),
                CustomDeviceTemplate("two", "两个", boundDeviceIds = listOf(keyboard.id)),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) { ConfigValidation.validate(config) }
    }

    private fun validConfig(
        vararg controls: CustomDeviceControl,
        device: DeviceIdentity = keyboard,
    ) = MappingConfig(
        profiles = listOf(Profile("default", "默认", devices = listOf(device))),
        customDevices = listOf(
            CustomDeviceTemplate("template", "模板", controls = controls.toList(), boundDeviceIds = listOf(device.id)),
        ),
    )
}
