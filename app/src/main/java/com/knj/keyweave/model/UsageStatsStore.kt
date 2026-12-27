package com.knj.keyweave.model

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64

@kotlinx.serialization.Serializable
enum class UsageRange(val label: String) {
    TODAY("今天"),
    DAYS_7("近 7 天"),
    DAYS_30("近 30 天"),
    YEAR_1("近一年"),
    CUSTOM("自定义"),
    ALL("全部时间"),
}

// Preserve the identifier already used by the local usage store.
internal fun usageControlId(deviceId: String, control: InputControl): String =
    "$deviceId/${Trigger(control).normalized()}"

internal data class UsageRecord(
    val day: String,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val gesture: String,
    val action: String,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
    val success: Boolean,
    val ruleId: String? = null,
)

data class UsageAggregate(
    val day: String,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val gesture: String,
    val action: String,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
    val successCount: Long,
    val failureCount: Long,
    val ruleId: String? = null,
) {
    val total: Long
        get() = Math.addExact(successCount, failureCount)
}

data class UsageFilter(
    val range: UsageRange,
    val deviceId: String? = null,
    val packageName: String? = null,
    val profileId: String? = null,
    val planId: String? = null,
    val startDay: String? = null,
    val endDay: String? = null,
)

/** Stores daily aggregates in independent, versioned monthly files. */
internal class UsageStatsStore(
    private val directory: File,
    private val scope: CoroutineScope,
) {
    // Disk operations are serialized independently so record() only waits for in-memory updates.
    private val diskMutex = Mutex()
    private val lock = Any()
    private val pending = linkedMapOf<UsageKey, UsageCounts>()
    private val unreadableShards = mutableSetOf<String>()
    private var flushJob: Job? = null

    fun record(record: UsageRecord) {
        val date = LocalDate.parse(record.day)
        require(date.toString() == record.day) { "day must use yyyy-MM-dd format" }
        val key = UsageKey.from(record)

        synchronized(lock) {
            val counts = pending.getOrPut(key) { UsageCounts() }
            if (record.success) {
                counts.successCount = Math.addExact(counts.successCount, 1L)
            } else {
                counts.failureCount = Math.addExact(counts.failureCount, 1L)
            }
            scheduleFlushLocked()
        }
    }

    suspend fun query(filter: UsageFilter): List<UsageAggregate> = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            synchronized(lock) { cancelFlushLocked() }
            ensureDirectory()
            flushPendingLocked()

            val today = LocalDate.now()
            val firstDay = when (filter.range) {
                UsageRange.TODAY -> today
                UsageRange.DAYS_7 -> today.minusDays(6)
                UsageRange.DAYS_30 -> today.minusDays(29)
                UsageRange.YEAR_1 -> today.minusYears(1).plusDays(1)
                UsageRange.CUSTOM -> LocalDate.parse(filter.startDay ?: today.toString())
                UsageRange.ALL -> null
            }
            val lastDay = when (filter.range) {
                UsageRange.CUSTOM -> filter.endDay?.let(LocalDate::parse) ?: today
                else -> today
            }
            require(firstDay == null || firstDay <= lastDay) { "自定义统计日期范围无效" }

            readAllShardsLocked().values.asSequence()
                .filter { aggregate ->
                    val day = LocalDate.parse(aggregate.day)
                    (firstDay == null || day >= firstDay && day <= lastDay) &&
                        (filter.deviceId == null || aggregate.deviceId == filter.deviceId) &&
                        (filter.packageName == null || aggregate.packageName == filter.packageName) &&
                        (filter.profileId == null || aggregate.profileId == filter.profileId) &&
                        (filter.planId == null || aggregate.planId == filter.planId)
                }
                .sortedWith(AGGREGATE_ORDER)
                .toList()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            synchronized(lock) {
                cancelFlushLocked()
                pending.clear()
            }
            unreadableShards.clear()
            ensureDirectory()

            val files = directory.listFiles()
                ?: throw IOException("Unable to list usage statistics directory")
            files.filter { USAGE_FILE_PATTERN.matches(it.name) }.forEach { file ->
                if (!file.delete() && file.exists()) {
                    throw IOException("Unable to delete usage statistics file ${file.name}")
                }
            }
        }
    }

    suspend fun export(): String = withContext(Dispatchers.IO) {
        val rows = query(UsageFilter(UsageRange.ALL))
        buildJsonObject {
            put("format", "KEYWEAVE_USAGE")
            put("version", 1)
            putJsonArray("aggregates") {
                rows.forEach { row ->
                    add(buildJsonObject {
                        put("day", row.day)
                        put("deviceId", row.deviceId)
                        put("deviceName", row.deviceName)
                        put("controlId", row.controlId)
                        put("control", row.control)
                        put("gesture", row.gesture)
                        put("action", row.action)
                        put("packageName", row.packageName)
                        put("profileId", row.profileId)
                        put("planId", row.planId)
                        put("ruleId", row.ruleId)
                        put("successCount", row.successCount)
                        put("failureCount", row.failureCount)
                    })
                }
            }
        }.toString()
    }

    private fun scheduleFlushLocked() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch(Dispatchers.IO) {
            delay(WRITE_DELAY_MS)
            val currentJob = currentCoroutineContext()[Job]
            diskMutex.withLock {
                synchronized(lock) {
                    if (flushJob !== currentJob) return@withLock
                    // Records arriving during this write schedule the next flush.
                    flushJob = null
                }
                try {
                    flushPendingLocked()
                } catch (_: Exception) {
                    // Keep the in-memory aggregates for the next record or explicit query.
                }
            }
        }
    }

    private fun cancelFlushLocked() {
        flushJob?.cancel()
        flushJob = null
    }

    /** Caller holds diskMutex. Only counts included in a successful month's snapshot are removed. */
    private fun flushPendingLocked() {
        val snapshot = synchronized(lock) {
            pending.mapValues { (_, counts) -> counts.copy() }
        }
        if (snapshot.isEmpty()) return
        ensureDirectory()

        val months = snapshot.keys.map(UsageKey::month).distinct().sorted()
        months.forEach { month ->
            val monthEntries = snapshot.filterKeys { it.month() == month }
            val merged = readShardLocked(shardFile(month)).toMutableMap()
            monthEntries.forEach { (key, counts) ->
                val existing = merged[key]
                merged[key] = UsageCounts(
                    successCount = Math.addExact(existing?.successCount ?: 0L, counts.successCount),
                    failureCount = Math.addExact(existing?.failureCount ?: 0L, counts.failureCount),
                )
            }

            writeShardLocked(shardFile(month), merged)
            synchronized(lock) {
                monthEntries.forEach { (key, written) ->
                    val remaining = pending.getValue(key)
                    remaining.successCount -= written.successCount
                    remaining.failureCount -= written.failureCount
                    if (remaining.successCount == 0L && remaining.failureCount == 0L) {
                        pending.remove(key)
                    }
                }
            }
        }
    }

    private fun readAllShardsLocked(): Map<UsageKey, UsageAggregate> {
        val files = directory.listFiles()
            ?: throw IOException("Unable to list usage statistics directory")
        val aggregates = linkedMapOf<UsageKey, UsageAggregate>()

        files.asSequence()
            .mapNotNull { file -> SHARD_NAME_PATTERN.matchEntire(file.name)?.let { it.groupValues[1] to file } }
            .sortedBy { it.first }
            .forEach { (_, file) ->
                readShardLocked(file).forEach { (key, counts) ->
                    val existing = aggregates[key]
                    val combined = UsageCounts(
                        successCount = Math.addExact(existing?.successCount ?: 0L, counts.successCount),
                        failureCount = Math.addExact(existing?.failureCount ?: 0L, counts.failureCount),
                    )
                    aggregates[key] = key.toAggregate(combined)
                }
            }
        return aggregates
    }

    private fun readShardLocked(file: File): Map<UsageKey, UsageCounts> {
        if (file.absolutePath in unreadableShards) return emptyMap()

        return try {
            val expectedMonth = requireNotNull(SHARD_NAME_PATTERN.matchEntire(file.name))
                .groupValues[1]
            YearMonth.parse(expectedMonth)
            decodeShard(readFile(file)).also { rows ->
                require(rows.keys.all { it.month() == expectedMonth }) {
                    "Usage row does not belong to its monthly shard"
                }
            }
        } catch (_: FileNotFoundException) {
            emptyMap()
        } catch (_: Exception) {
            isolateCorruptShardLocked(file)
            emptyMap()
        }
    }

    private fun writeShardLocked(file: File, rows: Map<UsageKey, UsageCounts>) {
        val contents = encodeShard(rows.map { (key, counts) -> key.toAggregate(counts) })
        writeFileAtomically(file, contents.encodeToByteArray())
    }

    private fun isolateCorruptShardLocked(file: File) {
        val target = File(file.parentFile, "${file.name}.corrupt-${System.nanoTime()}")
        try {
            Files.move(file.toPath(), target.toPath())
        } catch (_: Exception) {
            unreadableShards += file.absolutePath
        }
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Unable to create usage statistics directory")
        }
    }

    private fun shardFile(month: String): File = File(directory, "usage-$month$FILE_EXTENSION")

    private fun readFile(file: File): ByteArray {
        // Android runs through AtomicFile. The NIO path keeps JVM unit tests independent of android.jar stubs.
        if (isAndroidRuntime()) return AtomicFile(file).readFully()
        return readJvmAtomicFile(file)
    }

    private fun writeFileAtomically(file: File, contents: ByteArray) {
        if (!isAndroidRuntime()) {
            writeJvmAtomicFile(file, contents)
            return
        }

        val atomicFile = AtomicFile(file)
        val output = atomicFile.startWrite()
        try {
            output.write(contents)
            output.fd.sync()
            atomicFile.finishWrite(output)
        } catch (error: Exception) {
            atomicFile.failWrite(output)
            throw error
        }
    }

    private fun readJvmAtomicFile(file: File): ByteArray {
        val backup = File(file.path + JVM_BACKUP_SUFFIX)
        if (backup.exists()) {
            if (file.exists()) {
                if (!backup.delete() && backup.exists()) throw IOException("Unable to remove stale backup")
            } else {
                moveFile(backup, file)
            }
        }
        if (!file.isFile) throw FileNotFoundException(file.path)
        return Files.readAllBytes(file.toPath())
    }

    private fun writeJvmAtomicFile(file: File, contents: ByteArray) {
        val backup = File(file.path + JVM_BACKUP_SUFFIX)
        val temporary = File(file.path + JVM_NEW_SUFFIX)
        if (backup.exists()) {
            if (file.exists()) backup.delete() else moveFile(backup, file)
        }
        if (file.exists()) moveFile(file, backup)

        try {
            FileOutputStream(temporary).use { output ->
                output.write(contents)
                output.fd.sync()
            }
            moveFile(temporary, file)
            if (!backup.delete() && backup.exists()) throw IOException("Unable to remove usage backup")
        } catch (error: Exception) {
            if (!file.exists() && backup.exists()) moveFile(backup, file)
            throw error
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun moveFile(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val FILE_EXTENSION = ".kwstats"
        private const val FILE_HEADER = "KEYWEAVE_USAGE\t1"
        private const val WRITE_DELAY_MS = 300L
        private const val JVM_BACKUP_SUFFIX = ".bak"
        private const val JVM_NEW_SUFFIX = ".new"
        private val SHARD_NAME_PATTERN = Regex("usage-(\\d{4}-\\d{2})\\.kwstats")
        private val USAGE_FILE_PATTERN = Regex("usage-\\d{4}-\\d{2}\\.kwstats(?:\\..*)?")
        private val AGGREGATE_ORDER = compareBy<UsageAggregate>(
            UsageAggregate::day,
            UsageAggregate::deviceId,
            UsageAggregate::controlId,
            UsageAggregate::gesture,
            UsageAggregate::action,
            UsageAggregate::packageName,
            UsageAggregate::profileId,
            UsageAggregate::planId,
            UsageAggregate::ruleId,
        )

        private fun isAndroidRuntime(): Boolean =
            System.getProperty("java.vm.name").orEmpty().contains("Dalvik", ignoreCase = true)

        private fun encodeShard(rows: List<UsageAggregate>): String = buildString {
            append(FILE_HEADER)
            rows.sortedWith(AGGREGATE_ORDER).forEach { row ->
                append('\n')
                append(encodeField(row.day)).append('\t')
                append(encodeField(row.deviceId)).append('\t')
                append(encodeField(row.deviceName)).append('\t')
                append(encodeField(row.controlId)).append('\t')
                append(encodeField(row.control)).append('\t')
                append(encodeField(row.gesture)).append('\t')
                append(encodeField(row.action)).append('\t')
                append(encodeNullableField(row.packageName)).append('\t')
                append(encodeField(row.profileId)).append('\t')
                append(encodeNullableField(row.planId)).append('\t')
                append(encodeNullableField(row.ruleId)).append('\t')
                append(row.successCount).append('\t')
                append(row.failureCount)
            }
        }

        private fun encodeShard(rows: Collection<UsageAggregate>): String = encodeShard(rows.toList())

        private fun encodeField(value: String): String =
            "s" + Base64.getUrlEncoder().withoutPadding().encodeToString(value.encodeToByteArray())

        private fun encodeNullableField(value: String?): String =
            value?.let(::encodeField) ?: "n"

        private fun decodeField(value: String): String {
            require(value.startsWith('s')) { "Invalid encoded field" }
            return Base64.getUrlDecoder().decode(value.drop(1)).decodeToString(throwOnInvalidSequence = true)
        }

        private fun decodeNullableField(value: String): String? = when {
            value == "n" -> null
            value.startsWith('s') -> decodeField(value)
            else -> throw IllegalArgumentException("Invalid nullable field")
        }

        private fun decodeShard(contents: ByteArray): Map<UsageKey, UsageCounts> {
            val text = contents.decodeToString(throwOnInvalidSequence = true)
            val lines = text.split('\n')
            require(lines.firstOrNull() == FILE_HEADER) { "Unsupported usage statistics format" }

            val rows = linkedMapOf<UsageKey, UsageCounts>()
            lines.drop(1).filter(String::isNotEmpty).forEach { line ->
                val columns = line.split('\t')
                require(columns.size == 13) { "Invalid usage statistics row" }
                val day = decodeField(columns[0])
                require(LocalDate.parse(day).toString() == day) { "Invalid usage day" }
                val key = UsageKey(
                    day = day,
                    deviceId = decodeField(columns[1]),
                    deviceName = decodeField(columns[2]),
                    controlId = decodeField(columns[3]),
                    control = decodeField(columns[4]),
                    gesture = decodeField(columns[5]),
                    action = decodeField(columns[6]),
                    packageName = decodeNullableField(columns[7]),
                    profileId = decodeField(columns[8]),
                    planId = decodeNullableField(columns[9]),
                    ruleId = decodeNullableField(columns[10]),
                )
                val successes = columns[11].toLong().also { require(it >= 0) }
                val failures = columns[12].toLong().also { require(it >= 0) }
                require(successes > 0 || failures > 0) { "Empty usage aggregate" }
                val existing = rows[key]
                rows[key] = UsageCounts(
                    successCount = Math.addExact(existing?.successCount ?: 0L, successes),
                    failureCount = Math.addExact(existing?.failureCount ?: 0L, failures),
                )
            }
            return rows
        }
    }
}

private data class UsageKey(
    val day: String,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val gesture: String,
    val action: String,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
    val ruleId: String?,
) {
    fun month(): String = YearMonth.from(LocalDate.parse(day)).toString()

    fun toAggregate(counts: UsageCounts): UsageAggregate = UsageAggregate(
        day = day,
        deviceId = deviceId,
        deviceName = deviceName,
        controlId = controlId,
        control = control,
        gesture = gesture,
        action = action,
        packageName = packageName,
        profileId = profileId,
        planId = planId,
        ruleId = ruleId,
        successCount = counts.successCount,
        failureCount = counts.failureCount,
    )

    companion object {
        fun from(record: UsageRecord): UsageKey = UsageKey(
            day = record.day,
            deviceId = record.deviceId,
            deviceName = record.deviceName,
            controlId = record.controlId,
            control = record.control,
            gesture = record.gesture,
            action = record.action,
            packageName = record.packageName,
            profileId = record.profileId,
            planId = record.planId,
            ruleId = record.ruleId,
        )
    }
}

private data class UsageCounts(
    var successCount: Long = 0L,
    var failureCount: Long = 0L,
)
