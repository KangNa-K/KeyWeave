package com.knj.keyweave.ui

import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.HidDiagram
import com.knj.keyweave.model.HidSettings
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.PhysicalControl
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Rule
import com.knj.keyweave.model.SystemAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HidDiagramTest {
    private val k = DeviceIdentity("q36-k", "Q36 Pro for KM Keyboard", Transport.HID)
    private val v = DeviceIdentity("q36-v", "ShanWan Q36 Pro", Transport.HID)
    private val x = DeviceIdentity("q36-x", "Xbox Wireless Controller", Transport.HID, 0x045e, 0x02fd)

    @Test fun explicitQ36NamesRecognizeKeyboardAndTouchModes() {
        val config = MappingConfig()
        for (device in listOf(k, v, k.copy(name = "Q36ProXKV"), k.copy(name = "Q36P"))) {
            assertEquals(DeviceDiagram.Q36Pro, config.padDiagram(device))
        }
        for (device in listOf(x, x.copy(name = "Other gamepad"), k.copy(name = "Q36Plus"),
            k.copy(name = "Q36 for KM"), k.copy(transport = Transport.TOURBOX_BLE))) {
            assertNull(config.padDiagram(device))
        }
    }

    @Test fun manualSelectionSurvivesReloadAndAppliesOnlyToItsDescriptor() {
        val config = ConfigStore.decode(ConfigStore.encode(MappingConfig().withHidDiagram(x, HidDiagram.Q36_PRO)))
        assertEquals(DeviceDiagram.Q36Pro, config.padDiagram(x))
        assertEquals(DeviceDiagram.Q36Pro, config.padDiagram(x.copy(name = "Renamed controller")))
        assertNull(config.padDiagram(x.copy(id = "genuine-xbox")))
        assertNull(config.padDiagram(x.copy(transport = Transport.TOURBOX_BLE)))
        assertNull(config.withHidDiagram(x, null).padDiagram(x))
        assertEquals(DeviceDiagram.Q36Pro, config.withHidDiagram(k, null).padDiagram(k))
    }

    @Test fun choosingDiagramPreservesModeSpecificIdentitiesRulesAndCalibration() {
        val rule = Rule("k-rule", k.id, Trigger(InputControl.Key(29, 30)), action = OutputAction.System(SystemAction.BACK))
        val settings = HidSettings(bindings = listOf(PhysicalControl(5, InputControl.Key(29, 30))))
        val original = MappingConfig(
            profiles = listOf(Profile("default", "Default", devices = listOf(k, v, x), rules = listOf(rule))),
            hidSettings = mapOf(k.id to settings),
        )
        val selected = ConfigStore.decode(ConfigStore.encode(original.withHidDiagram(x, HidDiagram.Q36_PRO)))
        assertEquals(original.profiles, selected.profiles)
        assertEquals(original.hidSettings, selected.hidSettings)
        assertNull(selected.hidSettings[x.id])
        assertEquals(original, selected.withHidDiagram(x, null))
    }

    @Test fun olderConfigsDefaultToAutomaticRecognition() {
        val config = ConfigStore.decode("""{"version":5}""")
        assertEquals(emptyMap<String, HidDiagram>(), config.hidDiagrams)
        assertEquals(DeviceDiagram.Q36Pro, config.padDiagram(k))
        assertNull(config.padDiagram(x))
    }

    @Test fun customDeviceBindingsKeepTheirExistingDiagram() {
        val config = MappingConfig(customDevices = listOf(
            CustomDeviceTemplate("custom", "My controls", boundDeviceIds = listOf(x.id, k.id)),
        )).withHidDiagram(x, HidDiagram.Q36_PRO)
        assertNull(config.padDiagram(x))
        assertNull(config.padDiagram(k))
    }

    @Test fun invalidDiagramTargetsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MappingConfig().withHidDiagram(x.copy(id = " "), HidDiagram.Q36_PRO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MappingConfig().withHidDiagram(x.copy(transport = Transport.TOURBOX_USB), HidDiagram.Q36_PRO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConfigValidation.validate(MappingConfig(hidDiagrams = mapOf("" to HidDiagram.Q36_PRO)))
        }
    }

    @Test fun knownQ36ModeFollowsSingleRecognizedConnectedMode() {
        val state = UiState(MappingConfig(), devices = listOf(UiDevice(k, connected = false), UiDevice(v)))
        assertEquals(v, state.startupDevice(k))
        assertEquals(v, state.q36ModeReplacement(k))
        assertNull(state.copy(devices = listOf(UiDevice(x))).q36ModeReplacement(k))
        val selected = state.copy(config = state.config.withHidDiagram(x, HidDiagram.Q36_PRO), devices = listOf(UiDevice(x)))
        assertEquals(x, selected.startupDevice(k))
        assertEquals(x, selected.q36ModeReplacement(k))
        assertNull(selected.q36ModeReplacement(x.copy(id = "genuine-xbox")))
    }

    @Test fun modeFollowingRequiresDisconnectedPreviousAndSingleConfirmedCandidate() {
        val state = UiState(MappingConfig().withHidDiagram(x, HidDiagram.Q36_PRO), devices = listOf(UiDevice(x)))
        assertNull(state.copy(devices = listOf(UiDevice(k), UiDevice(x))).q36ModeReplacement(k))
        assertNull(state.copy(devices = listOf(UiDevice(x), UiDevice(v))).q36ModeReplacement(k))
        assertNull(state.copy(devices = listOf(UiDevice(x, needsConfirmation = true))).q36ModeReplacement(k))
        assertNull(state.copy(devices = listOf(UiDevice(x, connected = false))).q36ModeReplacement(k))
        assertNull(state.q36ModeReplacement(k, setOf(x.id)))
        assertNull(state.q36ModeReplacement(k, setOf(k.id)))
        assertNull(state.q36ModeReplacement(k.copy(name = "Keyboard")))
        assertNull(state.q36ModeReplacement(null))
    }
}
