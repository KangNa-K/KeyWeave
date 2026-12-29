package com.knj.keyweave.model

import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InputUsageStatsStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    @org.junit.After
    fun cancelScopes() {
        scopes.forEach(CoroutineScope::cancel)
    }

    @Test
    fun persistsMonthlyInputAggregatesAndAppliesRangeAndDimensionFilters() = runBlocking {
        val directory = temporaryFolder.newFolder("input-monthly")
        val store = store(directory)
        val today = LocalDate.now()
        val base = record(day = today.toString())
        store.record(base)
        store.record(base)
        store.record(base.copy(mapped = false))
        store.record(base.copy(day = today.minusDays(7).toString(), controlId = "outside-week"))
        store.record(base.copy(deviceId = "device-2", controlId = "other-device"))
        store.record(base.copy(packageName = "com.other.paint", profileId = "profile-2", planId = "two"))

        val todayRows = store.query(UsageFilter(UsageRange.TODAY, deviceId = "device-1", profileId = "profile-1"))
        val row = todayRows.single()
        assertEquals(3L, row.count)
        assertEquals(2L, row.mappedCount)
        assertEquals(2, store.query(UsageFilter(UsageRange.DAYS_7, profileId = "profile-1")).size)
        assertEquals(
            listOf("button-1"),
            store.query(UsageFilter(
                range = UsageRange.ALL,
                deviceId = "device-1",
                packageName = "com.paint",
                profileId = "profile-1",
                planId = "default",
            )).filter { it.day == today.toString() }.map(InputUsageAggregate::controlId),
        )

        val file = File(directory, "input-${YearMonth.from(today)}.kwstats")
        assertTrue(file.isFile)
        assertTrue(file.readText().startsWith("KEYWEAVE_INPUT_USAGE\t1\n"))
        val reopened = store(directory)
        assertEquals(store.query(UsageFilter(UsageRange.ALL)), reopened.query(UsageFilter(UsageRange.ALL)))
    }

    @Test
    fun repeatedInputFieldsKeepNullAndEmptyValuesDistinctAcrossMonths() = runBlocking {
        val directory = temporaryFolder.newFolder("input-repeated")
        val store = store(directory)
        val record = record(day = "2024-02-29", packageName = null, planId = "")
        store.record(record)
        store.record(record.copy(packageName = "", planId = null, mapped = false))
        store.record(record.copy(day = "2024-03-01"))
        val filter = UsageFilter(UsageRange.CUSTOM, startDay = "2024-02-29", endDay = "2024-03-01")
        assertEquals(3, store.query(filter).size)

        val march = directory.resolve("input-2024-03.kwstats")
        march.appendText("\n" + march.readLines().last())
        val reopened = store(directory)
        val rows = reopened.query(filter.copy(planId = ""))
        assertEquals(listOf("2024-02-29", "2024-03-01"), rows.map { it.day })
        assertEquals(listOf(1L, 2L), rows.map { it.mappedCount })
        assertTrue(rows.all { it.packageName == null })
        assertEquals(0L, reopened.query(filter.copy(packageName = "")).single().mappedCount)
    }

    @Test
    fun corruptMonthlyShardIsArchivedAndDoesNotBlockNewInputRecords() = runBlocking {
        val directory = temporaryFolder.newFolder("input-corrupt")
        val damagedFile = File(directory, "input-${YearMonth.now()}.kwstats")
        damagedFile.writeText("not a KeyWeave input statistics file")
        val store = store(directory)
        val todayRecord = record(day = LocalDate.now().toString())
        store.record(todayRecord)

        val rows = store.query(UsageFilter(UsageRange.ALL))

        assertEquals(listOf(todayRecord.controlId), rows.map(InputUsageAggregate::controlId))
        assertTrue(damagedFile.readText().startsWith("KEYWEAVE_INPUT_USAGE\t1\n"))
        assertTrue(directory.listFiles().orEmpty().any { it.name.startsWith("${damagedFile.name}.corrupt-") })

        store.clear()

        assertTrue(store.query(UsageFilter(UsageRange.ALL)).isEmpty())
        assertFalse(directory.listFiles().orEmpty().any { it.name.startsWith("input-") })
    }

    @Test
    fun clearResetsUnreadableShardCacheBeforeNewRecordsAreWritten() = runBlocking {
        val directory = temporaryFolder.newFolder("input-clear-unreadable")
        val store = store(directory)
        val todayRecord = record(day = LocalDate.now().toString())
        store.record(todayRecord)
        store.query(UsageFilter(UsageRange.ALL))

        val shard = File(directory, "input-${YearMonth.now()}.kwstats")
        val unreadableShardsField = InputUsageStatsStore::class.java.getDeclaredField("unreadableShards")
        unreadableShardsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val unreadableShards = unreadableShardsField.get(store) as MutableSet<String>
        unreadableShards += shard.absolutePath

        store.clear()
        store.record(todayRecord.copy(controlId = "after-clear"))

        val rows = store.query(UsageFilter(UsageRange.ALL))
        assertEquals(listOf("after-clear"), rows.map(InputUsageAggregate::controlId))
    }

    @Test
    fun exportContainsInputAggregatesAndMappedCounts() = runBlocking {
        val store = store(temporaryFolder.newFolder("input-export"))
        store.record(record(day = LocalDate.now().toString()))

        val export = Json.parseToJsonElement(store.export()).jsonObject
        val row = export.getValue("inputAggregates").jsonArray.single().jsonObject

        assertEquals(1L, row.getValue("count").jsonPrimitive.long)
        assertEquals(1L, row.getValue("mappedCount").jsonPrimitive.long)
    }

    private fun store(directory: File): InputUsageStatsStore {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scopes += scope
        return InputUsageStatsStore(directory, scope)
    }

    private fun record(
        day: String,
        deviceId: String = "device-1",
        controlId: String = "button-1",
        packageName: String? = "com.paint",
        profileId: String = "profile-1",
        planId: String? = "default",
        mapped: Boolean = true,
    ) = InputUsageRecord(
        day = day,
        hour = 13,
        deviceId = deviceId,
        deviceName = "Keypad",
        controlId = controlId,
        control = "Button",
        kind = InputUsageKind.PRESS,
        packageName = packageName,
        profileId = profileId,
        planId = planId,
        mapped = mapped,
    )
}
