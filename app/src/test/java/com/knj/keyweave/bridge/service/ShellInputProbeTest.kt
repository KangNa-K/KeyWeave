package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.JoyConEdge
import com.knj.keyweave.model.Transport
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ShellInputProbeTest {
    private val device = DeviceIdentity("selected", "Control Pad", Transport.HID, 0x1234, 0xabcd)
    private val entry = """
    17: Control Pad
      Path: /dev/input/event12
      Enabled: true
      Descriptor: selected
      Identifier: bus=0x0003, vendor=0x1234, product=0xabcd, version=0x0001
"""
    private val dump = "Event Hub State:\n  Devices:$entry"
    private val header = """
        add device 1: /dev/input/event12
          bus:      0003
          vendor    1234
          product   abcd
          version   0001
          name:     "Control Pad"
          location: "ignored"
          id:       "ignored"
        0001 001e 00000001
    """.trimIndent()

    private val mouse = entry.replace("17:", "18:").replace("event12", "event13")
        .replace("selected", "mouse").replace("Control Pad", "Mouse")
    private val dial = mouse.replace("18:", "19:").replace("event13", "event14")
        .replace("mouse", "dial").replace("Mouse", "Dial")
    private val grouped = dump + mouse + dial + """
Input Reader State (Nums of device: 1):
  Device 5: Control Pad
    EventHub Devices: [ 17 19 18 ]
"""
    private val motionDump = grouped.replace("Dial", "Control Pad Motion Sensors")
    private val motionCapabilities = """
          events:
            ABS (0003): 0003  : value 0, min -2097152, max 2097152, fuzz 16, flat 0, resolution 1024
                        0004  : value 0, min -2097152, max 2097152, fuzz 16, flat 0, resolution 1024
                        0005  : value 0, min -2097152, max 2097152, fuzz 16, flat 0, resolution 1024
          input props:
            INPUT_PROP_ACCELEROMETER
    """.trimIndent()
    private val motionHeader = header.substringBefore("\n0001 ").replace("event12", "event14")
        .replace("Control Pad", "Control Pad Motion Sensors") + "\n" + motionCapabilities
    private val gyroFrame = """
        0003 0003 00000400
        0003 0004 fffffc00
        0003 0005 00000800
        0000 0000 00000000
    """.trimIndent()

    @Test fun motionNodeNamesMatchDedicatedDriverNodesWithoutSubstringMatches() {
        val node = HidProbeTarget.resolve(dump.lineSequence(), device)!!.nodes.single()
        for (name in listOf("Wireless Controller Motion Sensors", "Joy-Con (L) (IMU)", "Pad Gyroscope")) {
            assertTrue(name, node.copy(name = name).isMotionSensor)
        }
        for (name in listOf("Motion Controller", "Simulator", "Gyro Gamepad", "Sensor Pad", "Mouse")) {
            assertFalse(name, node.copy(name = name).isMotionSensor)
        }
    }

    @Test fun gyroOnlyReadsTheVerifiedMotionNodeAndReadiesBeforeItsFirstSample() {
        val commands = mutableListOf<List<String>>()
        val stream = motionHeader + "\n" + gyroFrame + "\n0003 0003 00000000\n0000 0000 00000000"
        val updates = runProbe(motionDump, stream, motionDump, commands, gyroOnly = true)
        val discovery = listOf("/system/bin/dumpsys", "input")
        assertEquals(listOf(discovery, listOf("/system/bin/getevent", "-v110", "/dev/input/event14"), discovery), commands)
        assertEquals("GYRO_READY", updates.first())
        assertEquals(1, updates.count { it == "GYRO_READY" })
        assertEquals(2, updates.count { it.startsWith("GYRO:") })
        assertTrue(updates[1].startsWith("GYRO:0.017453292:-0.017453292:0.034906585:"))
        assertTrue(updates[2].startsWith("GYRO:0.0:-0.017453292:0.034906585:"))
        assertTrue(updates.last().contains("断开"))
    }

    @Test fun gyroOnlyUsesJoyConDriverResolutionsFromTheVerifiedStream() {
        fun joyCon(text: String) = text.replace("Control Pad", "Joy-Con (L)")
            .replace("Motion Sensors", "(IMU)").replace("1234", "057e").replace("abcd", "2006")
        val identity = device.copy(name = "Joy-Con (L)", vendorId = 0x057e, productId = 0x2006)
        val stream = joyCon(motionHeader).replace("resolution 1024", "resolution 14247") + "\n" + """
            0003 0003 000037a7
            0003 0004 ffffc859
            0003 0005 00006f4e
            0000 0000 00000000
        """.trimIndent()
        val updates = runProbe(joyCon(motionDump), stream, joyCon(motionDump), gyroOnly = true, selectedDevice = identity)
        assertEquals("GYRO_READY", updates.first())
        val axes = updates.single { it.startsWith("GYRO:") }.split(':').drop(1).take(3).map(String::toFloat)
        assertEquals((Math.PI / 180).toFloat(), axes[0], 0.000001f)
        assertEquals((-Math.PI / 180).toFloat(), axes[1], 0.000001f)
        assertEquals((Math.PI / 90).toFloat(), axes[2], 0.000001f)
    }

    @Test fun joyConCanReadAnImuOmittedFromAndroidsInputReader() {
        val name = "Nintendo Switch Left Joy-Con"
        val identity = device.copy(name = name, vendorId = 0x057e, productId = 0x2006)
        fun controller(text: String) = text.replace("Control Pad", name).replace("Motion Sensors", "(IMU)")
            .replace("bus=0x0003", "bus=0x0005").replace("bus:      0003", "bus:      0005")
            .replace("1234", "057e").replace("abcd", "2006")
        val padOnly = controller(dump)
        val root = "/sys/devices/virtual/misc/uhid/0005:057E:2006.0061/input"
        val links = mapOf(
            "event12" to "$root/input21/event12",
            "event14" to "$root/input22/event14",
            "event15" to "${root.replace(".0061", ".0062")}/input23/event15",
        )
        val commands = mutableListOf<List<String>>()
        val stream = controller(motionHeader) + "\n" + gyroFrame
        val updates = runProbe(padOnly, stream, padOnly, commands, gyroOnly = true, selectedDevice = identity,
            inputLinks = { links })
        assertEquals("/dev/input/event14", commands[1].last())
        assertEquals("GYRO_READY", updates.first())
        assertTrue(updates[1].startsWith("GYRO:"))
        val legacyName = runProbe(padOnly, stream.replace("(IMU)", "IMU"), padOnly,
            gyroOnly = true, selectedDevice = identity, inputLinks = { links })
        assertEquals("GYRO_READY", legacyName.first())
        assertTrue(legacyName[1].startsWith("GYRO:"))
        val wrongName = runProbe(padOnly, stream.replace("(IMU)", "Mouse"), padOnly,
            gyroOnly = true, selectedDevice = identity, inputLinks = { links })
        assertFalse(wrongName.any { it.startsWith("GYRO") })
        var reads = 0
        val changed = runProbe(padOnly, stream, padOnly, gyroOnly = true, selectedDevice = identity,
            inputLinks = { if (++reads == 1) links else links - "event14" })
        assertFalse(changed.any { it.startsWith("GYRO") })
    }

    @Test fun gyroOnlyRejectsUnverifiedUnitsBeforeReadinessOrBufferedSamples() {
        for (metadata in listOf(
            motionCapabilities.replace("INPUT_PROP_ACCELEROMETER", "<none>"),
            motionCapabilities.replace("resolution 1024", "resolution 0"),
            motionCapabilities.replace(", resolution 1024", ""),
            motionCapabilities.replace("0005  : value", "0002  : value"),
            motionCapabilities.replace("ABS (0003):", "REL (0002):"),
            "",
        )) {
            val commands = mutableListOf<List<String>>()
            val stream = motionHeader.replace(motionCapabilities, metadata) + "\n" + gyroFrame
            val updates = runProbe(motionDump, stream, motionDump, commands, gyroOnly = true)
            assertEquals(1, updates.size)
            assertTrue(updates.single().contains("分辨率"))
            assertEquals(2, commands.size)
        }
    }

    @Test fun gyroOnlyRejectsKeyboardMouseAndOrdinaryStickNodesWithoutOpeningThem() {
        for (name in listOf("Q36 Pro for KM Keyboard", "Motion Controller", "Simulator", "Gyro Gamepad", "Sensor Pad")) {
            val selected = device.copy(name = name)
            val inputDump = grouped.replace("Control Pad", name)
            val commands = mutableListOf<List<String>>()
            val finished = CountDownLatch(1)
            val updates = mutableListOf<String>()
            ShellInputProbe(selected, { message, done ->
                updates.add(message)
                if (done) finished.countDown()
            }, {}, gyroOnly = true, launch = { command ->
                commands.add(command)
                OutputProcess(inputDump)
            }).use {
                it.start()
                assertTrue(name, finished.await(2, TimeUnit.SECONDS))
            }
            assertEquals(listOf(listOf("/system/bin/dumpsys", "input")), commands)
            assertEquals(1, updates.size)
            assertTrue(updates.single().contains("当前连接模式未提供可读取的手柄陀螺仪"))
        }
    }

    @Test fun gyroOnlyRejectsUnownedAndAmbiguousMotionNodes() {
        for ((inputDump, reason) in listOf(
            (motionDump.replace("17 19 18", "17 18") + "  Device 6: Motion\n    EventHub Devices: [ 19 ]") to
                "当前连接模式未提供可读取的手柄陀螺仪",
            motionDump.replace("Mouse", "Other Motion Sensors") to "无法唯一确认",
        )) {
            val commands = mutableListOf<List<String>>()
            val updates = runProbe(inputDump, motionHeader, inputDump, commands, gyroOnly = true)
            assertEquals(listOf(listOf("/system/bin/dumpsys", "input")), commands)
            assertEquals(1, updates.size)
            assertTrue(updates.single().contains(reason))
        }
    }

    @Test fun gyroOnlyRechecksEveryIdentityBeforeEmittingBufferedSamples() {
        for ((stream, second) in listOf(
            motionHeader.replace("abcd", "1234") to motionDump,
            motionHeader.replace("Motion Sensors", "Other Motion Sensors") to motionDump,
            motionHeader to motionDump.replace("Descriptor: mouse", "Descriptor: replacement"),
            motionHeader to motionDump.replace("17 19 18", "17 18"),
        )) {
            val updates = runProbe(motionDump, stream + "\n" + gyroFrame, second, gyroOnly = true)
            assertEquals(1, updates.size)
            assertTrue(updates.single().contains("无法核实"))
        }
    }

    @Test fun gyroOnlyNeverReadiesOnMetadataNonGyroReportsOrEof() {
        for (events in listOf("", "0003 0000 00000001\n0000 0000 00000000",
            "0001 001e 00000001\n0000 0000 00000000", "0000 0000 00000000")) {
            val updates = runProbe(motionDump, motionHeader + "\n" + events, motionDump, gyroOnly = true)
            assertEquals(1, updates.size)
            assertTrue(updates.single().contains("断开"))
        }
    }

    @Test fun gyroOnlyStartsWhenOneAxisChangesAndOtherAxesKeepTheirInitialZero() {
        val stream = motionHeader + "\n0003 0003 00000400\n0000 0000 00000000"
        val updates = runProbe(motionDump, stream, motionDump, gyroOnly = true)
        assertEquals("GYRO_READY", updates.first())
        assertTrue(updates[1].startsWith("GYRO:0.017453292:0.0:0.0:"))
        assertEquals(1, updates.count { it == "GYRO_READY" })
        assertEquals(1, updates.count { it.startsWith("GYRO:") })
        assertTrue(updates.last().contains("断开"))
    }

    @Test fun gyroOnlyStaysUnreadyWhileTheVerifiedStreamIsSilentAndClosesIt() {
        val waiting = CountDownLatch(1)
        val destroyed = CountDownLatch(1)
        val messages = mutableListOf<String>()
        var closes = 0
        val probe = ShellInputProbe(device, { message, _ -> messages.add(message) }, { closes++ }, gyroOnly = true,
            launch = { command ->
                if (command.last() == "input") OutputProcess(motionDump)
                else object : OutputProcess("") {
                    private val stream = object : java.io.ByteArrayInputStream((motionHeader + "\n").toByteArray()) {
                        override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                            if (available() == 0) {
                                waiting.countDown()
                                destroyed.await(3, TimeUnit.SECONDS)
                            }
                            return super.read(bytes, off, len)
                        }
                    }
                    override fun getInputStream() = stream
                    override fun destroy() = destroyed.countDown()
                }
            })
        probe.use {
            it.start()
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            assertTrue(messages.isEmpty())
        }
        probe.close()
        assertTrue(destroyed.await(1, TimeUnit.SECONDS))
        assertEquals(1, closes)
        assertTrue(messages.isEmpty())
    }

    @Test fun gyroOnlyTerminatesOnSynDroppedBeforeOrAfterReadiness() {
        for (prefix in listOf("", gyroFrame + "\n")) {
            val stream = motionHeader + "\n" + prefix + "0000 0003 00000000\n" + gyroFrame
            val updates = runProbe(motionDump, stream, motionDump, gyroOnly = true)
            assertEquals(if (prefix.isEmpty()) 0 else 1, updates.count { it.startsWith("GYRO:") })
            assertEquals(if (prefix.isEmpty()) 0 else 1, updates.count { it == "GYRO_READY" })
            assertTrue(updates.last().contains("同步丢失"))
        }
    }

    @Test fun onlyReaderGroupMembersWithMatchingHardwareAreAccepted() {
        val other = grouped.replace("17 19 18", "17 18") + "  Device 6: Dial\n    EventHub Devices: [ 19 ]"
        val target = HidProbeTarget.resolve(other.lineSequence(), device)!!
        assertEquals(listOf(17, 18), target.nodes.map { it.hubId })
        for (invalid in listOf(
            grouped.replace(mouse, mouse.replace("0003", "0005")),
            grouped.replace(mouse, mouse.replace("abcd", "abcd0")),
            grouped.replace(mouse, mouse.replace("1234", "4321")),
            grouped.replace(mouse, mouse.replace("abcd", "4321")),
            grouped.replace("event13", "event12"), grouped.replace("event13", "event13/.."),
            grouped.replace("17 19 18", "17 18 18"), grouped.replace("17 19 18", "17 18 21"),
            grouped.replace("17 19 18", "17 18 x"), grouped.replace("17 19 18", "18 19"),
            grouped + "  Device 6: Mouse\n    EventHub Devices: [ 18 ]",
        )) assertNull(invalid, HidProbeTarget.resolve(invalid.lineSequence(), device))
    }

    @Test fun changedSiblingDescriptorSuppressesAllBufferedEvents() {
        val responses = listOf(
            grouped, header,
            header.replace("event12", "event13").replace("Control Pad", "Mouse"),
            header.replace("event12", "event14").replace("Control Pad", "Dial"),
            grouped.replace("Descriptor: mouse", "Descriptor: replacement"),
        ).iterator()
        val finished = CountDownLatch(1)
        val updates = mutableListOf<String>()
        val probe = ShellInputProbe(device, { message, done ->
            updates.add(message)
            if (done) finished.countDown()
        }, {}) { OutputProcess(responses.next()) }
        probe.use {
            it.start()
            assertTrue(finished.await(2, TimeUnit.SECONDS))
        }
        assertFalse(responses.hasNext())
        assertEquals(1, updates.size)
        assertTrue(updates.single().contains("无法核实"))
    }

    @Test fun diagnosticsReadEveryNodeAndCloseAllStreamsOnce() {
        val ready = CountDownLatch(3)
        val destroyed = CountDownLatch(3)
        val messages = mutableListOf<String>()
        var closes = 0
        val probe = ShellInputProbe(device, { message, _ ->
            messages.add(message)
            if (message.contains("EV_KEY")) ready.countDown()
        }, { closes++ }) { command ->
            if (command.last() == "input") return@ShellInputProbe OutputProcess(grouped)
            val path = command.last()
            val name = mapOf("event12" to "Control Pad", "event13" to "Mouse", "event14" to "Dial")
                .getValue(path.substringAfterLast('/'))
            val data = header.replace("/dev/input/event12", path).replace("Control Pad", name) + "\n"
            object : OutputProcess(data) {
                private val released = CountDownLatch(1)
                private val stream = object : java.io.ByteArrayInputStream(data.toByteArray()) {
                    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                        if (available() == 0) released.await(3, TimeUnit.SECONDS)
                        return super.read(bytes, off, len)
                    }
                }
                override fun getInputStream() = stream
                override fun destroy() {
                    released.countDown()
                    destroyed.countDown()
                }
            }
        }
        probe.use {
            it.start()
            it.start()
            assertTrue(ready.await(2, TimeUnit.SECONDS))
        }
        probe.close()
        assertTrue(destroyed.await(1, TimeUnit.SECONDS))
        assertEquals(1, closes)
        assertEquals(4, messages.size)
        for (index in 12..14) assertTrue(messages.any { it.startsWith("/dev/input/event$index  EV_KEY") })
    }

    @Test fun leftJoyConReportsMissingRailKeysOnSamsungAndKeepsStickInput() {
        val name = "Nintendo Switch Left Joy-Con"
        val identity = device.copy(name = name, vendorId = 0x057e, productId = 0x2006)
        fun controller(text: String) = text.replace("Control Pad", name).replace("0003", "0005")
            .replace("1234", "057e").replace("abcd", "2006")
        val metadata = "min -32767, max 32767, fuzz 250, flat 500, resolution 0"
        val stream = controller(header.substringBefore("\n0001 ")) + "\n" + """
            events:
              KEY (0001): 0135  0136  0138  013a  013d  0220  0221  0222
                          0223
              ABS (0003): 0000  : value -996, $metadata
                          0001  : value -1620, $metadata
            input props:
              <none>
            0003 0000 00007fff
            0000 0000 00000000
        """.trimIndent()
        fun run(events: String) = runProbe(controller(dump), events, controller(dump),
            wheelsOnly = true, selectedDevice = identity).dropLast(1)
            .map(::withoutJoyConEdgeTimestamp)
        assertEquals(listOf("JOY:READY", "RAIL:UNAVAILABLE:SL、SR", "JOY:20:1"), run(stream))
        assertEquals(listOf("JOY:READY", "JOY:20:1"), run(stream.replace("0223", "0223  0137  0139")))
        assertEquals(listOf("JOY:READY", "RAIL:UNAVAILABLE:SL", "JOY:20:1"), run(stream.replace("0223", "BTN_TR2")))
    }

    @Test fun joyConWheelReaderUsesBothAndroidStickLayoutsAndHandlesSyncLoss() {
        for (right in listOf(false, true)) {
            val side = if (right) "Right" else "Left"
            val product = if (right) "2007" else "2006"
            val name = "Nintendo Switch $side Joy-Con"
            val identity = device.copy(name = name, vendorId = 0x057e, productId = product.toInt(16))
            fun joyCon(text: String) = text.replace("Control Pad", name).replace("0003", "0005")
                .replace("1234", "057e").replace("abcd", product)
            val x = if (right) "0003" else "0000"
            val y = if (right) "0004" else "0001"
            val metadata = "min -32767, max 32767, fuzz 250, flat 500, resolution 0"
            val events = joyCon(header.substringBefore("\n0001 ")) + "\n" + """
                events:
                  ABS (0003): $x  : value -833, $metadata
                              $y  : value -1736, $metadata
                input props:
                  <none>
                0000 0000 00000000
                0003 $x 00007fff
                0000 0000 00000000
                0003 $y ffff8001
                0000 0000 00000000
                0003 $x 00000000
                0003 $y 00000000
                0000 0000 00000000
                0003 $x 00007fff
                0000 0000 00000000
                0000 0003 00000000
                0003 $x 00007fff
                0000 0000 00000000
            """.trimIndent()
            val commands = mutableListOf<List<String>>()
            val up = if (right) 21 else 17
            val east = up + 3
            val heldChecks = mutableListOf<Boolean>()
            var firstPress: JoyConEdge? = null
            var secondPress: JoyConEdge? = null
            val output = runProbe(joyCon(dump), events, joyCon(dump), commands,
                wheelsOnly = true, selectedDevice = identity) { probe, message ->
                val edge = JoyConEdge.decode(message)
                if (edge?.slot == east) {
                    if (edge.down && firstPress == null) firstPress = edge
                    else if (edge.down) secondPress = edge
                    heldChecks += probe.isJoyConHeld(east, requireNotNull(firstPress).timestampNanos)
                    secondPress?.let { heldChecks += probe.isJoyConHeld(east, it.timestampNanos) }
                } else if (message.contains("同步丢失")) {
                    heldChecks += probe.isJoyConHeld(east, requireNotNull(secondPress).timestampNanos)
                }
            }
            assertEquals("-v110", commands[1][1])
            assertEquals(listOf("JOY:READY", "JOY:$east:1", "JOY:$up:1", "JOY:$up:0", "JOY:$east:0", "JOY:$east:1"),
                output.dropLast(1).map(::withoutJoyConEdgeTimestamp))
            assertEquals(listOf(true, false, false, true, false), heldChecks)
            assertTrue(output.last().contains("同步丢失"))
        }
    }

    @Test fun q37ProWheelReaderKeepsBothSticksIndependentAndSelectsOneDiagonalDirection() {
        val name = "ShanWan Q37 Pro"
        val identity = device.copy(name = name)
        fun q37(text: String) = text.replace("Control Pad", name)
        val metadata = "min -32767, max 32767, fuzz 250, flat 500, resolution 0"
        val events = q37(header.substringBefore("\n0001 ")) + "\n" + """
            events:
              ABS (0003): 0000  : value 0, $metadata
                          0001  : value 0, $metadata
                          0003  : value 0, $metadata
                          0004  : value 0, $metadata
            input props:
              <none>
            0000 0000 00000000
            0003 0000 00007fff
            0003 0001 ffff8001
            0003 0003 00007fff
            0003 0004 ffff8001
            0000 0000 00000000
            0003 0000 00000000
            0003 0001 00000000
            0003 0003 00000000
            0003 0004 00000000
            0000 0000 00000000
        """.trimIndent()

        val updates = runProbe(q37(dump), events, q37(dump), wheelsOnly = true, selectedDevice = identity)
            .dropLast(1)
            .map(::withoutJoyConEdgeTimestamp)

        assertEquals(listOf("JOY:READY", "JOY:17:1", "JOY:21:1", "JOY:17:0", "JOY:21:0"), updates)
    }

    private fun withoutJoyConEdgeTimestamp(message: String): String {
        if (!message.startsWith("JOY:") || message == "JOY:READY") return message
        requireNotNull(JoyConEdge.decode(message))
        return message.substringBeforeLast(':')
    }

    @Test fun wheelModeKeepsStatusAndOnlyReportsWholeStepsOncePerAxis() {
        val stream = header + "\n" + """
            0002 0000 00000001
            0002 0007 fffffffe
            0002 0008 00000001
            0002 000b 00000078
            0002 000c ffffffc4
            0000 0000 00000000
            0002 000c ffffffc4
            0002 0006 ffffffff
            0002 0008 00000002
            0000 0000 00000000
            0002 0006 00000001
            0000 0000 00000000
        """.trimIndent()
        val updates = runProbe(dump, stream, dump, wheelsOnly = true)
        assertTrue(updates.first().startsWith("已连接"))
        assertEquals(listOf("REL:7:-2", "REL:8:1", "REL:6:-1", "REL:8:2", "REL:6:1"), updates.drop(1).dropLast(1))
        assertTrue(updates.last().contains("断开"))
    }

    @Test fun droppedReportsDiscardPartialTicksAndIgnoreEventsUntilNextSync() {
        val events = mutableListOf<String>()
        val frames = WheelFrames { events.add(it) }
        val sync = "0000 0000 00000000"
        val half = "0002 000b 0000003c"
        listOf(half, sync, half, "0000 0003 00000000", half, sync, half, sync).forEach(frames::accept)
        assertTrue(events.isEmpty())
        frames.accept(half)
        frames.accept(sync)
        assertEquals(listOf("REL:8:1"), events)
    }

    @Test fun onlySelectedPathIsOpenedAndEventsEndAtEof() {
        val other = entry.replace("selected", "other").replace("event12", "event9").replace("17:", "8:")
        val commands = mutableListOf<List<String>>()
        val updates = runProbe(dump + other, header, dump + other, commands)
        val discovery = listOf("/system/bin/dumpsys", "input")
        assertEquals(listOf(discovery, listOf("/system/bin/getevent", "-v14", "/dev/input/event12"), discovery), commands)
        assertEquals(3, updates.size)
        assertEquals("EV_KEY  30 (0x001e)  DOWN", updates[1])
    }

    @Test fun duplicateDescriptorsNeverLaunchGetevent() {
        val commands = mutableListOf<List<String>>()
        val duplicate = entry.replace("event12", "event9").replace("17:", "8:")
        assertEquals(1, runProbe(dump + duplicate, header, dump, commands).size)
        assertEquals(listOf(listOf("/system/bin/dumpsys", "input")), commands)
    }

    @Test fun malformedAndMismatchedNodesFailClosed() {
        for (invalid in listOf(
            dump.replace("event12", "event12/../event3"), dump.replace("selected", "other"),
            dump.replace("0x0003", "0x0019"), dump.replace("abcd", "1234"),
            dump.replace("Control Pad", "Other"), dump.replace("Event Hub State:", "Input Reader State:"),
        )) assertNull(HidProbeTarget.resolve(invalid.lineSequence(), device))
        assertNull(HidProbeTarget.resolve(dump.lineSequence(), device.copy(transport = Transport.TOURBOX_USB)))
    }

    @Test fun replacementDuringOpenSuppressesBufferedEvents() {
        assertEquals(1, runProbe(dump, header.replace("0003", "0005"), dump).size)
        assertEquals(1, runProbe(dump, header.replace("abcd", "0001"), dump).size)
        assertEquals(1, runProbe(dump, header, dump.replace("17:", "18:")).size)
    }

    @Test fun closingDuringDiscoveryKillsTheProcessOnceAndSuppressesCallbacks() {
        val reading = CountDownLatch(1)
        val destroyed = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val process = object : OutputProcess("") {
            override fun getInputStream() = object : InputStream() {
                override fun read(): Int {
                    reading.countDown()
                    destroyed.await(2, TimeUnit.SECONDS)
                    return -1
                }
            }
            override fun destroy() = destroyed.countDown()
        }
        var closes = 0
        val updates = mutableListOf<String>()
        val probe = ShellInputProbe(device, { message, _ -> updates.add(message) }, {
            closes++
            stopped.countDown()
        }, launch = { process })
        probe.use {
            it.start()
            assertTrue(reading.await(2, TimeUnit.SECONDS))
        }
        probe.close()
        assertTrue(destroyed.await(1, TimeUnit.SECONDS))
        assertTrue(stopped.await(1, TimeUnit.SECONDS))
        assertEquals(1, closes)
        assertTrue(updates.isEmpty())
    }

    @Test fun formatsSignedMotionAndRejectsUnrelatedOutput() {
        assertEquals("EV_REL  8 (0x0008)  -1", describeHidEvent("0002 0008 ffffffff"))
        assertEquals("EV_ABS  0 (0x0000)  42", describeHidEvent("0003 0000 0000002a"))
        assertNull(describeHidEvent("0000 0000 00000000"))
        assertNull(describeHidEvent("/dev/input/event3: 0001 001e 00000001"))
    }

    private fun runProbe(
        first: String, stream: String, second: String, commands: MutableList<List<String>> = mutableListOf(),
        wheelsOnly: Boolean = false,
        gyroOnly: Boolean = false,
        selectedDevice: DeviceIdentity = device,
        inputLinks: () -> Map<String, String> = { emptyMap() },
        inspectUpdate: (ShellInputProbe, String) -> Unit = { _, _ -> },
    ): List<String> {
        val finished = CountDownLatch(1)
        val updates = mutableListOf<String>()
        val completions = mutableListOf<Boolean>()
        var closes = 0
        val responses = listOf(first, stream, second).iterator()
        lateinit var probe: ShellInputProbe
        probe = ShellInputProbe(selectedDevice, { message, done ->
            updates.add(message)
            completions.add(done)
            inspectUpdate(probe, message)
            if (done) finished.countDown()
        }, { closes++ }, wheelsOnly, gyroOnly, inputLinks = inputLinks, launch = { command ->
            commands.add(command)
            OutputProcess(responses.next())
        })
        probe.use {
            it.start()
            assertTrue(finished.await(2, TimeUnit.SECONDS))
        }
        assertEquals(1, closes)
        assertEquals(listOf(true), completions.filter { it })
        assertTrue(completions.last())
        return updates
    }

    private open class OutputProcess(output: String) : Process() {
        private val stdout = output.byteInputStream()
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream() = "".byteInputStream()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() = Unit
    }
}
