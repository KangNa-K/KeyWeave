package com.knj.keyweave.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutKeyGroupsTest {
    @Test fun functionKeysContainExactlyTheTwoAndroidFunctionKeyRanges() {
        val expected = (KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12).toList() +
            (KeyEvent.KEYCODE_F13..KeyEvent.KEYCODE_F24).toList()
        assertEquals(24, expected.size)
        assertEquals(expected, shortcutKeyGroups.single { it.first == "功能键" }.second)
    }
}
