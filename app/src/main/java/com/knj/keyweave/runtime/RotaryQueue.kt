package com.knj.keyweave.runtime

import com.knj.keyweave.tourbox.TourBoxControl
import com.knj.keyweave.tourbox.TourBoxWheel
import kotlinx.coroutines.Job

/** Main-thread only. A reversal supersedes even a step whose opposite direction is unbound. */
internal class RotaryQueue {
    private data class Axis(val connection: String, val wheel: TourBoxWheel)
    private val waiting = mutableMapOf<Axis, Job>()

    private fun axis(connection: String, code: Int): Axis {
        val wheel = when (code) {
            TourBoxControl.KNOB_CW.code, TourBoxControl.KNOB_CCW.code -> TourBoxWheel.KNOB
            TourBoxControl.SCROLL_UP.code, TourBoxControl.SCROLL_DOWN.code -> TourBoxWheel.SCROLL
            TourBoxControl.DIAL_CW.code, TourBoxControl.DIAL_CCW.code -> TourBoxWheel.DIAL
            else -> error("Unknown rotary code $code")
        }
        return Axis(connection, wheel)
    }

    fun supersede(connection: String, code: Int) {
        waiting.remove(axis(connection, code))?.cancel()
    }

    fun enqueue(connection: String, code: Int, job: Job) {
        waiting.put(axis(connection, code), job)?.cancel()
    }

    // Once output starts it must finish, including key-up and any remaining macro steps.
    fun remove(job: Job) {
        waiting.values.remove(job)
    }

    companion object {
        fun expired(receivedAt: Long, now: Long) = now - receivedAt >= 48L
    }
}
