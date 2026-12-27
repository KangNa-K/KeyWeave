package com.knj.keyweave.runtime

import android.os.SystemClock
import com.knj.keyweave.model.ActionMenu
import com.knj.keyweave.model.GyroGripCalibration
import com.knj.keyweave.model.GyroSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal data class WheelSelection(
    val group: Int,
    val slot: Int = -1,
    val angleDegrees: Float? = null,
    val strength: Float = 0f,
    val centered: Boolean = slot < 0,
)

internal typealias GyroWheelTarget = WheelSelection

internal object GripVectorCalibration {
    fun apply(x: Float, y: Float, calibration: GyroGripCalibration): Pair<Float, Float> {
        var rotatedX = if (calibration.horizontalFlip) -x else x
        var rotatedY = if (calibration.verticalFlip) -y else y
        repeat(calibration.rotationQuarterTurns) {
            val nextX = -rotatedY
            rotatedY = rotatedX
            rotatedX = nextX
        }
        return rotatedX to rotatedY
    }
}

internal enum class MotionInputSource { SENSOR, STICK }
internal enum class MotionTimestampClock { UPTIME, ELAPSED_REALTIME }

internal data class MotionInputFrame(
    val x: Float,
    val y: Float,
    val z: Float,
    val timestamp: Long,
    val source: MotionInputSource,
    val timestampClock: MotionTimestampClock = MotionTimestampClock.UPTIME,
) {
    val valid: Boolean
        get() = x.isFinite() && y.isFinite() && z.isFinite() && timestamp > 0L

    fun isFresh(uptimeNanos: Long, elapsedRealtimeNanos: Long = uptimeNanos): Boolean {
        if (!valid) return false
        val nowNanos = when (timestampClock) {
            MotionTimestampClock.UPTIME -> uptimeNanos
            MotionTimestampClock.ELAPSED_REALTIME -> elapsedRealtimeNanos
        }
        val age = nowNanos - timestamp
        return age <= 50_000_000L && age >= -100_000_000L
    }
}

/** Keeps only the latest motion frame and applies it at the display cadence. */
internal class LatestMotionFrameDispatcher(
    private val scope: CoroutineScope,
    private val onFrame: (MotionInputFrame) -> Unit,
) : Closeable {
    private val pending = AtomicReference<MotionInputFrame?>(null)
    private var job: Job? = null
    private var latestTimestamp = 0L
    private var latestTimestampClock: MotionTimestampClock? = null
    @Volatile private var closed = false

    @Synchronized
    fun offer(frame: MotionInputFrame) {
        if (closed || !frame.valid) return
        if (!frame.isFresh(System.nanoTime(), SystemClock.elapsedRealtimeNanos())) return
        if (frame.timestampClock == latestTimestampClock && frame.timestamp < latestTimestamp) return
        latestTimestamp = frame.timestamp
        latestTimestampClock = frame.timestampClock
        pending.set(frame)
        if (job?.isActive != true) job = scope.launch(Dispatchers.Main.immediate) { drain() }
    }

    private suspend fun drain() {
        while (!closed) {
            val frame = pending.getAndSet(null)
            if (frame == null) {
                synchronized(this) {
                    if (pending.get() == null) {
                        job = null
                        return
                    }
                }
                continue
            }
            onFrame(frame)
            // Drain twice per 60 Hz frame at most. The pending slot still
            // collapses bursts, while the shorter interval reduces the time
            // between a fresh controller sample and the next rendered pose.
            delay(8L)
        }
        synchronized(this) { job = null }
    }

    override fun close() {
        closed = true
        pending.set(null)
        job?.cancel()
        job = null
    }
}

