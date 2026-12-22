package com.knj.keyweave.bridge.service

import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.Transport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ShellInputStickProbeTest {
    private val device = DeviceIdentity("selected", "Control Pad", Transport.HID, 0x1234, 0xabcd)
    private val q36Device = DeviceIdentity("selected", "Q36 Pro for KM Keyboard", Transport.HID, 0x1234, 0xabcd)
    private val sync = "0000 0000 00000000"
    private val capabilities = """
        events:
          KEY (0001): 0130 0131
          ABS (0003): 0000  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                      0001  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
        input props:
          <none>
    """.trimIndent()

    private val dualStickCapabilities = """
        events:
          KEY (0001): 0130 0131
          ABS (0003): 0000  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                      0001  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                      0003  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
                      0004  : value 0, min -100, max 100, fuzz 0, flat 10, resolution 0
        input props:
          <none>
    """.trimIndent()

    private val q36KeyboardCapabilities = """
        events:
          KEY (0001): 0130 0131
          REL (0002): 0006
        input props:
          <none>
    """.trimIndent()

    private val q36RelativeCapabilities = """
        events:
          REL (0002): 0000 0001 0008 000b
        input props:
          <none>
    """.trimIndent()

    @Test fun q36RelativeStickStartsFromCenteredState() {
        val result = runProbe(
            first = dump(listOf(12 to q36Device.name, 15 to "Q36 Pro for KM Mouse")),
            streams = mapOf(
                12 to stream(id = 12, name = q36Device.name, metadata = q36KeyboardCapabilities),
                15 to stream(id = 15, name = "Q36 Pro for KM Mouse", metadata = q36RelativeCapabilities),
            ),
            probeDevice = q36Device,
        )
        assertEquals(listOf("STICK_INITIAL:0.0:0.0"), result.samples)
    }

    @Test fun initialSnapshotPrecedesFirstMovementAndDoesNotRequireSynReport() {
        val result = runProbe(streams = mapOf(12 to stream(events = "0003 0000 00000064\n$sync")))
        assertEquals(listOf("STICK_INITIAL:0.0:0.0", "STICK:1.0:0.0"), result.samples)
        assertEquals(listOf(discovery, getevent(12), discovery), result.commands)
        assertEquals(1, result.processes.single().destroys.get())
    }

    @Test fun readsWhicheverStickPairHasTheStrongerMotion() {
        val result = runProbe(streams = mapOf(12 to stream(
            metadata = dualStickCapabilities,
            events = "0003 0003 00000064\n$sync\n0003 0000 00000064\n0003 0001 ffffff9c\n$sync",
        )))
        assertEquals(listOf("STICK_INITIAL:0.0:0.0", "STICK:1.0:0.0", "STICK:1.0:-1.0"), result.samples)
    }

    @Test fun snapshotUsesSignedAndUnsignedInitialValuesFromTheVerifiedFd() {
        val metadata = capabilities.replace("0000  : value 0", "0000  : value -100")
            .replace("0001  : value 0, min -100, max 100", "0001  : value 255, min 0, max 255")
        val result = runProbe(streams = mapOf(12 to stream(metadata = metadata)))
        assertEquals(listOf("STICK_INITIAL:-1.0:1.0"), result.samples)
        assertTrue(result.messages.last().contains("断开"))
    }

    @Test fun initialAndNormalReportsAreDistinctAndPartialFrameNeverPublishesStick() {
        val result = runProbe(streams = mapOf(12 to stream(events = "0003 0000 00000064")))
        assertEquals(listOf("STICK_INITIAL:0.0:0.0"), result.samples)
    }

    @Test fun synReportPublishesMetadataStateAndRetainsUnchangedAxes() {
        val metadata = capabilities.replace("0001  : value 0", "0001  : value -100")
        val result = runProbe(streams = mapOf(12 to stream(metadata = metadata,
            events = "$sync\n0003 0000 00000064\n$sync\n0003 0010 ffffffff\n$sync")))
        assertEquals(listOf("STICK_INITIAL:0.0:-1.0", "STICK:0.0:-1.0", "STICK:1.0:-1.0"), result.samples)
    }

    @Test fun selectsOnlyTheAxisNodeAmongVerifiedOrdinaryNodesAndClosesRejectedStreams() {
        val dump = dump(listOf(12 to "Control Pad", 13 to "Buttons", 14 to "Control Pad Motion Sensors", 15 to "Mouse"))
        val buttons = "events:\n  KEY (0001): 0130\ninput props:\n  <none>"
        val result = runProbe(dump, mapOf(12 to stream(events = sync), 13 to stream(13, "Buttons", buttons)))
        assertEquals(listOf(discovery, getevent(12), getevent(13), discovery), result.commands)
        assertEquals(listOf("STICK_INITIAL:0.0:0.0", "STICK:0.0:0.0"), result.samples)
        assertEquals(2, result.processes.size)
        assertTrue(result.processes.all { it.destroys.get() == 1 })
    }

    @Test fun skipsInvalidAxisNodeAndUsesTheSingleValidSibling() {
        val dump = dump(listOf(12 to "Control Pad", 13 to "Analog Pad"))
        val result = runProbe(dump, mapOf(
            12 to stream(metadata = capabilities.replace("flat 10", "flat 100")),
            13 to stream(13, "Analog Pad", events = sync),
        ))
        assertEquals(2, result.samples.size)
        assertTrue(result.processes.all { it.destroys.get() == 1 })
    }

    @Test fun rejectsAmbiguousAxisNodesBeforeAnySnapshotOrBufferedEvent() {
        val dump = dump(listOf(12 to "Control Pad", 13 to "Analog Pad"))
        val result = runProbe(dump, mapOf(12 to stream(events = sync), 13 to stream(13, "Analog Pad", events = sync)))
        assertTrue(result.samples.isEmpty())
        assertTrue(result.messages.single().contains("无法唯一确认"))
        assertTrue(result.processes.all { it.destroys.get() == 1 })
    }

    @Test fun pointerAndMotionNodeNamesAreExcludedBeforeGetevent() {
        for (name in listOf("Pad Motion Sensors", "Pad (IMU)", "Pad Gyroscope", "Mouse", "Pad Touchpad", "Touchscreen", "Stylus")) {
            val result = runProbe(dump(listOf(12 to "Control Pad", 13 to name)), mapOf(12 to stream(events = sync)))
            assertEquals(name, listOf(discovery, getevent(12), discovery), result.commands)
        }
    }

    @Test fun onlyExactReaderGroupMembersAreOpenedEvenForIdenticalNamesAndHardware() {
        val foreign = hub(13, "Control Pad", "foreign")
        val dump = dump().replace("Input Reader State:", foreign + "Input Reader State:")
        val result = runProbe(dump, mapOf(12 to stream(events = sync)))
        assertEquals(listOf(discovery, getevent(12), discovery), result.commands)
        assertEquals(2, result.samples.size)
    }

    @Test fun duplicateDescriptorsAndInvalidGroupOwnershipNeverOpenAnEventNode() {
        val duplicate = dump().replace("Input Reader State:", hub(13, "Control Pad", "selected") + "Input Reader State:")
        val wrongVendor = dump(listOf(12 to "Control Pad", 13 to "Buttons"))
            .replace("Descriptor: sibling13\n      Identifier: bus=0x0003, vendor=0x1234", "Descriptor: sibling13\n      Identifier: bus=0x0003, vendor=0x4321")
        for (dump in listOf(duplicate, wrongVendor)) {
            val result = runProbe(dump, emptyMap())
            assertEquals(listOf(discovery), result.commands)
            assertTrue(result.samples.isEmpty())
        }
    }

    @Test fun mismatchedHeadersAndReplacedDevicesSuppressEvenTheInitialSnapshot() {
        for ((events, second) in listOf(
            stream().replace("product   abcd", "product   1234") to dump(),
            stream().replace("name:     \"Control Pad\"", "name:     \"Replacement\"") to dump(),
            stream() to dump().replace("Descriptor: selected", "Descriptor: replacement"),
            stream() to dump().replace("event12", "event16"),
        )) {
            val result = runProbe(streams = mapOf(12 to events + "\n" + sync), second = second)
            assertTrue(result.samples.isEmpty())
            assertTrue(result.messages.single().contains("无法核实"))
            assertEquals(1, result.processes.single().destroys.get())
        }
    }

    @Test fun invalidMetadataNeverPublishesInitialState() {
        for (metadata in listOf(capabilities.replace("max 100", "max -100"),
            capabilities.replace("<none>", "INPUT_PROP_DIRECT"), capabilities.replace("0001  :", "0011  :"))) {
            val result = runProbe(streams = mapOf(12 to stream(metadata = metadata, events = sync)))
            assertTrue(result.samples.isEmpty())
            assertTrue(result.messages.single().contains("参数有效"))
            assertEquals(1, result.processes.single().destroys.get())
        }
    }

    @Test fun synDroppedTerminatesImmediatelyAndNeverReusesCachedAxes() {
        for (prefix in listOf("", "0003 0000 00000064\n$sync\n")) {
            val result = runProbe(streams = mapOf(12 to stream(events =
                prefix + "0000 0003 00000000\n0003 0001 ffffff9c\n$sync\n0003 0000 00000000\n$sync")))
            assertEquals(if (prefix.isEmpty()) 1 else 2, result.samples.size)
            assertTrue(result.messages.last().contains("同步丢失"))
            assertEquals(1, result.processes.single().destroys.get())
        }
    }

    @Test fun closingSilentStreamAfterSnapshotDestroysItOnceWithoutNormalSample() {
        val waiting = CountDownLatch(1)
        val released = CountDownLatch(1)
        val messages = CopyOnWriteArrayList<String>()
        val closes = AtomicInteger()
        val process = object : OutputProcess("") {
            private val bytes = object : ByteArrayInputStream((stream() + "\n").toByteArray()) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (available() == 0) {
                        waiting.countDown()
                        released.await(3, TimeUnit.SECONDS)
                    }
                    return super.read(buffer, offset, length)
                }
            }
            override fun getInputStream(): InputStream = bytes
            override fun destroy() {
                super.destroy()
                released.countDown()
            }
        }
        val probe = ShellInputProbe(device, { message, _ -> messages.add(message) }, { closes.incrementAndGet() },
            stickOnly = true, launch = { if (it == discovery) OutputProcess(dump()) else process })
        probe.use {
            it.start()
            it.start()
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            assertEquals(listOf("STICK_INITIAL:0.0:0.0"), messages.toList())
        }
        probe.close()
        assertTrue(released.await(1, TimeUnit.SECONDS))
        assertEquals(1, process.destroys.get())
        assertEquals(1, closes.get())
        assertEquals(listOf("STICK_INITIAL:0.0:0.0"), messages.toList())
    }

    private val discovery = listOf("/system/bin/dumpsys", "input")
    private fun getevent(id: Int) = listOf("/system/bin/getevent", "-v110", "/dev/input/event$id")

    private fun hub(id: Int, name: String, descriptor: String) = """
    $id: $name
      Path: /dev/input/event$id
      Descriptor: $descriptor
      Identifier: bus=0x0003, vendor=0x1234, product=0xabcd, version=0x0001
"""

    private fun dump(nodes: List<Pair<Int, String>> = listOf(12 to "Control Pad")): String =
        "Event Hub State:\n  Devices:" + nodes.joinToString("") { (id, name) ->
            hub(id, name, if (id == 12) "selected" else "sibling$id")
        } + "Input Reader State:\n  Device 5: Control Pad\n    EventHub Devices: [ ${nodes.joinToString(" ") { it.first.toString() }} ]\n"

    private fun stream(id: Int = 12, name: String = "Control Pad", metadata: String = capabilities, events: String = "") = """
        add device 1: /dev/input/event$id
          bus:      0003
          vendor    1234
          product   abcd
          version   0001
          name:     "$name"
    """.trimIndent() + "\n" + metadata + "\n" + events

    private data class Result(val messages: List<String>, val commands: List<List<String>>, val processes: List<OutputProcess>) {
        val samples get() = messages.filter { it.startsWith("STICK:") || it.startsWith("STICK_INITIAL:") }
    }

    private fun runProbe(
        first: String = dump(), streams: Map<Int, String>, second: String = first,
        probeDevice: DeviceIdentity = device,
    ): Result {
        val finished = CountDownLatch(1)
        val messages = CopyOnWriteArrayList<String>()
        val commands = CopyOnWriteArrayList<List<String>>()
        val processes = CopyOnWriteArrayList<OutputProcess>()
        val discoveries = AtomicInteger()
        val closes = AtomicInteger()
        val probe = ShellInputProbe(probeDevice, { message, done ->
            messages.add(message)
            if (done) finished.countDown()
        }, { closes.incrementAndGet() }, stickOnly = true, launch = { command ->
            commands.add(command)
            if (command == discovery) OutputProcess(if (discoveries.incrementAndGet() == 1) first else second)
            else OutputProcess(streams.getValue(command.last().substringAfter("event").toInt())).also { processes.add(it) }
        })
        probe.use {
            it.start()
            assertTrue("Probe did not finish", finished.await(2, TimeUnit.SECONDS))
        }
        assertEquals(1, closes.get())
        return Result(messages.toList(), commands.toList(), processes.toList())
    }

    private open class OutputProcess(output: String) : Process() {
        val destroys = AtomicInteger()
        private val stdout = output.byteInputStream()
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream() = "".byteInputStream()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() { destroys.incrementAndGet() }
    }
}
