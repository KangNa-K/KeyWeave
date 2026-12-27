package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidProbeTargetTest {
    private val left = DeviceIdentity("selected", "Nintendo Switch Left Joy-Con", Transport.HID, 0x057e, 0x2006)
    private val right = left.copy(name = "Nintendo Switch Right Joy-Con", productId = 0x2007)
    private val path = "/sys/devices/virtual/misc/uhid/0005:057E:2006.0061"

    private fun hub(id: Int, name: String, descriptor: String, sysfs: String = path) = """
        |    $id: $name
        |      Path: /dev/input/event$id
        |      Descriptor: $descriptor
        |      SysfsDevicePath: $sysfs
        |      Identifier: bus=0x0005, vendor=0x057e, product=0x2006, version=0x0001
    """.trimMargin() + "\n"

    private val pad = hub(17, left.name, left.id)
    private val imu = hub(18, "${left.name} (IMU)", "motion")
    private val readers = """
        Input Reader State:
          Device 5: ${left.name}
            EventHub Devices: [ 17 ]
          Device 6: ${left.name} (IMU)
            EventHub Devices: [ 18 ]
    """.trimIndent()

    private fun dump(entries: String = pad + imu, groups: String = readers) =
        "Event Hub State:\n  Devices:\n" + entries + groups

    private fun gyro(input: String, device: DeviceIdentity = left) =
        HidProbeTarget.resolve(input.lineSequence(), device, gyroOnly = true)

    @Test fun onlyGyroDiscoveryIncludesTheOtherReaderForTheSameLeftOrRightController() {
        for (device in listOf(left, right, left.copy(name = "Joy-Con (L)"), right.copy(name = "Joy-Con (R)"))) {
            val product = device.productId.toString(16)
            val input = dump().replace(left.name, device.name).replace("2006", product)
            val ordinary = HidProbeTarget.resolve(input.lineSequence(), device)!!
            assertEquals(listOf(17), ordinary.nodes.map { it.hubId })
            assertEquals(path.replace("2006", product), ordinary.joyConSysfsPath)

            for (suffix in listOf("(IMU)", "IMU")) {
                val target = gyro(input.replace("(IMU)", suffix), device)!!
                assertEquals(ordinary.readerId, target.readerId)
                assertEquals(ordinary.joyConSysfsPath, target.joyConSysfsPath)
                assertEquals(listOf(17, 18), target.nodes.map { it.hubId })
                val sensor = target.nodes.single { it.isMotionSensor }
                assertEquals(device.copy(id = "motion", name = "${device.name} $suffix"), sensor.device)
            }
        }
    }

    @Test fun sameModelOnAnotherInstanceCannotSupplyTheImu() {
        val otherPath = path.replace(".0061", ".0062")
        val foreign = hub(19, "${left.name} (IMU)", "foreign", otherPath)
        val groups = readers + "\n  Device 7: ${left.name} (IMU)\n    EventHub Devices: [ 19 ]"
        val target = gyro(dump(pad + foreign + imu, groups))!!
        assertEquals(listOf(17, 18), target.nodes.map { it.hubId })
        val isolated = gyro(dump(pad + imu.replace(path, otherPath)))!!
        assertEquals(listOf(17), isolated.nodes.map { it.hubId })
        assertEquals(path, isolated.joyConSysfsPath)
        assertNotEquals(target, gyro(dump().replace(path, otherPath)))
        assertNotEquals(target, gyro(dump().replace("Device 6:", "Device 9:")))
    }

    @Test fun pathComesFromTheSelectedPadEvenWithoutAnImuReader() {
        val padOnly = readers.substringBefore("  Device 6:")
        assertEquals(path, gyro(dump(pad, padOnly))!!.joyConSysfsPath)
        val missingPath = pad.lineSequence().filterNot { "SysfsDevicePath:" in it }.joinToString("\n")
        val target = gyro(dump(missingPath + imu))!!
        assertNull(target.joyConSysfsPath)
        assertEquals(listOf(17), target.nodes.map { it.hubId })
    }

    @Test fun unverifiedPathsAndNamesCannotAuthorizeHidrawOrAnotherReader() {
        for (invalid in listOf(
            "", "/dev/input/event17", path.replace("/sys/devices/", "/tmp/"),
            path.replace("uhid/", "uhid/../"), path.replace("0005:", "0003:"),
            path.replace("057E:", "1234:"), path.replace("2006.", "2007."),
            path.substringBeforeLast('.'), "$path/input/input18", "${path}0",
        )) {
            val target = gyro(dump().replace(path, invalid))!!
            assertNull(invalid, target.joyConSysfsPath)
            assertEquals(invalid, listOf(17), target.nodes.map { it.hubId })
        }
        for (name in listOf(right.name, "Control Pad", "Joy-Con (R)", "${left.name} extra")) {
            val target = gyro(dump().replace(left.name, name), left.copy(name = name))!!
            assertNull(name, target.joyConSysfsPath)
            assertEquals(listOf(17), target.nodes.map { it.hubId })
        }
        val other = gyro(dump().replace("057e", "1234").replace("057E", "1234"), left.copy(vendorId = 0x1234))!!
        assertNull(other.joyConSysfsPath)
        assertTrue(other.nodes.none { it.isMotionSensor })
    }

    @Test fun rejectsInvalidOrAmbiguousImuIdentity() {
        for (invalid in listOf(
            imu.replace(left.name, right.name), imu.replace("(IMU)", "Gyroscope"),
            imu.replace("bus=0x0005", "bus=0x0003"), imu.replace("vendor=0x057e", "vendor=0x1234"),
            imu.replace("product=0x2006", "product=0x2007"), imu.replace("event18", "event17"),
            imu.replace("event18", "event18/.."), imu.replace("motion", ""), imu.replace("motion", left.id),
            imu.replace("SysfsDevicePath:", "SysfsDevicePath: $path\n      SysfsDevicePath:"),
            imu + hub(19, "${left.name} (IMU)", "another"),
            imu + hub(19, left.name, "duplicatePad"),
            imu + hub(19, "Other", "motion", path.replace(".0061", ".0062")),
        )) assertNull(invalid, gyro(dump(pad + invalid)))
        assertNull(gyro(dump(groups = readers.substringBefore("  Device 6:"))))
        assertNull(gyro(dump(groups = readers.replace("[ 18 ]", "[ 18 19 ]"))))
    }

    @Test fun legacyDumpsStayRestrictedToTheSelectedNodeOrItsOwnReader() {
        val ungrouped = gyro(dump(groups = ""))!!
        assertEquals(path, ungrouped.joyConSysfsPath)
        assertEquals(listOf(17), ungrouped.nodes.map { it.hubId })
        val grouped = readers.substringBefore("  Device 6:").replace("[ 17 ]", "[ 17 18 ]")
        val legacy = dump(groups = grouped).lineSequence().filterNot { "SysfsDevicePath:" in it }.joinToString("\n")
        val target = gyro(legacy)!!
        assertNull(target.joyConSysfsPath)
        assertEquals(listOf(17, 18), target.nodes.map { it.hubId })
        assertEquals(listOf(17, 18), gyro(dump(groups = grouped))!!.nodes.map { it.hubId })
        assertNull(gyro(dump(pad + imu.replace(".0061", ".0062"), grouped)))
    }
}