/** Converts a normalized two dimensional motion vector into a stable wheel target. */
internal class WheelPointerTracker(
    private val activationThreshold: Float,
    private val centerThreshold: Float,
    private val boundaryHysteresisDegrees: Float = 6f,
) {
    private var previousSlot = -1
    private var group = 0

    fun reset(group: Int = this.group) {
        this.group = group.coerceIn(0, 2)
        previousSlot = -1
    }

    fun setGroup(group: Int) {
        this.group = group.coerceIn(0, 2)
    }

    fun update(
        x: Float,
        y: Float,
        group: Int = this.group,
        activationThresholdOverride: Float = activationThreshold,
    ): WheelSelection {
        this.group = group.coerceIn(0, 2)
        if (!x.isFinite() || !y.isFinite()) return WheelSelection(this.group)

        val radius = hypot(x, y)
        if (radius <= centerThreshold) {
            previousSlot = -1
            return WheelSelection(this.group, centered = true)
        }
        if (radius < activationThresholdOverride) {
            return WheelSelection(
                group = this.group,
                angleDegrees = angleDegrees(x, y),
                strength = strength(radius),
                centered = false,
            )
        }

        val angle = angleDegrees(x, y)
        val candidate = sector(angle)
        val slot = if (previousSlot >= 0 && angularDistance(angle, previousSlot * 45f) <=
            22.5f + boundaryHysteresisDegrees
        ) previousSlot else candidate
        previousSlot = slot
        return WheelSelection(
            group = this.group,
            slot = slot,
            angleDegrees = angle,
            strength = strength(radius),
        )
    }

    private fun strength(radius: Float) = ((radius - centerThreshold) /
        (1f - centerThreshold).coerceAtLeast(.01f)).coerceIn(0f, 1f)

    private fun sector(angle: Float) = ((angle + 22.5f) / 45f).toInt().mod(8)

    private fun angleDegrees(x: Float, y: Float) =
        ((Math.toDegrees(atan2(x.toDouble(), -y.toDouble())) + 360.0) % 360.0).toFloat()

    private fun angularDistance(first: Float, second: Float): Float =
        abs((first - second + 540f) % 360f - 180f)
}

internal fun GyroSettings.hasEnabledWheelFor(
    keyCode: Int,
    menus: List<ActionMenu>,
    enabledOverride: Boolean = enabled,
): Boolean {
    if (!enabledOverride || keyCode == 0 || keyCode != wheelButtonCode) return false
    return menus.any { it.id == wheelMenuId && it.enabled && it.wheel }
}

