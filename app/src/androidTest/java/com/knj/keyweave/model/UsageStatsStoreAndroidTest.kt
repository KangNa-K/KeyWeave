package com.knj.keyweave.model

import android.os.StrictMode
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatsStoreAndroidTest {
    @Test
    fun mainScopeFlushWritesAtomicShardWithoutMainThreadDiskAccess() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = instrumentation.targetContext.cacheDir.resolve("usage-test-${UUID.randomUUID()}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = UsageStatsStore(directory, scope)
        val violations = CopyOnWriteArrayList<Throwable>()
        var previousPolicy: StrictMode.ThreadPolicy? = null
        try {
            instrumentation.runOnMainSync {
                previousPolicy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyListener({ it.run() }) { violations.add(it) }
                    .build())
                store.record(UsageRecord(
                    day = LocalDate.now().toString(), deviceId = "device", deviceName = "Test Pad",
                    controlId = "button-1", control = "A", gesture = "单击", action = "撤销",
                    packageName = "com.paint", profileId = "default", planId = "default", success = true,
                ))
            }
            // Wait for the scheduled write before reopening, so query() cannot mask a missing flush.
            withTimeout(5_000) {
                while (!withContext(Dispatchers.IO) {
                    directory.resolve("usage-${YearMonth.now()}.kwstats").isFile
                }) delay(25)
            }
            val reopened = UsageStatsStore(directory, scope).query(UsageFilter(UsageRange.ALL)).single()
            assertEquals(1L, reopened.successCount)
            assertEquals("button-1", reopened.controlId)
            instrumentation.waitForIdleSync()
            assertTrue("Statistics touched disk on the main thread: $violations", violations.isEmpty())
        } finally {
            instrumentation.runOnMainSync {
                previousPolicy?.let(StrictMode::setThreadPolicy)
                scope.cancel()
            }
            withContext(Dispatchers.IO) { directory.deleteRecursively() }
        }
    }
}
