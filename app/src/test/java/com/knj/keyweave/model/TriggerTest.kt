package com.knj.keyweave.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class TriggerTest {
    private val usb = DeviceIdentity("tourbox:usb:one", "TourBox USB", Transport.TOURBOX_USB)
    private val ble = DeviceIdentity("tourbox:ble:one", "TourBox BLE", Transport.TOURBOX_BLE)
    private val hid = DeviceIdentity("hid", "Keyboard", Transport.HID)
    private val prefix = InputControl.TourBox(1)
    private val button = InputControl.TourBox(2)
    private val rotary = InputControl.TourBox(0x44, rotary = true)
    private val chord = Trigger(button, tourBoxPrefix = prefix)
    private val tap = OutputAction.KeyStroke(listOf(29))

    @Test fun oldHidJsonKeepsItsUntypedPrefixAndNormalizesBothKeys() {
        val legacyJson = """
            {"profiles":[{"id":"default","name":"Keyboard","devices":[
                {"id":"hid","name":"Keyboard","transport":"HID"}],"rules":[
                {"id":"rule","deviceId":"hid","trigger":{
                    "control":{"type":"key","keyCode":29,"scanCode":30},
                    "prefix":{"keyCode":43,"scanCode":24}},
                    "action":{"type":"keys","keys":[29]}}]}]}
        """.trimIndent()
        val decoded = ConfigStore.decode(legacyJson)
        val trigger = decoded.activeProfile.rules.single().trigger
        assertEquals(Trigger(InputControl.Key(29, 30), InputControl.Key(43, 24)), trigger)
        assertEquals(InputControl.Key(43, 24), trigger.prefixControl)
        assertEquals(Trigger(InputControl.Key(29), InputControl.Key(43)), trigger.normalized())

        val encoded = encodedTrigger(ConfigStore.encode(decoded))
        assertEquals(Json.parseToJsonElement("""{"keyCode":43,"scanCode":24}"""), encoded["prefix"])
        assertFalse("prefixControl" in encoded)
        assertFalse("tourBoxPrefix" in encoded)
    }

    @Test fun tourBoxPrefixRoundTripsWithRotarySecondAndKeepsRawCodes() {
        val trigger = Trigger(rotary, tourBoxPrefix = prefix)
        val config = config(listOf(usb), rule(usb, trigger))
        val encoded = ConfigStore.encode(config)
        assertEquals(config, ConfigStore.decode(encoded))
        assertEquals(prefix, trigger.prefixControl)
        assertEquals(trigger, trigger.normalized())
        assertEquals(Json.parseToJsonElement("""{"code":1,"rotary":false}"""), encodedTrigger(encoded)["tourBoxPrefix"])
        assertFalse("prefixControl" in encodedTrigger(encoded))
        ConfigValidation.validate(config(listOf(ble), rule(ble, trigger)))
        for (mode in listOf(KeyMode.HOLD, KeyMode.REPEAT)) {
            assertThrows(IllegalArgumentException::class.java) {
                ConfigValidation.validate(config(listOf(usb), rule(usb, trigger).copy(action = tap.copy(mode = mode))))
            }
        }
    }

    @Test fun rejectsMixedPrefixesAndInvalidTourBoxPrefixes() {
        val key = InputControl.Key(29)
        val invalid = listOf(
            usb to chord.copy(prefix = key),
            usb to Trigger(button, prefix = key),
            hid to Trigger(key, tourBoxPrefix = prefix),
            hid to chord,
            usb to Trigger(key),
            usb to chord.copy(tourBoxPrefix = rotary),
            usb to chord.copy(tourBoxPrefix = button),
            usb to Trigger(rotary, tourBoxPrefix = rotary.copy(rotary = false)),
            usb to chord.copy(tourBoxPrefix = InputControl.TourBox(256)),
        )
        for ((device, trigger) in invalid) {
            assertThrows("${device.transport}: $trigger", IllegalArgumentException::class.java) {
                ConfigValidation.validate(config(listOf(device), rule(device, trigger)))
            }
        }
    }

    @Test fun allowsSingleKeyAndCombinationPrefixWithinEffectiveDeviceAndAppScope() {
        val combo = rule(usb, chord)
        val single = rule(usb, Trigger(prefix)).copy(id = "single", packageName = "com.example.editor")
        ConfigValidation.validate(config(listOf(usb), combo, single))
        ConfigValidation.validate(config(listOf(usb), combo, single.copy(enabled = false)))
        ConfigValidation.validate(config(listOf(usb, ble), combo, single.copy(deviceId = ble.id)))
        val passthrough = combo.copy(id = "override", packageName = single.packageName, action = OutputAction.Passthrough)
        ConfigValidation.validate(config(listOf(usb), combo, single, passthrough))
        val passthroughSingle = single.copy(id = "passthrough-single", action = OutputAction.Passthrough)
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(config(listOf(usb), combo, passthroughSingle))
        }

        val duplicate = assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(config(listOf(usb), combo, combo.copy(id = "duplicate")))
        }
        assertEquals("同一设备和应用范围内已经有这个触发键", duplicate.message)
        val reverse = rule(usb, Trigger(prefix, tourBoxPrefix = button)).copy(id = "reverse")
        ConfigValidation.validate(config(listOf(usb), combo, reverse))
    }

    @Test fun transportAliasCanReserveAlongsideSpecificRulesOnTheSameDevice() {
        val alias = usb.copy(id = "tourbox:usb")
        val single = rule(alias, Trigger(prefix)).copy(id = "legacy")
        ConfigValidation.validate(config(listOf(usb, alias), rule(usb, chord), single))
        ConfigValidation.validate(config(listOf(ble, alias), rule(ble, chord), single))
    }

    @Test fun abKeyCannotAlsoBeUsedAsACombinationPrefix() {
        val ab = rule(usb, Trigger(prefix)).copy(
            sendMode = SendMode.AB,
            extraActions = listOf(tap),
        )
        val combo = rule(usb, Trigger(button, tourBoxPrefix = prefix))
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(config(listOf(usb), ab, combo))
        }
    }

    @Test fun prefixSingleRejectsActionsThatMustStartWhileTheKeyIsHeld() {
        val combo = rule(usb, Trigger(button, tourBoxPrefix = prefix))
        val hold = rule(usb, Trigger(prefix)).copy(action = tap.copy(mode = KeyMode.HOLD))
        val longPress = rule(usb, Trigger(prefix, gesture = TriggerGesture.LONG_PRESS))
        for (single in listOf(hold, longPress)) {
            assertThrows(IllegalArgumentException::class.java) {
                ConfigValidation.validate(config(listOf(usb), combo, single.copy(id = single.trigger.gesture.name)))
            }
        }
    }

    private fun rule(device: DeviceIdentity, trigger: Trigger) = Rule("rule", device.id, trigger, action = tap)

    private fun config(devices: List<DeviceIdentity>, vararg rules: Rule) =
        MappingConfig(profiles = listOf(Profile("default", "Test", devices, rules.toList())))

    private fun encodedTrigger(contents: String) = Json.parseToJsonElement(contents).jsonObject
        .getValue("profiles").jsonArray.single().jsonObject.getValue("rules").jsonArray.single().jsonObject
        .getValue("trigger").jsonObject
}
