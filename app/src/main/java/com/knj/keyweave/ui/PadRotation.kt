package com.knj.keyweave.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

internal enum class PadRotation {
    Normal, Right, Inverted, Left;

    val vertical get() = this == Right || this == Left
    val degrees get() = ordinal * 90
    fun ratio(view: Rect) = if (vertical) view.height / view.width else view.width / view.height

    fun rotate(point: Offset) = when (this) {
        Normal -> point
        Right -> Offset(-point.y, point.x)
        Inverted -> -point
        Left -> Offset(point.y, -point.x)
    }

    // Slot IDs stay physical. Only direction names and symbols follow the grip.
    fun displaySlot(slot: Int): Int {
        val start = when (slot) {
            in 1..4 -> 1
            in 17..20 -> 17
            in 21..24 -> 21
            else -> return slot
        }
        val index = clockwise.indexOf(slot - start + 1)
        return clockwise[(index + ordinal) % 4] + start - 1
    }

    /** Rotate a physical joystick vector into the orientation shown by the diagram. */
    fun rotateVector(x: Float, y: Float): Pair<Float, Float> = when (this) {
        Normal -> x to y
        Right -> -y to x
        Inverted -> -x to -y
        Left -> y to -x
    }

    fun arrow(slot: Int) = arrows[displaySlot(slot) - 1]

    companion object {
        private val clockwise = listOf(1, 4, 2, 3)
        private val arrows = listOf("↑", "↓", "←", "→")
    }
}

internal fun DeviceDiagram.Pad.displayKey(slot: Int, rotation: PadRotation) =
    keysBySlot.getValue(rotation.displaySlot(slot))

private fun Context.diagramPreferences() = getSharedPreferences("device_diagrams", Context.MODE_PRIVATE)

internal fun Context.padRotation(diagram: DeviceDiagram.Pad): PadRotation {
    val prefs = diagramPreferences()
    return PadRotation.entries.getOrNull(prefs.getInt("${diagram.key}.rotation", 0)) ?: PadRotation.Normal
}

@Composable
internal fun DeviceDiagram.Pad.rotation(): PadRotation {
    val prefs = LocalContext.current.diagramPreferences()
    val name = "$key.rotation"
    fun read() = PadRotation.entries.getOrNull(prefs.getInt(name, 0)) ?: PadRotation.Normal
    var current by remember(prefs, name) { mutableStateOf(read()) }
    DisposableEffect(prefs, name) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == name || changed == null) current = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        current = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return current
}

@Composable
internal fun PadRotationButton(diagram: DeviceDiagram.Pad, showLabel: Boolean = false) {
    val prefs = LocalContext.current.diagramPreferences()
    val rotation = diagram.rotation()
    val description = "顺时针旋转${diagram.title}设备图"
    val rotate = {
        val name = "${diagram.key}.rotation"
        prefs.edit().putInt(name, (prefs.getInt(name, 0) + 1) % 4).apply()
    }
    if (showLabel) {
        TextButton(
            modifier = Modifier.semantics {
                contentDescription = description
                stateDescription = "${rotation.degrees}°"
            },
            onClick = rotate,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.AutoMirrored.Outlined.RotateRight, null, Modifier.size(20.dp))
                Text("旋转", maxLines = 1, softWrap = false)
            }
        }
    } else {
        IconButton(
            modifier = Modifier.semantics { stateDescription = "${rotation.degrees}°" },
            onClick = rotate,
        ) {
            Icon(Icons.AutoMirrored.Outlined.RotateRight, description)
        }
    }
}

// Measure the landscape artwork inside its rotated bounds. Compose transforms
// pointer coordinates and accessibility bounds with the same layer.
internal fun Modifier.padRotation(rotation: PadRotation): Modifier {
    if (rotation == PadRotation.Normal) return this
    return layout { measurable, bounds ->
        val child = measurable.measure(if (rotation.vertical) {
            Constraints(bounds.minHeight, bounds.maxHeight, bounds.minWidth, bounds.maxWidth)
        } else bounds)
        val width = if (rotation.vertical) child.height else child.width
        val height = if (rotation.vertical) child.width else child.height
        layout(width, height) {
            child.placeWithLayer((width - child.width) / 2, (height - child.height) / 2) {
                rotationZ = rotation.degrees.toFloat()
            }
        }
    }
}
