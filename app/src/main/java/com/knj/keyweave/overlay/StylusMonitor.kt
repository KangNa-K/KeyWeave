package com.knj.keyweave.overlay

import com.knj.keyweave.bridge.IKeyInjection
import com.knj.keyweave.bridge.IStylusListener
import com.knj.keyweave.bridge.StylusSnapshot
import com.knj.keyweave.bridge.StylusSnapshotWire
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class StylusMonitor(private val scope: CoroutineScope) {
    private var remote: IKeyInjection? = null
    private var job: Job? = null
    private var ready = CompletableDeferred(false)
    private val latest = MutableStateFlow<StylusSnapshot?>(null)

    fun observe(next: IKeyInjection?) {
        if (remote === next && (next == null || job?.isActive == true)) return
        val previous = job
        previous?.cancel()
        remote = next
        latest.value = null
        ready.complete(false)
        if (next == null) return
        val started = CompletableDeferred<Boolean>()
        ready = started
        job = scope.launch {
            previous?.join()
            val listener = object : IStylusListener.Stub() {
                override fun onStylusChanged(snapshot: LongArray?) {
                    val frame = StylusSnapshotWire.decode(snapshot) ?: return
                    scope.launch {
                        if (ready === started && remote === next) accept(frame)
                    }
                }
            }
            try {
                val success = withContext(Dispatchers.IO) {
                    runCatching { next.listenStylus(listener) }.getOrDefault(false)
                }
                started.complete(success)
                if (success) awaitCancellation()
            } finally {
                started.complete(false)
                withContext(NonCancellable + Dispatchers.IO) { runCatching { next.unlistenStylus(listener) } }
            }
        }
    }

    private fun accept(frame: StylusSnapshot) {
        if (frame.uptimeMillis >= (latest.value?.uptimeMillis ?: 0L)) latest.value = frame
    }

    suspend fun positionAfterLift(): StylusSnapshot? {
        val source = remote ?: return null
        val session = ready
        if (!session.await()) return null
        var waiting = false
        while (source === remote && session === ready) {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching { StylusSnapshotWire.decode(source.readStylusSnapshot()) }.getOrNull()
            }
            if (source !== remote || session !== ready) return null
            if (snapshot == null) {
                if (latest.value != null) observe(null)
                return null
            }
            accept(snapshot)
            val current = latest.value ?: return null
            if (!current.touching) return if (waiting) current.copy(inRange = true) else current
            waiting = true
            val released = withTimeoutOrNull(500) { latest.first { it?.touching != true } }
            if (released != null) return released.copy(inRange = true)
        }
        return null
    }
}
