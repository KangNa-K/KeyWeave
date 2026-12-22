package com.knj.keyweave.runtime

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardRepeatTest {
    @Test
    fun onlyFirstRepeatCarriesLongPressFlag() {
        assertEquals(
            listOf(KeyEvent.FLAG_LONG_PRESS, 0, 0, 0),
            (1..4).map(::keyboardRepeatFlags),
        )
    }
}
