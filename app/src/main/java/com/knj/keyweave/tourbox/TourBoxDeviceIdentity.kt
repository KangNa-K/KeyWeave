package com.knj.keyweave.tourbox

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import java.security.MessageDigest

/** Identifies connected devices and exposes the transport-wide aliases used by migration. */
internal object TourBoxDeviceIdentity {
    // Legacy migration uses these aliases. Connected devices always have a suffix.
    const val USB_ID = "tourbox:usb"
    const val BLE_ID = "tourbox:ble"
    val genericDevices = listOf(
        DeviceIdentity(USB_ID, "TourBox 通用", Transport.TOURBOX_USB),
        DeviceIdentity(BLE_ID, "TourBox 通用", Transport.TOURBOX_BLE),
    )

    fun usb(vendorId: Int, productId: Int, manufacturer: String?, name: String?, serial: String?): DeviceIdentity {
        val displayName = usbName(vendorId, productId, manufacturer, name)
        val vendor = vendorId.toString(16).padStart(4, '0')
        val product = productId.toString(16).padStart(4, '0')
        val unit = serial?.takeUnless(String::isBlank)?.let { "serial:$it" }
            ?: "model:${displayName.lowercase().replace(' ', '-')}"
        return DeviceIdentity("$USB_ID:$vendor:$product:$unit", displayName, Transport.TOURBOX_USB, vendorId, productId)
    }

    fun ble(address: String, name: String): DeviceIdentity {
        val addressDigest = MessageDigest.getInstance("SHA-256")
            .digest(address.uppercase().encodeToByteArray())
            .toHexString()
        return DeviceIdentity("$BLE_ID:$addressDigest", modelName(name) ?: name, Transport.TOURBOX_BLE)
    }

    private val brand = Regex("tour[\\s_-]*box", RegexOption.IGNORE_CASE)

    fun isTourBox(name: String?): Boolean = name != null && brand.containsMatchIn(name)

    fun modelName(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val normalized = name.lowercase().filter { it.isLetterOrDigit() || it == '+' }
        val model = normalized.substringAfter("tourbox")
        return when {
            model.startsWith("eliteplus") || model.startsWith("elite+") -> "TourBox Elite Plus"
            model.startsWith("elite") -> "TourBox Elite"
            model.startsWith("neo") -> "TourBox NEO"
            model.startsWith("lite") -> "TourBox Lite"
            else -> null
        }
    }

    fun bleName(advertised: String?, cached: String?): String? =
        listOfNotNull(advertised, cached).filter(::isTourBox)
            .firstOrNull { modelName(it) != null }
            ?: listOfNotNull(advertised, cached).firstOrNull(::isTourBox)

    /** A TourBox can advertise its service before Android has populated its cached name. */
    fun isBleCandidate(advertised: String?, cached: String?, hasTourBoxService: Boolean): Boolean =
        hasTourBoxService || bleName(advertised, cached) != null

    // TuxBox's USB supervisor and udev rules document these firmware IDs.
    // Keep both the STMicroelectronics IDs documented by TuxBox and the IDs used by
    // earlier Elite firmware. Elite and Elite Plus share the same USB protocol.
    private fun isEliteUsbId(vendor: Int, product: Int): Boolean =
        (vendor == 0x0483 && product == 0x5741) ||
            (vendor == 0x0483 && product == 0x5740) ||
            (vendor == 0xC251 && product == 0x2005)

    fun supportsHaptics(device: DeviceIdentity): Boolean = when (modelName(device.name)) {
        "TourBox Elite", "TourBox Elite Plus" -> true
        null -> device.transport == Transport.TOURBOX_USB && isEliteUsbId(device.vendorId, device.productId)
        else -> false
    }

    private fun isNeoUsbId(vendor: Int, product: Int): Boolean =
        (vendor == 0x2E3C && product == 0x5740) || (vendor == 0xCAFE && product == 0x4001)

    fun matchesUsb(vendor: Int, product: Int, manufacturer: String?, name: String?, cdc: Boolean): Boolean =
        cdc && (isEliteUsbId(vendor, product) || isNeoUsbId(vendor, product) ||
            isTourBox(manufacturer) || isTourBox(name))

    fun usbName(vendor: Int, product: Int, manufacturer: String?, name: String?): String =
        modelName(name) ?: modelName(manufacturer)
            ?: if (isNeoUsbId(vendor, product)) "TourBox NEO" else "TourBox"

    fun requiresUsbUnlockReply(vendor: Int, product: Int, manufacturer: String?, name: String?): Boolean =
        !isEliteUsbId(vendor, product) && !isTourBox(manufacturer) && !isTourBox(name)

    // The shared Elite/Elite Plus ID and unbranded CDC candidates need explicit selection.
    fun requiresUsbConfirmation(vendor: Int, product: Int, manufacturer: String?, name: String?): Boolean =
        isEliteUsbId(vendor, product) || requiresUsbUnlockReply(vendor, product, manufacturer, name)
}
