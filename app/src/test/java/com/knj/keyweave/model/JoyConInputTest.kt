package com.knj.keyweave.model

import com.knj.keyweave.overlay.padPressedSlots
import com.knj.keyweave.runtime.RuleRouter
import com.knj.keyweave.runtime.isPhysicalKeyCode
import org.junit.Assert.*
import org.junit.Test

class JoyConInputTest {
    private val left = DeviceIdentity("left", "Nintendo Switch Left Joy-Con", Transport.HID, 0x057e, 0x2006)
    private val right = left.copy(id = "right", name = "Nintendo Switch Right Joy-Con", productId = 0x2007)

    @Test fun staleBridgePressCannotStartAMappingButReleaseStillStopsIt() {
        val pressed = requireNotNull(JoyConEdge.decode("JOY:17:1:1000000000"))
        val released = requireNotNull(JoyConEdge.decode("JOY:17:0:2000000000"))
        assertTrue(pressed.shouldDispatch(1_010_000_000L))
        assertFalse(pressed.shouldDispatch(14_000_000_000L))
        assertTrue(released.shouldDispatch(14_000_000_000L))
        assertNull(JoyConEdge.decode("JOY:17:2:1000000000"))
    }

    @Test fun driftDiagonalsReversalAndRecenterProduceOnlyEdgesOnTheirOwnSide() {
        val directions = JoyConDirections()
        val edges = mutableListOf<Int>()
        fun sample(x: Float, y: Float, right: Boolean = false) {
            directions.update(right, x, y) { slot, down -> edges.add(if (down) slot else -slot) }
        }
        sample(-.0103f, -.0383f)
        sample(.49f, -.49f)
        sample(.7f, -.7f)
        sample(.45f, -.35f)
        sample(Float.NaN, 0f)
        sample(-1f, 1f, true)
        sample(-1f, 1f)
        sample(0f, 0f)
        sample(0f, 0f, true)
        assertEquals(listOf(17, 20, 22, 23, -17, -20, 18, 19, -18, -19, -22, -23), edges)
    }

    @Test fun diagonalPressesKeepBothAxesAndReleaseEachAxisIndependently() {
        val directions = JoyConDirections()
        val edges = mutableListOf<Int>()
        fun sample(x: Float, y: Float) {
            directions.update(false, x, y) { slot, down -> edges += if (down) slot else -slot }
        }

        sample(.80f, 0f)
        sample(.55f, -.60f)
        sample(.55f, -.70f)
        sample(0f, -.70f)
        sample(0f, 0f)

        assertEquals(listOf(20, 17, -20, -17), edges)
    }

    @Test fun clickAndRailDefaultsUseOppositeShouldersOnlyOnSeparateControllers() {
        val settings = HidSettings()
        val l = left.padControls(settings)
        val r = right.padControls(settings)
        assertEquals(InputControl.Key(106, 317), l[15])
        assertEquals(InputControl.Key(107, 318), r[25])
        assertEquals(InputControl.Key(103, 311), l[27])
        assertEquals(InputControl.Key(105, 313), l[28])
        assertEquals(InputControl.Key(102, 310), r[29])
        assertEquals(InputControl.Key(104, 312), r[30])
        val left2 = left.copy(id = "left2", name = "Joy-Con 2 (L)", productId = 0x2067)
        val right2 = right.copy(id = "right2", name = "Joy-Con 2 (R)", productId = 0x2066)
        assertEquals(InputControl.Key(103, 311), left2.padControls(settings)[27])
        assertEquals(InputControl.Key(105, 313), left2.padControls(settings)[28])
        assertEquals(InputControl.Key(102, 310), right2.padControls(settings)[29])
        assertEquals(InputControl.Key(104, 312), right2.padControls(settings)[30])
        assertTrue(l.keys.intersect(r.keys).isEmpty())
        val pair = left.copy(name = "Joy-Con (L/R)", productId = 0x200e)
        assertTrue(pair.padControls(settings).keys.none { it in 27..30 })
        val pair2 = left2.copy(name = "Joy-Con 2 (L/R)", productId = 0x206e)
        assertTrue(pair2.padControls(settings).keys.none { it in 27..30 })
        assertTrue(left.padControls(HidSettings(HidMode.USB_BUTTONS)).isEmpty())
        assertTrue(left.copy(name = "Pro Controller", productId = 0x2009).padControls(settings).isEmpty())
    }

