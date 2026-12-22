package com.knj.keyweave.runtime

import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import com.knj.keyweave.model.TouchLayout

data class WindowTarget(
    val packageName: String,
    val windowId: Int,
    val uid: Int?,
    val bounds: Rect,
    val touchBounds: Rect,
    val menuBounds: Rect,
    val layout: TouchLayout,
    val overlaySession: Int = 0,
) {
    internal constructor(
        packageName: String, windowId: Int, uid: Int?, bounds: Rect, visible: Region, layout: TouchLayout,
    ) : this(packageName, windowId, uid, bounds, visible.recordingBounds(), visible.bounds, layout)

    fun sameWindow(other: WindowTarget?): Boolean = other != null &&
        packageName == other.packageName && windowId == other.windowId && uid == other.uid
}

// RegionIterator splits around even a tiny floating control into horizontal bands.
// Only recorded strokes need to stay entirely inside one unobstructed band.
private fun Region.recordingBounds(): Rect {
    if (isRect) return bounds
    val largest = Rect()
    val part = Rect()
    val parts = RegionIterator(this)
    while (parts.next(part)) {
        if (part.width().toLong() * part.height() > largest.width().toLong() * largest.height()) largest.set(part)
    }
    return largest
}
