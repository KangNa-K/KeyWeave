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
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.YearMonth

internal enum class InputUsageKind { PRESS, ROTARY_STEP, DIRECTION_STEP, MENU_SELECTION }

internal data class InputUsageRecord(
    val day: String,
    val hour: Int,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val kind: InputUsageKind,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
    val mapped: Boolean,
)

data class InputUsageAggregate(
    val day: String,
    val hour: Int,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val kind: String,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
    val count: Long,
    val mappedCount: Long,
)

/** Persists semantic input counts separately from completed action results. */
internal class InputUsageStatsStore(
    private val directory: File,
    private val scope: CoroutineScope,
) {
    private val diskMutex = Mutex()
    private val lock = Any()
    private val pending = linkedMapOf<InputUsageKey, InputUsageCounts>()
    private val unreadableShards = mutableSetOf<String>()
    private var flushJob: Job? = null

    fun record(record: InputUsageRecord) {
        val key = InputUsageKey.from(record)
        require(key.hour in 0..23) { "hour must be between 0 and 23" }
        synchronized(lock) {
            val counts = pending.getOrPut(key) { InputUsageCounts() }
            counts.count = Math.addExact(counts.count, 1L)
            if (record.mapped) counts.mappedCount = Math.addExact(counts.mappedCount, 1L)
            scheduleFlushLocked()
        }
    }

    suspend fun query(filter: UsageFilter): List<InputUsageAggregate> = withContext(Dispatchers.IO) {
        diskMutex.withLock {
            synchronized(lock) { cancelFlushLocked() }
            ensureDirectory()
            flushPendingLocked()

            val query = UsageQuery(filter)
            val files = directory.listFiles() ?: throw IOException("Unable to list input usage statistics directory")
            val rows = mutableListOf<InputUsageAggregate>()
            files.filter { INPUT_SHARD_PATTERN.matches(it.name) }.sortedBy { it.name }.forEach { file ->
                readShard(file).forEach { (key, counts) ->
                    if (query.matches(key.day, key.deviceId, key.packageName, key.profileId, key.planId)) {
                        rows.add(key.toAggregate(counts))
                    }
                }
            }
            rows.sortWith(compareBy(InputUsageAggregate::day, InputUsageAggregate::hour, InputUsageAggregate::deviceId, InputUsageAggregate::controlId))
            rows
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
            val files = directory.listFiles() ?: throw IOException("Unable to list input usage statistics directory")
            files.filter { INPUT_FILE_PATTERN.matches(it.name) }.forEach { file ->
                if (!file.delete() && file.exists()) throw IOException("Unable to delete ${file.name}")
            }
        }
    }

    suspend fun export(): String {
        val rows = query(UsageFilter(UsageRange.ALL))
        return buildJsonObject {
            putJsonArray("inputAggregates") {
                rows.forEach { row ->
                    add(buildJsonObject {
                        put("day", row.day)
                        put("hour", row.hour)
                        put("deviceId", row.deviceId)
                        put("deviceName", row.deviceName)
                        put("controlId", row.controlId)
                        put("control", row.control)
                        put("kind", row.kind)
                        put("packageName", row.packageName)
                        put("profileId", row.profileId)
                        put("planId", row.planId)
                        put("count", row.count)
                        put("mappedCount", row.mappedCount)
                    })
                }
            }
        }.toString()
    }

    private fun scheduleFlushLocked() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch(Dispatchers.IO) {
            delay(300L)
            val currentJob = currentCoroutineContext()[Job]
            diskMutex.withLock {
                synchronized(lock) {
                    if (flushJob !== currentJob) return@withLock
                    flushJob = null
                }
                runCatching { flushPendingLocked() }
            }
        }
    }

    private fun cancelFlushLocked() {
        flushJob?.cancel()
        flushJob = null
    }

    private fun flushPendingLocked() {
        val snapshot = synchronized(lock) { pending.mapValues { (_, counts) -> counts.copy() } }
        if (snapshot.isEmpty()) return
        val months = snapshot.entries.groupBy { it.key.month() }.toSortedMap()
        months.forEach { (month, monthRows) ->
            val file = shardFile(month)
            val merged = readShard(file).toMutableMap()
            monthRows.forEach { (key, counts) ->
                val previous = merged[key]
                merged[key] = InputUsageCounts(
                    count = Math.addExact(previous?.count ?: 0L, counts.count),
                    mappedCount = Math.addExact(previous?.mappedCount ?: 0L, counts.mappedCount),
                )
            }
            writeAtomically(file, encode(merged).encodeToByteArray())
            synchronized(lock) {
                monthRows.forEach { (key, written) ->
                    val remaining = pending.getValue(key)
                    remaining.count -= written.count
                    remaining.mappedCount -= written.mappedCount
                    if (remaining.count == 0L) pending.remove(key)
                }
            }
        }
    }

    private fun readShard(file: File): Map<InputUsageKey, InputUsageCounts> {
        if (file.absolutePath in unreadableShards) return emptyMap()
        return try {
            val month = YearMonth.parse(requireNotNull(INPUT_SHARD_PATTERN.matchEntire(file.name)).groupValues[1])
            val bytes = if (isAndroidRuntime()) AtomicFile(file).readFully() else Files.readAllBytes(file.toPath())
            decodeShard(bytes, month)
        } catch (_: FileNotFoundException) {
            emptyMap()
        } catch (_: NoSuchFileException) {
            emptyMap()
        } catch (_: Exception) {
            isolateCorruptShard(file)
            emptyMap()
        }
    }

    private fun decodeShard(bytes: ByteArray, month: YearMonth): Map<InputUsageKey, InputUsageCounts> {
        val lines = bytes.decodeToString(throwOnInvalidSequence = true).split('\n')
        require(lines.firstOrNull() == FILE_HEADER) { "Unsupported input statistics format" }
        val decoder = UsageShardDecoder(month)
        val rows = linkedMapOf<InputUsageKey, InputUsageCounts>()
        lines.drop(1).filter(String::isNotEmpty).forEach { line ->
            val fields = line.split('\t')
            require(fields.size == 12) { "Invalid input statistics row" }
            val key = InputUsageKey(
                day = decoder.day(fields[0]),
                hour = fields[1].toInt().also { require(it in 0..23) },
                deviceId = decoder.decode(fields[2]),
                deviceName = decoder.decode(fields[3]),
                controlId = decoder.decode(fields[4]),
                control = decoder.decode(fields[5]),
                kind = decoder.decode(fields[6]),
                packageName = decoder.decodeNullable(fields[7]),
                profileId = decoder.decode(fields[8]),
                planId = decoder.decodeNullable(fields[9]),
            )
            val counts = InputUsageCounts(fields[10].toLong(), fields[11].toLong())
            require(counts.count > 0 && counts.mappedCount in 0..counts.count)
            val previous = rows[key]
            rows[key] = InputUsageCounts(
                count = Math.addExact(previous?.count ?: 0L, counts.count),
                mappedCount = Math.addExact(previous?.mappedCount ?: 0L, counts.mappedCount),
            )
        }
        return rows
    }

    private fun isolateCorruptShard(file: File) {
        val archived = File(file.parentFile, "${file.name}.corrupt-${System.nanoTime()}")
        try {
            Files.move(file.toPath(), archived.toPath())
        } catch (_: Exception) {
            unreadableShards += file.absolutePath
        }
    }

    private fun writeAtomically(file: File, contents: ByteArray) {
        if (isAndroidRuntime()) {
            val atomic = AtomicFile(file)
            val output = atomic.startWrite()
            try {
                output.write(contents)
                output.fd.sync()
                atomic.finishWrite(output)
            } catch (error: Exception) {
                atomic.failWrite(output)
                throw error
            }
            return
        }
        val temporary = File(file.path + ".new")
        FileOutputStream(temporary).use { output ->
            output.write(contents)
            output.fd.sync()
        }
        try {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Unable to create input statistics directory")
        }
    }

    private fun shardFile(month: String) = File(directory, "input-$month$FILE_EXTENSION")

    private fun encode(rows: Map<InputUsageKey, InputUsageCounts>): String = buildString {
        append(FILE_HEADER)
        rows.toSortedMap().forEach { (key, counts) ->
            append('\n')
            append(encodeUsageField(key.day.toString())).append('\t')
            append(key.hour).append('\t')
            append(encodeUsageField(key.deviceId)).append('\t')
            append(encodeUsageField(key.deviceName)).append('\t')
            append(encodeUsageField(key.controlId)).append('\t')
            append(encodeUsageField(key.control)).append('\t')
            append(encodeUsageField(key.kind)).append('\t')
            append(encodeUsageField(key.packageName)).append('\t')
            append(encodeUsageField(key.profileId)).append('\t')
            append(encodeUsageField(key.planId)).append('\t')
            append(counts.count).append('\t')
            append(counts.mappedCount)
        }
    }

    private fun isAndroidRuntime() = System.getProperty("java.vm.name").orEmpty().contains("Dalvik", ignoreCase = true)

    private companion object {
        const val FILE_EXTENSION = ".kwstats"
        const val FILE_HEADER = "KEYWEAVE_INPUT_USAGE\t1"
        val INPUT_SHARD_PATTERN = Regex("input-(\\d{4}-\\d{2})\\.kwstats")
        val INPUT_FILE_PATTERN = Regex("input-\\d{4}-\\d{2}\\.kwstats(?:\\..*)?")
    }
}

