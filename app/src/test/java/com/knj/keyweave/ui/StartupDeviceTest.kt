package com.knj.keyweave.ui

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.model.Profile
import com.knj.keyweave.model.Transport
import com.knj.keyweave.tourbox.TourBoxPress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupDeviceTest {
    private val elite = DeviceIdentity("tourbox:usb:elite", "TourBox Elite", Transport.TOURBOX_USB, 0xc251, 0x2005)
    private val plus = DeviceIdentity("tourbox:ble:plus", "TourBox Elite Plus", Transport.TOURBOX_BLE)
    private val keyboard = DeviceIdentity("keyboard", "Keyboard", Transport.HID)

    @Test
    fun quickStartHidesWhenSelectedDeviceAndAccessibilityAreReadyEvenWithoutRules() {
        val state = UiState(configWith(elite), devices = listOf(UiDevice(elite), UiDevice(keyboard)),
            devicesLoaded = true, tourBoxConnected = true, accessibility = AccessibilityStatus.CONNECTED)
        val profile = state.config.activeProfile
        assertFalse(state.needsQuickStart(profile, elite.id))
        assertFalse(state.needsQuickStart(profile, keyboard.id))
        assertFalse(state.needsQuickStart(profile, null))
        assertTrue(state.copy(accessibility = AccessibilityStatus.OFF).needsQuickStart(profile, elite.id))
        val offline = state.copy(tourBoxConnected = false, devices = listOf(UiDevice(elite, false), UiDevice(keyboard)))
        assertTrue(offline.needsQuickStart(profile, elite.id))
        assertFalse(offline.copy(devicesLoaded = false).needsQuickStart(profile, elite.id))
    }

    @Test
    fun onlineMicroReplacesItsOfflineModeOnlyWhenUnambiguous() {
        val k = DeviceIdentity("k", "8BitDo Micro keyboard", Transport.HID, 0x2dc8, 0x9021)
        val d = DeviceIdentity("d", "8BitDo Micro gamepad", Transport.HID, 0x2dc8, 0x9020)
        val state = UiState(configWith(k), devices = listOf(UiDevice(k, connected = false), UiDevice(d), UiDevice(keyboard)))
        assertEquals(d, state.startupDevice(k))
        assertEquals(keyboard, state.startupDevice(keyboard))
        assertEquals(k, state.copy(devices = listOf(UiDevice(d, needsConfirmation = true))).startupDevice(k))
        assertEquals(k, state.copy(devices = state.devices + UiDevice(d.copy(id = "another"))).startupDevice(k))
        assertEquals(k, state.copy(devices = listOf(UiDevice(k), UiDevice(d))).startupDevice(k))
    }

    @Test
    fun connectedTourBoxWinsOverRecentAndSavedDevice() {
        val state = UiState(configWith(elite), devices = listOf(UiDevice(elite, connected = false), UiDevice(plus)),
            tourBoxConnected = true, devicesLoaded = true)
        assertEquals(plus, state.startupDevice(recent = elite))
        assertEquals(TourBoxLaunchTarget(plus.id, TourBoxDiagramModel.ELITE_PLUS, null),
            state.tourBoxLaunchTarget { if (it == elite.id) TourBoxDiagramModel.ELITE else null })
    }

    @Test
    fun rememberedIdentityRestoresOfflineWithoutRules() {
        val state = UiState(configWith(plus), devices = listOf(UiDevice(keyboard)), devicesLoaded = true)
        assertEquals(elite, state.startupDevice(decodeRecentDevice(encodeRecentDevice(elite))))
        assertEquals(keyboard, state.copy(devices = emptyList()).startupDevice(recent = keyboard))
        assertNull(decodeRecentDevice("invalid"))
    }

    @Test
    fun savedTourBoxesAreDeduplicatedAcrossProfilesBeforeFallingBackToHid() {
        val state = UiState(
            MappingConfig(profiles = listOf(Profile("default", "Default", listOf(elite)), Profile("other", "Other", listOf(elite)))),
            devices = listOf(UiDevice(keyboard)),
            devicesLoaded = true,
        )
        assertEquals(elite, state.startupDevice(recent = null))
        assertEquals(keyboard, state.copy(config = configWith(elite, plus)).startupDevice(recent = null))
    }

    @Test
    fun allDevicesIsTheFallbackWithoutOneUsableHid() {
        val state = UiState(configWith(), devicesLoaded = true)
        assertNull(state.startupDevice(recent = null))
        assertNull(state.copy(devices = listOf(UiDevice(keyboard, needsConfirmation = true))).startupDevice(recent = null))
        assertNull(state.copy(devices = listOf(UiDevice(keyboard, connected = false))).startupDevice(recent = null))
        assertNull(state.copy(devices = listOf(UiDevice(keyboard), UiDevice(keyboard.copy(id = "second"))))
            .startupDevice(recent = null))
    }

    @Test
    fun onlyConfirmedLiveTourBoxConnectionsAreEligible() {
        val offline = UiState(configWith(elite), devices = listOf(UiDevice(elite, connected = false), UiDevice(keyboard)),
            devicesLoaded = true)
        assertEquals(elite, offline.startupDevice(recent = elite))
        assertNull(offline.tourBoxLaunchTarget { TourBoxDiagramModel.ELITE })
        assertNull(offline.copy(tourBoxConnecting = true).tourBoxLaunchTarget { null })
        assertNull(offline.copy(devices = listOf(UiDevice(elite, needsConfirmation = true)), tourBoxConnected = true)
            .tourBoxLaunchTarget { null })
        assertNull(offline.copy(devices = listOf(UiDevice(keyboard))).tourBoxLaunchTarget { null })
    }

    @Test
    fun introCanUseOfflineArtworkWithoutSelectingOrConnectingADevice() {
        val state = UiState(configWith(), devicesLoaded = true)
        assertEquals(TourBoxDiagramModel.ELITE, state.introModel(null) { null })
        assertEquals(TourBoxDiagramModel.NEO, state.introModel(keyboard) { id ->
            if (id == "offline") TourBoxDiagramModel.NEO else null
        })
        assertNull(state.startupDevice(null))
        assertNull(state.tourBoxLaunchTarget { null })
    }

    @Test
    fun introPrefersTheLiveDeviceThenRecentThenSavedTourBox() {
        val offline = UiState(configWith(keyboard, plus), devicesLoaded = true)
        assertEquals(TourBoxDiagramModel.ELITE_PLUS, offline.introModel(keyboard) { null })
        assertEquals(TourBoxDiagramModel.ELITE, offline.introModel(elite) { null })
        assertEquals(TourBoxDiagramModel.LITE, offline.introModel(elite) { id ->
            if (id == elite.id) TourBoxDiagramModel.LITE else null
        })
        val connected = offline.copy(devices = listOf(UiDevice(plus)), tourBoxConnected = true)
        assertEquals(TourBoxDiagramModel.ELITE_PLUS, connected.introModel(elite) { null })
    }

    @Test
    fun usesEachLiveModelUnlessThatDeviceHasAnOverride() {
        for (model in TourBoxDiagramModel.entries) {
            val device = plus.copy(name = model.title)
            val state = UiState(configWith(), devices = listOf(UiDevice(device)), tourBoxConnected = true)
            assertEquals(TourBoxLaunchTarget(device.id, model, null), state.tourBoxLaunchTarget { null })
        }

        val state = UiState(configWith(), devices = listOf(UiDevice(plus)), tourBoxConnected = true)
        val unknown = state.copy(devices = listOf(UiDevice(plus.copy(name = "TourBox"))))
        assertNull(unknown.tourBoxLaunchTarget { null })
        val override = TourBoxLaunchTarget(plus.id, TourBoxDiagramModel.LITE, null)
        assertEquals(override, state.tourBoxLaunchTarget { TourBoxDiagramModel.LITE })
        assertEquals(override, unknown.tourBoxLaunchTarget { TourBoxDiagramModel.LITE })
    }

    @Test
    fun disconnectReplacementOrNewInputInterruptsTheLockedTarget() {
        val pressed = TourBoxPress(plus.id, InputControl.TourBox(0x01, false), prefix = null, sequence = 7)
        val state = UiState(configWith(), devices = listOf(UiDevice(plus)), tourBoxConnected = true,
            latestTourBoxPress = pressed)
        val intro = requireNotNull(state.tourBoxLaunchTarget { null })
        assertFalse(intro.interruptedBy(state))
        assertFalse(intro.interruptedBy(state.copy(latestTourBoxPress = pressed.copy(deviceId = elite.id))))
        assertTrue(intro.interruptedBy(state.copy(latestTourBoxPress = pressed.copy(sequence = 8))))
        assertTrue(intro.interruptedBy(state.copy(tourBoxConnected = false)))
        assertTrue(intro.interruptedBy(state.copy(devices = listOf(UiDevice(elite)))))
    }

    private fun configWith(vararg devices: DeviceIdentity) =
        MappingConfig(profiles = listOf(Profile("default", "Default", devices.toList())))
}
