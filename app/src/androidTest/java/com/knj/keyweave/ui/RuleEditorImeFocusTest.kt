package com.knj.keyweave.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.knj.keyweave.model.InputControl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RuleEditorImeFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun feedbackLabelKeepsFocusWhenAvailableHeightChanges() {
        var height by mutableStateOf(720.dp)
        var draft by mutableStateOf(
            MappingDraft(profileId = "default", packageName = null, control = InputControl.Key(29)),
        )

        compose.setContent {
            KeyWeaveManagementTheme {
                Box(Modifier.size(400.dp, height)) {
                    EditorPanel(
                        modifier = Modifier.fillMaxSize(),
                        draft = draft,
                        scopeName = "全局",
                        device = null,
                        fallback = null,
                        ready = true,
                        accessibility = AccessibilityStatus.CONNECTED,
                        keyboardReady = true,
                        fixedTourBoxModel = null,
                        padLabel = "按键",
                        availableGestures = emptySet(),
                        apps = emptyList(),
                        onChange = { draft = it },
                        onBack = {},
                        onAccess = {},
                        onLearn = {},
                        onSelectApp = {},
                        onRecord = { _, _ -> },
                        onTestTouch = {},
                        onSave = {},
                        onDelete = null,
                    )
                }
            }
        }

        compose.onNodeWithText("触发提示名称").performClick().assertIsFocused()
        compose.runOnIdle { height = 260.dp }
        compose.onNodeWithText("触发提示名称").assertIsFocused().performTextInput("Pan")
        compose.runOnIdle { assertEquals("Pan", draft.feedbackLabel) }
    }
}