    @Test fun joyCon2BleIdentitiesExposeSleepAndKeepInputAvailableInUsbMode() {
        val left2 = DeviceIdentity("joycon2:left", "Joy-Con 2 (L)", Transport.HID, 0x057e, 0x2067)
        val right2 = DeviceIdentity("joycon2:right", "Joy-Con 2 (R)", Transport.HID, 0x057e, 0x2066)
        val usbMode = HidSettings(mode = HidMode.USB_BUTTONS)

        assertTrue(left2.isJoyCon2Ble)
        assertTrue(right2.isJoyCon2Ble)
        assertTrue(left2.supportsJoyConSleep)
        assertTrue(right2.supportsJoyConSleep)
        assertEquals(HidDiagram.JOY_CON_2_LEFT, left2.joyConLayout())
        assertEquals(HidDiagram.JOY_CON_2_RIGHT, right2.joyConLayout())
        assertEquals(InputControl.Key(19, 544), left2.resolveHidKey(usbMode, InputControl.Key(19, 544)))
        assertTrue(left2.padControls(usbMode).isNotEmpty())
    }

    @Test fun q37ProNamesEnableTheDualStickPathWithoutMatchingOtherQModels() {
        assertTrue(DeviceIdentity("q37", "ShanWan Q37 Pro", Transport.HID).isQ37Pro)
        assertTrue(DeviceIdentity("q37-km", "Q37Pro for KM Keyboard", Transport.HID).isQ37Pro)
        assertFalse(DeviceIdentity("q37-plus", "Q37 Plus", Transport.HID).isQ37Pro)
        assertFalse(DeviceIdentity("q36", "Q36 Pro", Transport.HID).isQ37Pro)
    }

    @Test fun calibrationAndBackupKeepAnalogDirectionIndependentOfDpadAndSlot() {
        val signals = (17..24).map(::stickKey)
        assertEquals(8, signals.map { it.keyCode.hidLabel() }.distinct().size)
        for (key in signals) {
            assertTrue(isPhysicalKeyCode(key.keyCode))
            assertFalse(key.isRotation)
            assertNull(key.keyCode.hidSlot())
            assertEquals(key, HidSettings(HidMode.SCAN_CODE).resolve(key))
        }
        val key = stickKey(21)
        assertEquals(setOf(21), padPressedSlots(right, HidSettings(), setOf(key)))
        val rule = Rule("up", right.id, Trigger(key), action = OutputAction.System(SystemAction.BACK))
        val profile = Profile("default", "Pad", listOf(right), listOf(rule))
        var config = MappingConfig(profiles = listOf(profile))
        for (slot in 27..30) config = config.calibratePadControl(right, slot, InputControl.Key(slot + 20))
        config = config.calibratePadControl(right, 30, key)
        val restored = ConfigStore.decode(ConfigStore.encode(config))
        val settings = restored.hidSettings.getValue(right.id)
        assertEquals(slotKey(30), settings.resolve(key))
        assertEquals(setOf(30), padPressedSlots(right, settings, setOf(key)))
        assertFalse(right.padControls(settings).containsKey(21))
        val router = RuleRouter().apply { updateProfile(restored.activeProfile) }
        val input = RuleRouter.Input("hid:167", settings.resolve(key)!!)
        assertEquals("up", router.down(input, 1, false, right.id, "paint").match.rule?.id)
        assertTrue(router.up(input, 1).consumed)
        assertFalse(router.isPressed(input))
        assertNotEquals(settings.resolve(key), settings.resolve(InputControl.Key(19, 544)))
        assertThrows(IllegalArgumentException::class.java) { config.calibratePadControl(right, 31, key) }
    }
}