private data class InputUsageKey(
    val day: LocalDate,
    val hour: Int,
    val deviceId: String,
    val deviceName: String,
    val controlId: String,
    val control: String,
    val kind: String,
    val packageName: String?,
    val profileId: String,
    val planId: String?,
) : Comparable<InputUsageKey> {
    fun month() = YearMonth.from(day).toString()

    fun toAggregate(counts: InputUsageCounts) = InputUsageAggregate(
        day.toString(), hour, deviceId, deviceName, controlId, control, kind, packageName, profileId, planId,
        counts.count, counts.mappedCount,
    )

    override fun compareTo(other: InputUsageKey): Int = compareValuesBy(
        this, other,
        InputUsageKey::day,
        InputUsageKey::hour,
        InputUsageKey::deviceId,
        InputUsageKey::deviceName,
        InputUsageKey::controlId,
        InputUsageKey::control,
        InputUsageKey::kind,
        InputUsageKey::packageName,
        InputUsageKey::profileId,
        InputUsageKey::planId,
    )

    companion object {
        fun from(record: InputUsageRecord) = InputUsageKey(
            parseUsageDay(record.day), record.hour, record.deviceId, record.deviceName, record.controlId, record.control,
            record.kind.name, record.packageName, record.profileId, record.planId,
        )
    }
}

private data class InputUsageCounts(var count: Long = 0L, var mappedCount: Long = 0L)
