package com.knj.keyweave.runtime

import android.accessibilityservice.AccessibilityService
import com.knj.keyweave.model.SystemAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemActionExecutorTest {
    @Test
    fun everySystemActionDispatchesToItsAndroidGlobalAction() {
        val expectedCodes = mapOf(
            SystemAction.BACK to AccessibilityService.GLOBAL_ACTION_BACK,
            SystemAction.HOME to AccessibilityService.GLOBAL_ACTION_HOME,
            SystemAction.RECENTS to AccessibilityService.GLOBAL_ACTION_RECENTS,
            SystemAction.NOTIFICATIONS to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
            SystemAction.DISMISS_NOTIFICATION_SHADE to AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE,
            SystemAction.QUICK_SETTINGS to AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
            SystemAction.POWER_DIALOG to AccessibilityService.GLOBAL_ACTION_POWER_DIALOG,
            SystemAction.TOGGLE_SPLIT_SCREEN to AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN,
            SystemAction.LOCK_SCREEN to AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
            SystemAction.TAKE_SCREENSHOT to AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT,
            SystemAction.ALL_APPS to AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS,
            SystemAction.HEADSETHOOK to AccessibilityService.GLOBAL_ACTION_KEYCODE_HEADSETHOOK,
            SystemAction.DPAD_UP to AccessibilityService.GLOBAL_ACTION_DPAD_UP,
            SystemAction.DPAD_DOWN to AccessibilityService.GLOBAL_ACTION_DPAD_DOWN,
            SystemAction.DPAD_LEFT to AccessibilityService.GLOBAL_ACTION_DPAD_LEFT,
            SystemAction.DPAD_RIGHT to AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT,
            SystemAction.DPAD_CENTER to AccessibilityService.GLOBAL_ACTION_DPAD_CENTER,
            SystemAction.MENU to AccessibilityService.GLOBAL_ACTION_MENU,
            SystemAction.MEDIA_PLAY_PAUSE to AccessibilityService.GLOBAL_ACTION_MEDIA_PLAY_PAUSE,
        )

        assertEquals(SystemAction.entries.toSet(), expectedCodes.keys)
        expectedCodes.forEach { (action, expectedCode) ->
            var receivedCode: Int? = null

            val result = executeSystemAction(action, action.minimumApi, setOf(expectedCode)) {
                receivedCode = it
                true
            }

            assertEquals(SystemActionExecution.Executed, result)
            assertEquals(expectedCode, receivedCode)
        }
    }

    @Test
    fun actionsRequireTheirMinimumAndroidApiBeforeCallingTheService() {
        val unavailableActions = listOf(
            SystemAction.DISMISS_NOTIFICATION_SHADE to 30,
            SystemAction.DPAD_CENTER to 32,
            SystemAction.MEDIA_PLAY_PAUSE to 35,
        )

        unavailableActions.forEach { (action, apiLevel) ->
            var called = false

            val result = executeSystemAction(action, apiLevel, emptySet()) {
                called = true
                true
            }

            assertEquals(SystemActionExecution.RequiresAndroidApi(action.minimumApi), result)
            assertTrue(!called)
        }
    }

    @Test
    fun reportsWhenAndroidRejectsAnOtherwiseAvailableAction() {
        val action = AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
        val result = executeSystemAction(SystemAction.TAKE_SCREENSHOT, 30, setOf(action)) { false }

        assertEquals(SystemActionExecution.Failed, result)
    }

    @Test
    fun reportsWhenTheSystemDoesNotAdvertiseAnAction() {
        var called = false

        val result = executeSystemAction(SystemAction.TOGGLE_SPLIT_SCREEN, 30, emptySet()) {
            called = true
            true
        }

        assertEquals(SystemActionExecution.UnavailableOnDevice, result)
        assertTrue(!called)
    }
}
