package com.knj.keyweave.ui

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.isMicro
import kotlinx.serialization.json.Json

internal val UiState.connectedTourBox: DeviceIdentity?
    get() = if (tourBoxConnected) {
        devices.firstOrNull { it.connected && !it.needsConfirmation && it.identity.transport != Transport.HID }?.identity
    } else null

internal fun UiState.startupDevice(recent: DeviceIdentity?, removedIds: Set<String> = emptySet()): DeviceIdentity? {
    connectedTourBox?.let { return it }
    q36ModeReplacement(recent, removedIds)?.let { return it }
    // D and K modes can present different HID identities for the same Micro.
    if (recent?.isMicro == true && devices.none { it.identity.id == recent.id && it.connected }) {
        devices.singleOrNull { it.connected && !it.needsConfirmation && it.identity.isMicro }?.let { return it.identity }
    }
    return recent?.takeUnless { it.id in removedIds } ?: config.profiles.asSequence().flatMap { it.devices.asSequence() }
        .filter { it.transport != Transport.HID && it.id !in removedIds }.distinctBy { it.id }.toList().singleOrNull()
        ?: devices.singleOrNull { it.connected && !it.needsConfirmation && it.identity.transport == Transport.HID }?.identity
}

internal fun UiState.q36ModeReplacement(
    previous: DeviceIdentity?,
    removedIds: Set<String> = emptySet(),
): DeviceIdentity? {
    if (previous == null || previous.id in removedIds || config.padDiagram(previous) != DeviceDiagram.Q36Pro ||
        devices.any { it.identity.id == previous.id && it.connected }) return null
    return devices.singleOrNull {
        it.connected && !it.needsConfirmation && it.identity.id !in removedIds &&
            config.padDiagram(it.identity) == DeviceDiagram.Q36Pro
    }?.identity
}

internal data class TourBoxLaunchTarget(
    val deviceId: String,
    val model: TourBoxDiagramModel,
    val initialPressSequence: Long?,
) {
    fun interruptedBy(state: UiState): Boolean = state.connectedTourBox?.id != deviceId ||
        state.latestTourBoxPress?.let { it.deviceId == deviceId && it.sequence != initialPressSequence } == true
}

internal fun UiState.tourBoxLaunchTarget(modelOverride: (String) -> TourBoxDiagramModel?): TourBoxLaunchTarget? {
    val device = connectedTourBox ?: return null
    val model = modelOverride(device.id) ?: TourBoxDiagramModel.detectedFromName(device.name) ?: return null
    val initialPress = latestTourBoxPress?.takeIf { it.deviceId == device.id }
    return TourBoxLaunchTarget(device.id, model, initialPress?.sequence)
}

internal fun UiState.introModel(
    recent: DeviceIdentity?,
    modelOverride: (String) -> TourBoxDiagramModel?,
): TourBoxDiagramModel {
    val device = connectedTourBox ?: recent?.takeUnless { it.transport == Transport.HID }
        ?: config.profiles.firstOrNull { it.id == config.activeProfileId }?.devices?.firstOrNull { it.transport != Transport.HID }
    return modelOverride(device?.id ?: "offline") ?: TourBoxDiagramModel.detectedFromName(device?.name)
        ?: TourBoxDiagramModel.ELITE
}

internal fun encodeRecentDevice(device: DeviceIdentity): String = Json.encodeToString(DeviceIdentity.serializer(), device)

internal fun decodeRecentDevice(value: String): DeviceIdentity? = runCatching {
    Json.decodeFromString(DeviceIdentity.serializer(), value).takeIf { it.id.isNotBlank() && it.name.isNotBlank() }
}.getOrNull()
