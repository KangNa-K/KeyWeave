package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class DialogSize(val maxWidth: Dp, val maxHeight: Dp, val fillHeight: Boolean = false) {
    Prompt(560.dp, 640.dp),
    Details(760.dp, 720.dp),
    Picker(960.dp, 760.dp, fillHeight = true),
    Settings(1200.dp, 720.dp, fillHeight = true),
    Workbench(1280.dp, 900.dp, fillHeight = true),
}

internal fun Modifier.dialogSize(size: DialogSize): Modifier {
    // Apply the window insets before the caps so smaller windows keep the same outer margin.
    val bounds = imePadding().padding(12.dp)
        .sizeIn(maxWidth = size.maxWidth, maxHeight = size.maxHeight)
        .fillMaxWidth()
    return if (size.fillHeight) bounds.fillMaxHeight() else bounds
}

// Keep the same content subtree (and focused text field) while the IME changes the bounds.
@Composable
internal fun DialogBodyWithActions(
    inlineActions: Boolean,
    actions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            content()
            if (!inlineActions) actions()
        }
        if (inlineActions) actions()
    }
}

@Composable
internal fun KeyWeaveAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    size: DialogSize = DialogSize.Prompt,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.dialogSize(size),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge) },
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyWeaveFormDialog(
    onDismissRequest: () -> Unit,
    title: String,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    size: DialogSize = DialogSize.Prompt,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.dialogSize(size),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            BoxWithConstraints {
                val short = WindowInsets.isImeVisible && maxHeight < 220.dp * LocalDensity.current.fontScale
                val inline = short && maxWidth >= 380.dp
                val padding = if (short) 12.dp else 24.dp
                DialogBodyWithActions(
                    inlineActions = inline,
                    modifier = Modifier.padding(horizontal = padding, vertical = if (short) 4.dp else 16.dp),
                    actions = {
                        FlowRow(
                            modifier = if (inline) Modifier.padding(start = 8.dp) else Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            dismissButton()
                            confirmButton()
                        }
                    },
                ) {
                    if (!short) {
                        Text(title, Modifier.padding(top = 4.dp, bottom = 12.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge)
                    }
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth().padding(bottom = if (short) 0.dp else 12.dp)) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                    }
                }
            }
        }
    }
}
