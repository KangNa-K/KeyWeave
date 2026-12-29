package com.knj.keyweave.runtime

import com.knj.keyweave.model.ActionFeedbackSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionFeedbackTextTest {
    @Test
    fun identicalActionNameAndShortcutAppearOnce() {
        assertEquals(
            "SPACE",
            buildActionFeedbackText(ActionFeedbackSettings(), true, "已提交键盘事件", "SPACE", "SPACE", null),
        )
    }

    @Test
    fun customLabelReplacesActionNameAndKeepsShortcut() {
        assertEquals(
            "画布平移 · SPACE",
            buildActionFeedbackText(ActionFeedbackSettings(), true, "已提交键盘事件", "SPACE", "SPACE", "画布平移"),
        )
    }

    @Test
    fun duplicateComparisonIgnoresCaseAndWhitespace() {
        assertEquals(
            "space",
            buildActionFeedbackText(ActionFeedbackSettings(), true, "已提交键盘事件", "space", "  SPACE  ", null),
        )
    }

    @Test
    fun displaySettingsControlEachLabelAndFailuresShowTheirResult() {
        val actionOnly = ActionFeedbackSettings(showShortcut = false)
        val shortcutOnly = ActionFeedbackSettings(showActionName = false)
        val hidden = ActionFeedbackSettings(showActionName = false, showShortcut = false)

        assertEquals("平移", buildActionFeedbackText(actionOnly, true, "完成", "Space", "SPACE", "平移"))
        assertEquals("SPACE", buildActionFeedbackText(shortcutOnly, true, "完成", "Space", "SPACE", "平移"))
        assertEquals("", buildActionFeedbackText(hidden, true, "完成", "Space", "SPACE", "平移"))
        assertEquals("执行失败", buildActionFeedbackText(ActionFeedbackSettings(), false, "执行失败", "Space", "SPACE", "平移"))
    }
}
