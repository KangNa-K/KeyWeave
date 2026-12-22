package com.knj.keyweave.bridge


data class StylusSnapshot(
    val rawX: Float,
    val rawY: Float,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val inRange: Boolean,
    val touching: Boolean,
    val uptimeMillis: Long,
)


internal object StylusSnapshotWire {
    fun encode(value: StylusSnapshot): LongArray = longArrayOf(
        value.rawX.toRawBits().toLong(), value.rawY.toRawBits().toLong(),
        value.minX.toRawBits().toLong(), value.maxX.toRawBits().toLong(),
        value.minY.toRawBits().toLong(), value.maxY.toRawBits().toLong(),
        if (value.inRange) 1L else 0L, if (value.touching) 1L else 0L, value.uptimeMillis,
    )

    fun decode(values: LongArray?): StylusSnapshot? {
        if (values == null || values.size != 9 || values[6] !in 0L..1L ||
            values[7] !in 0L..1L || values[8] < 0L
        ) return null
        val coordinates = (0..5).map { Float.fromBits(values[it].toInt()) }
        if (coordinates.any { !it.isFinite() } || coordinates[3] <= coordinates[2] ||
            coordinates[5] <= coordinates[4] || (values[7] == 1L && values[6] == 0L)
        ) return null
        return StylusSnapshot(
            coordinates[0], coordinates[1], coordinates[2], coordinates[3], coordinates[4], coordinates[5],
            values[6] == 1L, values[7] == 1L, values[8],
        )
    }
}