/** Integrates short controller movements while the wheel button is held. */
internal class GyroMotion(
    private val deadZone: Float,
    private val sensitivity: Float,
    private val stickActivationThreshold: Float = .22f,
) {
    private val pointer = WheelPointerTracker(
        activationThreshold = .08f,
        centerThreshold = .045f,
    )
    private var pitch = 0f
    private var roll = 0f
    private var twist = 0f
    private var lastTimestamp = 0L
    private var firstTimestamp = 0L
    private var group = 0
    private var selection = WheelSelection(0, centered = true)
    private var gravityReady = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var baselineGravityX = 0f
    private var baselineGravityY = 0f
    private var baselineGravityZ = 0f

    /**
     * Provides a low frequency gravity correction for the integrated gyro.
     * The first stable gravity sample becomes the neutral holding posture.
     */
    fun acceleration(x: Float, y: Float, z: Float, timestamp: Long) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite() || timestamp <= 0L) return
        val length = hypot(hypot(x, y), z)
        if (length < .1f) return
        val normalizedX = x / length
        val normalizedY = y / length
        val normalizedZ = z / length
        if (!gravityReady) {
            gravityX = normalizedX
            gravityY = normalizedY
            gravityZ = normalizedZ
            baselineGravityX = normalizedX
            baselineGravityY = normalizedY
            baselineGravityZ = normalizedZ
            gravityReady = true
            return
        }
        val smoothing = .14f
        gravityX += (normalizedX - gravityX) * smoothing
        gravityY += (normalizedY - gravityY) * smoothing
        gravityZ += (normalizedZ - gravityZ) * smoothing
    }

    fun tilt(x: Float, y: Float, z: Float, timestamp: Long): Pair<Float, Float>? {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite() || timestamp <= lastTimestamp) return null
        if (firstTimestamp == 0L) firstTimestamp = timestamp
        integrate(x, y, z, timestamp)
        fuseGravity()
        return if (timestamp - firstTimestamp < 80_000_000L) 0f to 0f else roll to pitch
    }

    fun wheel(
        x: Float, y: Float, z: Float, timestamp: Long,
        toScreen: ((Float, Float) -> Pair<Float, Float>)? = null,
    ): GyroWheelTarget {
        val angles = tilt(x, y, z, timestamp) ?: return selection
        val (horizontal, vertical) = toScreen?.invoke(angles.first, angles.second) ?: angles
        updateGroup()
        selection = pointer.update(horizontal, vertical, group)
        return selection
    }

    /** Selects a wheel sector from an already normalized motion or stick vector. */
    fun wheelFromStick(x: Float, y: Float): GyroWheelTarget {
        if (!x.isFinite() || !y.isFinite()) return selection
        selection = pointer.update(x, y, group, stickActivationThreshold)
        return selection
    }

    fun reset(group: Int = 0) {
        pitch = 0f
        roll = 0f
        twist = 0f
        lastTimestamp = 0L
        firstTimestamp = 0L
        this.group = group.coerceIn(0, 2)
        selection = WheelSelection(this.group, centered = true)
        gravityReady = false
        gravityX = 0f
        gravityY = 0f
        gravityZ = 0f
        baselineGravityX = 0f
        baselineGravityY = 0f
        baselineGravityZ = 0f
        pointer.reset(this.group)
    }

    fun setGroup(group: Int) {
        this.group = group.coerceIn(0, 2)
        pointer.setGroup(this.group)
    }

    fun selectNextGroup(): WheelSelection {
        group = (group + 1) % 3
        twist = Math.toRadians(group * 120.0).toFloat()
        pointer.setGroup(group)
        selection = WheelSelection(group, centered = true)
        return selection
    }

    private fun integrate(x: Float, y: Float, z: Float, timestamp: Long) {
        if (lastTimestamp == 0L) {
            lastTimestamp = timestamp
            return
        }
        val dt = ((timestamp - lastTimestamp) / 1_000_000_000f).coerceIn(0f, .05f)
        lastTimestamp = timestamp
        pitch = (pitch + deadZoned(x) * dt * sensitivity).coerceIn(-PI.toFloat(), PI.toFloat())
        roll = (roll + deadZoned(y) * dt * sensitivity).coerceIn(-PI.toFloat(), PI.toFloat())
        twist = (twist + deadZoned(z) * dt * sensitivity).coerceIn(-4f * PI.toFloat(), 4f * PI.toFloat())
    }

    private fun updateGroup() {
        val degrees = Math.toDegrees(twist.toDouble()).toFloat()
        val relative = ((degrees - group * 120f + 540f) % 360f) - 180f
        when {
            relative > 72f -> group = (group + 1).mod(3)
            relative < -72f -> group = (group + 2).mod(3)
        }
    }

    private fun fuseGravity() {
        if (!gravityReady) return
        // Gravity rotates in the plane perpendicular to the rotation axis.
        // Use its cross product with the opening posture in controller coordinates.
        val sinPitch = gravityY * baselineGravityZ - gravityZ * baselineGravityY
        val sinRoll = gravityZ * baselineGravityX - gravityX * baselineGravityZ
        val correctionX = kotlin.math.asin(sinPitch.coerceIn(-1f, 1f)) * sensitivity
        val correctionY = kotlin.math.asin(sinRoll.coerceIn(-1f, 1f)) * sensitivity
        pitch += (correctionX - pitch) * .03f * (1f - baselineGravityX * baselineGravityX)
        roll += (correctionY - roll) * .03f * (1f - baselineGravityY * baselineGravityY)
    }

    private fun deadZoned(value: Float) = if (abs(value) < deadZone) 0f else value
}
