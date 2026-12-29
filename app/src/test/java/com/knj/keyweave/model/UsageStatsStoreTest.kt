package com.knj.keyweave.model

import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UsageStatsStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    @org.junit.After
    fun cancelScopes() {
        scopes.forEach(CoroutineScope::cancel)
    }

    @Test
    fun aggregatesSuccessAndFailureByStableControlIdAndOtherDimensions() = runBlocking {
        val store = store()
        val first = record(day = LocalDate.now().toString())
        store.record(first)
        store.record(first.copy(success = false))
        store.record(first.copy(controlId = "button-2", success = true))
        store.record(first.copy(ruleId = "rule-2", success = true))
        store.record(first.copy(ruleId = null, success = false))

        val rows = store.query(UsageFilter(UsageRange.ALL))

        assertEquals(4, rows.size)
        val originalControl = rows.single { it.controlId == "button-1" && it.ruleId == "rule-1" }
        assertEquals("Button", originalControl.control)
        assertEquals(1L, originalControl.successCount)
        assertEquals(1L, originalControl.failureCount)
        assertEquals(2L, originalControl.total)
        assertEquals("button-2", rows.single { it.controlId == "button-2" }.controlId)
        assertEquals("rule-2", rows.single { it.ruleId == "rule-2" }.ruleId)
        assertEquals(null, rows.single { it.ruleId == null }.ruleId)
    }

    @Test
    fun monthlyShardsCanBeReopenedAndHaveVersionHeaders() = runBlocking {
        val directory = temporaryFolder.newFolder("monthly")
        val scope = newScope()
        val store = UsageStatsStore(directory, scope)
        store.record(record(day = "2026-01-31"))
        store.record(record(day = "2026-02-01", controlId = "dial"))

        val beforeRestart = store.query(UsageFilter(UsageRange.ALL))
        val januaryFile = File(directory, "usage-2026-01.kwstats")
        val februaryFile = File(directory, "usage-2026-02.kwstats")
        assertTrue(januaryFile.isFile)
        assertTrue(februaryFile.isFile)
        assertTrue(januaryFile.readText().startsWith("KEYWEAVE_USAGE\t1\n"))
        assertTrue(februaryFile.readText().startsWith("KEYWEAVE_USAGE\t1\n"))

        val reopened = UsageStatsStore(directory, scope)
        assertEquals(beforeRestart, reopened.query(UsageFilter(UsageRange.ALL)))
    }

    @Test
    fun customRangeMergesDuplicatesWithinEachMonthAndRejectsMisplacedRows() = runBlocking {
        val directory = temporaryFolder.newFolder("custom-range")
        val store = UsageStatsStore(directory, newScope())
        val filter = UsageFilter(UsageRange.CUSTOM, startDay = "2024-02-29", endDay = "2024-03-01")
        store.record(record(day = "2024-02-28"))
        store.record(record(day = "2024-02-29"))
        store.record(record(day = "2024-03-01"))
        store.record(record(day = "2024-03-02"))
        assertEquals(listOf("2024-02-29", "2024-03-01"), store.query(filter).map { it.day })

        val february = directory.resolve("usage-2024-02.kwstats")
        val duplicate = february.readLines().last()
        february.appendText("\n$duplicate")
        val march = directory.resolve("usage-2024-03.kwstats")
        march.appendText("\n$duplicate")

        val row = store.query(filter).single()
        assertEquals("2024-02-29", row.day)
        assertEquals(2L, row.successCount)
        assertTrue(directory.listFiles().orEmpty().any { it.name.startsWith("${march.name}.corrupt-") })
    }

    @Test
    fun rangeAndDimensionFiltersExportAndClearWorkTogether() = runBlocking {
        val store = store()
        val today = LocalDate.now()
        store.record(record(day = today.toString()))
        store.record(record(day = today.minusDays(6).toString(), controlId = "week-edge"))
        store.record(record(day = today.minusDays(7).toString(), controlId = "outside-week"))
        store.record(record(day = today.minusDays(29).toString(), controlId = "month-edge"))
        store.record(record(day = today.minusDays(30).toString(), controlId = "outside-month"))
        store.record(record(
            day = today.toString(),
            deviceId = "device-2",
            packageName = "com.other.paint",
            profileId = "profile-2",
            controlId = "other-device",
        ))
        store.record(record(day = today.toString(), controlId = "other-plan", planId = "alternate"))

        assertEquals(3, store.query(UsageFilter(UsageRange.TODAY)).size)
        assertEquals(4, store.query(UsageFilter(UsageRange.DAYS_7)).size)
        assertEquals(6, store.query(UsageFilter(UsageRange.DAYS_30)).size)
        assertEquals(7, store.query(UsageFilter(UsageRange.ALL)).size)
        assertEquals(
            listOf("button-1"),
            store.query(UsageFilter(
                range = UsageRange.ALL,
                deviceId = "device-1",
                packageName = "com.paint",
                profileId = "profile-1",
                planId = "default",
            )).filter { it.day == today.toString() }.map(UsageAggregate::controlId),
        )

        val exported = store.export()
        val json = Json.parseToJsonElement(exported).jsonObject
        assertEquals(JsonPrimitive("KEYWEAVE_USAGE"), json["format"])
        assertEquals(JsonPrimitive(1), json["version"])
        assertEquals(7, json.getValue("aggregates").jsonArray.size)

        store.clear()

        assertTrue(store.query(UsageFilter(UsageRange.ALL)).isEmpty())
        assertFalse(temporaryFolder.root.walkTopDown().any { it.name.endsWith(".kwstats") })
    }

    @Test
    fun corruptMonthlyShardIsQuarantinedWithoutBlockingNewStatistics() = runBlocking {
        val directory = temporaryFolder.newFolder("corrupt")
        val month = YearMonth.now().toString()
        val damagedFile = File(directory, "usage-$month.kwstats")
        damagedFile.writeText("not a KeyWeave statistics file")
        val store = UsageStatsStore(directory, newScope())
        val todayRecord = record(day = LocalDate.now().toString())
        store.record(todayRecord)

        val rows = store.query(UsageFilter(UsageRange.ALL))

        assertEquals(1, rows.size)
        assertEquals(todayRecord.controlId, rows.single().controlId)
        assertTrue(damagedFile.readText().startsWith("KEYWEAVE_USAGE\t1\n"))
        assertTrue(directory.listFiles().orEmpty().any { it.name.startsWith("${damagedFile.name}.corrupt-") })

        store.clear()

        assertTrue(directory.listFiles().orEmpty().none { it.name.startsWith("usage-") })
    }

    @Test
    fun concurrentRecordCallsDoNotLoseCounts() = runBlocking {
        val store = store()
        val workers = 8
        val recordsPerWorker = 100
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)

        try {
            val tasks = (0 until workers).map {
                executor.submit {
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    repeat(recordsPerWorker) { store.record(record(day = LocalDate.now().toString())) }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }

            val row = store.query(UsageFilter(UsageRange.TODAY)).single()
            assertEquals((workers * recordsPerWorker).toLong(), row.successCount)
            assertEquals((workers * recordsPerWorker).toLong(), row.total)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun delayedFlushUsesIoAndPersistsRecordsArrivingDuringTheWrite() = runBlocking {
        val directory = BlockingDirectory(temporaryFolder.newFolder("delayed"))
        val mainExecutor = Executors.newSingleThreadExecutor()
        mainExecutor.asCoroutineDispatcher().use { main ->
            val scope = newScope(main)
            val store = UsageStatsStore(directory, scope)
            val usage = record(day = LocalDate.now().toString())
            val mainThread = mainExecutor.submit<Thread> {
                store.record(usage)
                Thread.currentThread()
            }.get(5, TimeUnit.SECONDS)

            try {
                assertTrue(directory.entered.await(5, TimeUnit.SECONDS))
                assertNotSame(mainThread, directory.operationThread.get())
                mainExecutor.submit {
                    repeat(5) { store.record(usage.copy(success = false)) }
                }.get(2, TimeUnit.SECONDS)
            } finally {
                directory.resume.countDown()
            }

            awaitFlushes(scope)
            val reopened = UsageStatsStore(File(directory.path), newScope())
            val row = reopened.query(UsageFilter(UsageRange.ALL)).single()
            assertEquals(1L, row.successCount)
            assertEquals(5L, row.failureCount)
        }
    }

    @Test
    fun queryAllowsRecordsDuringDiskReadsAndKeepsTheirScheduledFlush() = runBlocking {
        val directory = BlockingDirectory(temporaryFolder.newFolder("query"), blockListing = true)
        val scope = newScope()
        val store = UsageStatsStore(directory, scope)
        val usage = record(day = LocalDate.now().toString())
        store.record(usage)
        val querying = scope.async { store.query(UsageFilter(UsageRange.ALL)) }
        val mainExecutor = Executors.newSingleThreadExecutor()

        try {
            assertTrue(directory.entered.await(5, TimeUnit.SECONDS))
            mainExecutor.submit { store.record(usage.copy(success = false)) }.get(2, TimeUnit.SECONDS)
        } finally {
            directory.resume.countDown()
            mainExecutor.shutdownNow()
        }

        val snapshot = withTimeout(5_000) { querying.await() }.single()
        assertEquals(1L, snapshot.successCount)
        assertEquals(0L, snapshot.failureCount)
        awaitFlushes(scope)
        val reopened = UsageStatsStore(File(directory.path), newScope())
        val row = reopened.query(UsageFilter(UsageRange.ALL)).single()
        assertEquals(1L, row.successCount)
        assertEquals(1L, row.failureCount)
    }

    @Test
    fun clearAllowsRecordsDuringDeletionAndSerializesConcurrentQueries() = runBlocking {
        val path = temporaryFolder.newFolder("clear")
        val oldStore = UsageStatsStore(path, newScope())
        oldStore.record(record(day = LocalDate.now().toString(), controlId = "old"))
        oldStore.query(UsageFilter(UsageRange.ALL))

        val directory = BlockingDirectory(path, blockListing = true)
        val scope = newScope()
        val store = UsageStatsStore(directory, scope)
        val clearing = scope.async { store.clear() }
        val mainExecutor = Executors.newSingleThreadExecutor()
        try {
            assertTrue(directory.entered.await(5, TimeUnit.SECONDS))
            mainExecutor.submit {
                store.record(record(day = LocalDate.now().toString(), controlId = "new"))
            }.get(2, TimeUnit.SECONDS)
            val querying = scope.async { store.query(UsageFilter(UsageRange.ALL)) }
            assertFalse(querying.isCompleted)
            directory.resume.countDown()

            withTimeout(5_000) { clearing.await() }
            assertEquals(listOf("new"), withTimeout(5_000) { querying.await() }.map { it.controlId })
        } finally {
            directory.resume.countDown()
            mainExecutor.shutdownNow()
        }

        awaitFlushes(scope)
        val reopened = UsageStatsStore(path, newScope())
        assertEquals(listOf("new"), reopened.query(UsageFilter(UsageRange.ALL)).map { it.controlId })
    }

    @Test
    fun clearWaitsForInFlightFlushAndPreventsOldCountsFromReturning() = runBlocking {
        val directory = BlockingDirectory(temporaryFolder.newFolder("clear-in-flight"))
        val scope = newScope()
        val store = UsageStatsStore(directory, scope)
        store.record(record(day = LocalDate.now().toString(), controlId = "old"))
        val clearStarted = CountDownLatch(1)
        try {
            assertTrue(directory.entered.await(5, TimeUnit.SECONDS))
            val clearing = scope.async {
                clearStarted.countDown()
                store.clear()
            }
            assertTrue(clearStarted.await(5, TimeUnit.SECONDS))
            assertFalse(clearing.isCompleted)
            directory.resume.countDown()
            withTimeout(5_000) { clearing.await() }
        } finally {
            directory.resume.countDown()
        }

        awaitFlushes(scope)
        val reopened = UsageStatsStore(File(directory.path), newScope())
        assertTrue(reopened.query(UsageFilter(UsageRange.ALL)).isEmpty())
        store.record(record(day = LocalDate.now().toString(), controlId = "new"))
        assertEquals(listOf("new"), store.query(UsageFilter(UsageRange.ALL)).map { it.controlId })
    }

    @Test
    fun failedMonthlyFlushRetainsOnlyUncommittedCountsForRetry() = runBlocking {
        val directory = temporaryFolder.newFolder("partial-retry")
        val blocker = File(directory, "usage-2026-02.kwstats.new").apply {
            check(mkdir())
            resolve("blocker").writeText("prevent replacement")
        }
        val store = UsageStatsStore(directory, newScope())
        val january = record(day = "2026-01-31")
        val february = record(day = "2026-02-01")
        store.record(january)
        store.record(february)

        assertThrows(java.io.IOException::class.java) {
            runBlocking { store.query(UsageFilter(UsageRange.ALL)) }
        }
        val committed = UsageStatsStore(directory, newScope()).query(UsageFilter(UsageRange.ALL))
        assertEquals(listOf("2026-01-31"), committed.map { it.day })
        assertEquals(1L, committed.single().successCount)

        store.record(january.copy(success = false))
        store.record(february)
        assertTrue(blocker.deleteRecursively())
        val rows = store.query(UsageFilter(UsageRange.ALL))
        assertEquals(1L, rows.single { it.day == january.day }.successCount)
        assertEquals(1L, rows.single { it.day == january.day }.failureCount)
        assertEquals(2L, rows.single { it.day == february.day }.successCount)
        assertEquals(rows, UsageStatsStore(directory, newScope()).query(UsageFilter(UsageRange.ALL)))
    }

    @Test
    fun failedScheduledFlushRetainsConcurrentRecordsForLaterRetry() = runBlocking {
        val directory = BlockingDirectory(temporaryFolder.newFolder("scheduled-retry"))
        val usage = record(day = LocalDate.now().toString())
        val blocker = File(directory, "usage-${YearMonth.now()}.kwstats.new").apply {
            check(mkdir())
            resolve("blocker").writeText("prevent replacement")
        }
        val scope = newScope()
        val store = UsageStatsStore(directory, scope)
        val mainExecutor = Executors.newSingleThreadExecutor()
        store.record(usage)
        try {
            assertTrue(directory.entered.await(5, TimeUnit.SECONDS))
            mainExecutor.submit { store.record(usage.copy(success = false)) }.get(2, TimeUnit.SECONDS)
        } finally {
            directory.resume.countDown()
            mainExecutor.shutdownNow()
        }

        awaitFlushes(scope)
        assertTrue(blocker.deleteRecursively())
        store.record(usage)
        awaitFlushes(scope)
        val reopened = UsageStatsStore(File(directory.path), newScope())
        val row = reopened.query(UsageFilter(UsageRange.ALL)).single()
        assertEquals(2L, row.successCount)
        assertEquals(1L, row.failureCount)
    }

    @Test
    fun exportProducesJsonWithAllDimensionsEscapedStringsAndNullableFields() = runBlocking {
        val store = store()
        val usage = record(day = "2026-01-31", packageName = null, planId = "", ruleId = null).copy(
            deviceId = "设备/\"\\\n\t",
            deviceName = "控制器 🎨\r\b\u000c\u0000",
            controlId = "control/\"\\",
            control = "按键\nA",
            gesture = "single\tpress",
            action = "撤销\r\n\"画笔\"",
            profileId = "配置\\default",
        )
        store.record(usage)
        store.record(usage.copy(success = false))
        store.record(usage.copy(controlId = "second", packageName = "", planId = null, ruleId = ""))

        val rows = Json.parseToJsonElement(store.export()).jsonObject.getValue("aggregates").jsonArray
        val row = rows.map { it.jsonObject }.single { it["controlId"] == JsonPrimitive(usage.controlId) }
        assertEquals(JsonPrimitive(usage.day), row["day"])
        assertEquals(JsonPrimitive(usage.deviceId), row["deviceId"])
        assertEquals(JsonPrimitive(usage.deviceName), row["deviceName"])
        assertEquals(JsonPrimitive(usage.control), row["control"])
        assertEquals(JsonPrimitive(usage.gesture), row["gesture"])
        assertEquals(JsonPrimitive(usage.action), row["action"])
        assertEquals(JsonPrimitive(usage.profileId), row["profileId"])
        assertEquals(JsonNull, row["packageName"])
        assertEquals(JsonPrimitive(""), row["planId"])
        assertEquals(JsonNull, row["ruleId"])
        assertEquals(JsonPrimitive(1L), row["successCount"])
        assertEquals(JsonPrimitive(1L), row["failureCount"])
        val second = rows.map { it.jsonObject }.single { it["controlId"] == JsonPrimitive("second") }
        assertEquals(JsonPrimitive(""), second["packageName"])
        assertEquals(JsonNull, second["planId"])
        assertEquals(JsonPrimitive(""), second["ruleId"])
    }

    @Test
    fun emptyExportContainsAnEmptyJsonArray() = runBlocking {
        val json = Json.parseToJsonElement(store().export()).jsonObject

        assertEquals(JsonPrimitive("KEYWEAVE_USAGE"), json["format"])
        assertEquals(JsonPrimitive(1), json["version"])
        assertTrue(json.getValue("aggregates").jsonArray.isEmpty())
    }

    @Test
    fun legacyShardExportsAsJsonWithoutLosingLongCountPrecision() = runBlocking {
        val directory = temporaryFolder.newFolder("legacy-json")
        val fields = listOf(
            "2026-01-31", "device-1", "TourBox", "button-1", "Button", "single", "Undo",
            "com.paint", "profile-1", "default", "rule-1",
        ).map { "s" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it.encodeToByteArray()) }
        val successes = 9_007_199_254_740_993L
        val file = File(directory, "usage-2026-01.kwstats")
        val contents = "KEYWEAVE_USAGE\t1\n" + (fields + listOf(successes.toString(), "2")).joinToString("\t")
        file.writeText(contents)
        val store = UsageStatsStore(directory, newScope())

        val row = Json.parseToJsonElement(store.export()).jsonObject.getValue("aggregates")
            .jsonArray.single().jsonObject

        assertEquals(successes, row.getValue("successCount").jsonPrimitive.long)
        assertEquals(2L, row.getValue("failureCount").jsonPrimitive.long)
        assertEquals(contents, file.readText())
        store.record(record(day = "2026-01-31"))
        assertEquals(successes + 1, store.query(UsageFilter(UsageRange.ALL)).single().successCount)
        assertTrue(file.readText().startsWith("KEYWEAVE_USAGE\t1\n"))
    }

    private fun store(): UsageStatsStore = UsageStatsStore(temporaryFolder.newFolder(), newScope())

    private fun newScope(dispatcher: CoroutineDispatcher = Dispatchers.Default): CoroutineScope =
        CoroutineScope(SupervisorJob() + dispatcher)
        .also(scopes::add)

    private suspend fun awaitFlushes(scope: CoroutineScope) {
        withTimeout(10_000) {
            requireNotNull(scope.coroutineContext[Job]).children.toList().joinAll()
        }
    }

    private class BlockingDirectory(directory: File, private val blockListing: Boolean = false) : File(directory.path) {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val operationThread = AtomicReference<Thread>()
        private val blocked = AtomicBoolean()

        override fun isDirectory(): Boolean {
            if (!blockListing) awaitRelease()
            return super.isDirectory()
        }

        override fun listFiles(): Array<File>? {
            if (blockListing) awaitRelease()
            return super.listFiles()
        }

        private fun awaitRelease() {
            if (!blocked.compareAndSet(false, true)) return
            operationThread.set(Thread.currentThread())
            entered.countDown()
            check(resume.await(10, TimeUnit.SECONDS)) { "Timed out waiting to resume usage disk operation" }
        }
    }

    private fun record(
        day: String,
        deviceId: String = "device-1",
        packageName: String? = "com.paint",
        profileId: String = "profile-1",
        controlId: String = "button-1",
        planId: String? = "default",
        ruleId: String? = "rule-1",
    ) = UsageRecord(
        day = day,
        deviceId = deviceId,
        deviceName = "TourBox",
        controlId = controlId,
        control = "Button",
        gesture = "single",
        action = "Undo",
        packageName = packageName,
        profileId = profileId,
        planId = planId,
        success = true,
        ruleId = ruleId,
    )
}
