package com.knj.keyweave.runtime

import android.annotation.SuppressLint
import android.accessibilityservice.AccessibilityService
import com.knj.keyweave.model.SystemAction

internal sealed interface SystemActionExecution {
    data object Executed : SystemActionExecution
    data object Failed : SystemActionExecution
    data object UnavailableOnDevice : SystemActionExecution
    data class RequiresAndroidApi(val minimumApi: Int) : SystemActionExecution
}

@SuppressLint("NewApi")
internal fun executeSystemAction(
    action: SystemAction,
    apiLevel: Int,
    availableGlobalActions: Set<Int>,
    performGlobalAction: (Int) -> Boolean,
): SystemActionExecution {
    if (!action.isAvailableOn(apiLevel)) {
        return SystemActionExecution.RequiresAndroidApi(action.minimumApi)
    }

    val globalAction = when (action) {
        SystemAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
        SystemAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
        SystemAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
        SystemAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        SystemAction.DISMISS_NOTIFICATION_SHADE -> AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
        SystemAction.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        SystemAction.POWER_DIALOG -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
        SystemAction.TOGGLE_SPLIT_SCREEN -> AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
        SystemAction.LOCK_SCREEN -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
        SystemAction.TAKE_SCREENSHOT -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
        SystemAction.ALL_APPS -> AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS
        SystemAction.HEADSETHOOK -> AccessibilityService.GLOBAL_ACTION_KEYCODE_HEADSETHOOK
        SystemAction.DPAD_UP -> AccessibilityService.GLOBAL_ACTION_DPAD_UP
        SystemAction.DPAD_DOWN -> AccessibilityService.GLOBAL_ACTION_DPAD_DOWN
        SystemAction.DPAD_LEFT -> AccessibilityService.GLOBAL_ACTION_DPAD_LEFT
        SystemAction.DPAD_RIGHT -> AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT
        SystemAction.DPAD_CENTER -> AccessibilityService.GLOBAL_ACTION_DPAD_CENTER
        SystemAction.MENU -> AccessibilityService.GLOBAL_ACTION_MENU
        SystemAction.MEDIA_PLAY_PAUSE -> AccessibilityService.GLOBAL_ACTION_MEDIA_PLAY_PAUSE
    }

    if (globalAction !in availableGlobalActions) return SystemActionExecution.UnavailableOnDevice

    return if (performGlobalAction(globalAction)) {
        SystemActionExecution.Executed
    } else {
        SystemActionExecution.Failed
    }
}
