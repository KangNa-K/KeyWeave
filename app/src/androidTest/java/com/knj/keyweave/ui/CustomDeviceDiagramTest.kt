package com.knj.keyweave.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.model.CustomControlKind
import com.knj.keyweave.model.CustomDeviceControl
import com.knj.keyweave.model.CustomDeviceMotion
import com.knj.keyweave.model.CustomDeviceMotionPreset
import com.knj.keyweave.model.CustomDeviceTemplate
import com.knj.keyweave.model.DeviceIdentity
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.axisKey
import com.knj.keyweave.model.saveCustomDevice
import com.knj.keyweave.update.AppUpdateController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CustomDeviceDiagramTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun shortSizeDragStaysBelowTenPercentAndCanReverse() {
        val square = rotaryTemplate().controls.first().copy(width = .04f, height = .04f)
        val draft = mutableStateOf(rotaryTemplate().copy(controls = listOf(square)))
        compose.setContent {
            MaterialTheme {
                CustomDeviceEditor(
                    template = draft.value, globalMotion = motionOff(), connectedDevices = emptyList(),
                    recentInput = null, accessibilityReady = false, ready = true,
                    onChange = { draft.value = it }, onSave = {}, onCancel = {}, onCapture = { _, _ -> },
                )
            }
        }
        val slider = compose.onNodeWithContentDescription("控件宽度").performScrollTo()
        slider.performTouchInput { down(Offset(1f, center.y)) }
        fun moveToStep(step: Int) {
            slider.performTouchInput { moveTo(Offset(width * step / 100f, center.y), 20) }
        }
        for (step in 1..20) moveToStep(step)
        compose.runOnIdle {
            val control = draft.value.controls.single()
            assertTrue("width = ${control.width}", control.width in 0.05f..0.10f)
            assertEquals(control.width, control.height, .0001f)
        }
        for (step in 19 downTo 0) moveToStep(step)
        slider.performTouchInput { up() }
        compose.runOnIdle { assertEquals(.04f, draft.value.controls.single().width, .001f) }
    }

    @Test
    fun rotaryControlsExposeThreeZonesThatReceiveRealTouchClicks() {
        val selections = mutableListOf<Pair<String, CustomSignalSlot>>()
        val template = rotaryTemplate()
        val wide = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                CustomDeviceDiagram(
                    template = if (wide.value) template.copy(height = .25f) else template,
                    motion = motionOff(),
                    modifier = Modifier.width(640.dp),
                    onSelect = { control, slot -> selections += control.id to slot },
                )
            }
        }

        fun checkTap(label: String, id: String, x: Float, y: Float, slot: CustomSignalSlot) {
            controlNode(label).performTouchInput {
                click(Offset(width * x, height * y))
            }
            compose.runOnIdle {
                assertEquals("$label at ($x, $y)", listOf(id to slot), selections)
                selections.clear()
            }
            val kind = template.controls.single { it.id == id }.kind
            compose.onNodeWithContentDescription("$label ${slot.title(kind)}", useUnmergedTree = true)
                .assertIsDisplayed().assertHasClickAction()
        }

        checkTap("滚轮", "wheel", .5f, .17f, CustomSignalSlot.POSITIVE)
        checkTap("滚轮", "wheel", .5f, .5f, CustomSignalSlot.PRESS)
        checkTap("滚轮", "wheel", .5f, .83f, CustomSignalSlot.NEGATIVE)
        checkTap("旋钮", "knob", .17f, .5f, CustomSignalSlot.NEGATIVE)
        checkTap("旋钮", "knob", .5f, .5f, CustomSignalSlot.PRESS)
        checkTap("旋钮", "knob", .83f, .5f, CustomSignalSlot.POSITIVE)
        checkTap("转盘", "dial", .17f, .5f, CustomSignalSlot.NEGATIVE)
        checkTap("转盘", "dial", .5f, .5f, CustomSignalSlot.PRESS)
        checkTap("转盘", "dial", .83f, .5f, CustomSignalSlot.POSITIVE)

        compose.runOnIdle { wide.value = true }
        checkTap("转盘", "dial", .38f, .5f, CustomSignalSlot.NEGATIVE)
        checkTap("转盘", "dial", .5f, .5f, CustomSignalSlot.PRESS)
        checkTap("转盘", "dial", .62f, .5f, CustomSignalSlot.POSITIVE)
    }

    @Test
    fun draggingEitherSelectedControlMovesBothAndPreservesSelection() {
        val initial = rotaryTemplate()
        val draft = mutableStateOf(initial)
        compose.setContent {
            MaterialTheme {
                CustomDeviceEditor(
                    template = draft.value, globalMotion = motionOff(), connectedDevices = emptyList(),
                    recentInput = null, accessibilityReady = false, ready = true,
                    onChange = { draft.value = it }, onSave = {}, onCancel = {}, onCapture = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText("多选控件").performClick()
        controlNode("旋钮").performTouchInput { click(center) }
        for (label in listOf("滚轮", "旋钮")) {
            val before = draft.value.controls
            dragControl(label)
            compose.runOnIdle {
                val after = draft.value.controls
                val dx = after[0].x - before[0].x
                val dy = after[0].y - before[0].y
                assertTrue(dx > 0f && dy > 0f)
                assertEquals(dx, after[1].x - before[1].x, .00001f)
                assertEquals(dy, after[1].y - before[1].y, .00001f)
                assertEquals(initial.controls.last(), after.last())
            }
        }
    }

    @Test
    fun rotaryControlsCanBeDraggedRepeatedlyFromTheirUpdatedBounds() {
        val draft = mutableStateOf(rotaryTemplate())
        compose.setContent {
            MaterialTheme {
                CustomDeviceDiagram(
                    template = draft.value,
                    motion = motionOff(),
                    editable = true,
                    modifier = Modifier.width(640.dp),
                    onMove = { draft.value = draft.value.copy(controls = it) },
                )
            }
        }

        for (label in listOf("滚轮", "旋钮", "转盘")) {
            val first = dragControl(label)
            val second = dragControl(label)
            assertEquals("$label second horizontal displacement", first.x, second.x, 2f)
            assertEquals("$label second vertical displacement", first.y, second.y, 2f)
        }
    }

    @Test
    fun draggingAfterCanvasAndControlSizeChangeUsesCurrentGeometry() {
        val draft = mutableStateOf(singleControlTemplate())
        val widthFraction = mutableStateOf(1f)
        compose.setContent {
            MaterialTheme {
                val template = draft.value
                Box(Modifier.widthIn(max = 640.dp).aspectRatio(template.width / template.height)) {
                    CustomDeviceDiagram(
                        template = template,
                        motion = motionOff(),
                        editable = true,
                        modifier = Modifier.fillMaxWidth(widthFraction.value).testTag("diagram"),
                        onMove = { draft.value = draft.value.copy(controls = it) },
                    )
                }
            }
        }

        val diagram = compose.onNodeWithTag("diagram")
        val originalCanvas = diagram.fetchSemanticsNode().boundsInRoot
        val firstDrag = dragControl("旋钮")
        compose.runOnIdle { widthFraction.value = .75f }
        val resizedCanvas = diagram.fetchSemanticsNode().boundsInRoot
        assertEquals(originalCanvas.width * .75f, resizedCanvas.width, 1f)
        assertEquals(originalCanvas.height * .75f, resizedCanvas.height, 1f)
        val resizedDrag = dragControl("旋钮")
        assertEquals("horizontal travel after resize", firstDrag.x, resizedDrag.x, 2f)
        assertEquals("vertical travel after resize", firstDrag.y, resizedDrag.y, 2f)

        // Resize the control independently so the canvas stays the same for this gesture.
        compose.runOnIdle {
            draft.updateControl("knob") { it.copy(width = .24f, height = .22f) }
        }
        val resizedBounds = controlNode("旋钮").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(resizedCanvas.width * .24f, resizedBounds.width, 1f)
        assertEquals(resizedCanvas.height * .22f, resizedBounds.height, 1f)
        diagram.performTouchInput {
            down(resizedBounds.center - resizedCanvas.topLeft)
            moveTo(bottomRight, delayMillis = 100L)
            up()
        }
        compose.runOnIdle {
            val knob = draft.value.controls.single()
            assertEquals(1f - knob.width, knob.x, .001f)
            assertEquals(1f - knob.height, knob.y, .001f)
        }
    }

    @Test
    fun photoGesturesAndOpacityLeaveControlsInPlace() {
        val original = rotaryTemplate().copy(backgroundAsset = "content://test/photo")
        val draft = mutableStateOf(original)
        compose.setContent {
            MaterialTheme {
                CustomDeviceEditor(
                    template = draft.value, globalMotion = motionOff(), connectedDevices = emptyList(),
                    recentInput = null, accessibilityReady = false, ready = true,
                    onChange = { draft.value = it }, onSave = {}, onCancel = {}, onCapture = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText("编辑底图").performClick()
        compose.onNodeWithTag("photoGestures").performTouchInput {
            down(0, center - Offset(80f, 0f))
            down(1, center + Offset(80f, 0f))
            moveBy(0, Offset(-50f, 40f))
            moveBy(1, Offset(50f, 40f))
            up(0)
            up(1)
        }
        compose.onNodeWithContentDescription("照片不透明度").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.35f) }
        compose.onNodeWithText("完成调整").performClick()
        compose.runOnIdle {
            assertTrue(draft.value.photoLayout.scale > 1.2f)
            assertTrue(draft.value.photoLayout.offsetY > 0f)
            assertEquals(.35f, draft.value.photoLayout.opacity, .001f)
            assertEquals(original.controls, draft.value.controls)
        }
        compose.onNodeWithText("编辑底图").performClick()
        compose.onNodeWithText("恢复默认").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(original, draft.value) }
    }

    @Test
    fun editorCopiesTheSelectedControlAndLinksItsSizeUntilUnlocked() {
        val original = rotaryTemplate().controls.last().copy(
            label = "转盘 1", x = .08f, y = .1f, rotation = 15f,
            press = InputControl.Key(30), positive = InputControl.Key(31), negative = InputControl.Key(32),
        )
        val draft = mutableStateOf(rotaryTemplate().copy(controls = listOf(original)))
        var saved: CustomDeviceTemplate? = null
        compose.setContent {
            MaterialTheme {
                CustomDeviceEditor(
                    template = draft.value, globalMotion = motionOff(), connectedDevices = emptyList(),
                    recentInput = null, accessibilityReady = false, ready = true,
                    onChange = { draft.value = it }, onSave = { saved = it }, onCancel = {}, onCapture = { _, _ -> },
                )
            }
        }
        repeat(2) { compose.onNodeWithText("复制控件").performClick() }
        compose.runOnIdle {
            val controls = draft.value.controls
            assertEquals(original, controls.first())
            assertEquals(3, controls.map { it.id }.distinct().size)
            assertEquals(listOf("转盘 1", "转盘 2", "转盘 3"), controls.map { it.label })
            for ((previous, copy) in controls.zipWithNext()) {
                assertTrue(copy.x > previous.x + previous.width)
                assertEquals(original.copy(id = copy.id, label = copy.label, x = copy.x,
                    press = null, positive = null, negative = null), copy)
            }
        }
        compose.onNodeWithContentDescription("控件宽度").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.1f) }
        compose.runOnIdle {
            val resized = draft.value.controls.last()
            assertEquals(.1f, ControlGeometry(resized, draft.value.aspectRatio).width, .0001f)
            assertEquals(1.6f, resized.height / resized.width, .0001f)
            assertEquals(original.height, draft.value.controls[1].height, .0001f)
        }
        compose.onNodeWithText("等比缩放").performScrollTo().performClick()
        compose.onNodeWithContentDescription("控件高度").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(.22f) }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            val copy = requireNotNull(saved).controls.last()
            assertEquals(15f, copy.rotation, 0f)
            assertEquals(.22f, ControlGeometry(copy, draft.value.aspectRatio).height, .0001f)
        }
    }

    @Test
    fun draggingNearAKeyShowsTheGuideAndSlowTravelBreaksFree() {
        val a = CustomDeviceControl("a", CustomControlKind.KEY, "A", .1f, .2f, .2f, .2f)
        val b = a.copy(id = "b", label = "B", x = .36f, y = .205f)
        val draft = mutableStateOf(rotaryTemplate().copy(controls = listOf(a, b)))
        compose.setContent {
            MaterialTheme {
                CustomDeviceDiagram(
                    template = draft.value, motion = motionOff(), editable = true, snapEnabled = true,
                    modifier = Modifier.width(600.dp),
                    onMove = { draft.value = draft.value.copy(controls = it) },
                )
            }
        }
        val board = compose.onNodeWithTag("customKeyboard")
        val point = controlNode("B").fetchSemanticsNode().boundsInRoot.center - board.fetchSemanticsNode().boundsInRoot.topLeft
        val dp = with(compose.density) { 1.dp.toPx() }
        board.performTouchInput {
            down(point)
            moveBy(Offset(-24 * dp, 0f), delayMillis = 100L)
        }
        compose.onNodeWithTag("customSnapGuides").assertIsDisplayed()
        compose.runOnIdle { assertEquals(a.y, draft.value.controls.last().y, .0001f) }
        board.performTouchInput {
            repeat(10) { moveBy(Offset(0f, dp), delayMillis = 20L) }
            up()
        }
        compose.onNodeWithTag("customSnapGuides").assertDoesNotExist()
        compose.runOnIdle { assertTrue(draft.value.controls.last().y > b.y + .015f) }
    }

    @Test
    fun editorBindsHidChecksAccessRejectsDuplicatesAndCanUnbindAfterDisconnect() {
        val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
        val devices = mutableStateOf(listOf(UiDevice(device)))
        val accessibility = mutableStateOf(false)
        val key = CustomDeviceControl("a", CustomControlKind.KEY, "A", .1f, .2f, .15f, .2f)
        val otherKey = key.copy(id = "b", label = "B", x = .4f, press = InputControl.Key(30))
        val draft = mutableStateOf(CustomDeviceTemplate("pad-layout", "测试模板", controls = listOf(key, otherKey)))
        var nextKey = InputControl.Key(30)
        compose.setContent {
            MaterialTheme {
                CustomDeviceEditor(
                    template = draft.value,
                    globalMotion = motionOff(),
                    connectedDevices = devices.value,
                    recentInput = null,
                    accessibilityReady = accessibility.value,
                    ready = true,
                    onChange = { draft.value = it },
                    onSave = {},
                    onCancel = {},
                    onCapture = { id, complete ->
                        assertEquals(device.id, id)
                        complete(nextKey)
                    },
                )
            }
        }
        compose.onNodeWithText("绑定设备").performScrollTo().performClick()
        compose.onNodeWithText(device.name).performClick()
        compose.onNodeWithText("开启无障碍服务后可录入实体信号").assertIsDisplayed()
        val capture = compose.onNodeWithText("录入")
        capture.performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { accessibility.value = true }
        capture.performScrollTo().performClick()
        compose.onNodeWithText("自定义设备控件的 HID 信号重复").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(null, draft.value.controls.first().press)
            nextKey = InputControl.Key(29)
        }
        capture.performScrollTo().performClick()
        compose.runOnIdle { assertEquals(nextKey, draft.value.controls.first().press) }
        compose.onNodeWithText("清除").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(null, draft.value.controls.first().press)
            devices.value = emptyList()
        }
        capture.assertIsNotEnabled()
        compose.onNodeWithText("设备未连接").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("解绑").performClick()
        compose.runOnIdle { assertTrue(draft.value.boundDeviceIds.isEmpty()) }
    }

    @Test
    fun workspaceOpensOfflineTemplateAndShowsItsDialAfterBinding() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previous = prefs.getString("recent_device", null)
        val scope = MainScope()
        val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
        val backend = CalibrationHost(device)
        val template = CustomDeviceTemplate("pad-layout", "测试模板", controls = listOf(
            CustomDeviceControl("a", CustomControlKind.KEY, "A", .1f, .2f, .15f, .2f),
        ))
        backend.state.value = backend.state.value.copy(
            config = backend.state.value.config.saveCustomDevice(template, emptyList()),
            devicesLoaded = true,
        )
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            prefs.edit().putString("recent_device", encodeRecentDevice(device)).apply()
            compose.setContent { MapperApp(host, tourBoxLaunchRequest = 0) }
            compose.onNodeWithText(device.name).performClick()
            compose.onNodeWithText("测试模板 · 离线模板").performClick()
            val keyboard = compose.onNodeWithTag("customKeyboard")
            fun checkRatio(expected: Float) {
                val bounds = keyboard.fetchSemanticsNode().boundsInRoot
                assertEquals(expected, bounds.width / bounds.height, .015f)
            }
            compose.onNodeWithText("1:2").performClick()
            checkRatio(.5f)
            compose.onNodeWithText("恢复默认").performClick()
            checkRatio(template.width / template.height)
            compose.onNodeWithContentDescription("键盘宽高比").performSemanticsAction(SemanticsActions.SetProgress) {
                it(2.35f)
            }
            checkRatio(2.35f)
            compose.onNodeWithText("4:1").performClick()
            checkRatio(4f)
            compose.onNodeWithText("添加控件").performClick()
            compose.onNodeWithText("转盘").performClick()
            compose.onNodeWithText("逆时针").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("绑定设备").performScrollTo().performClick()
            compose.onNodeWithText(device.name).performClick()
            compose.onNodeWithText("保存").performClick()
            compose.onNodeWithText(template.name).assertIsDisplayed()
            checkRatio(4f)
            val dial = compose.onNodeWithContentDescription("转盘 1 顺时针").assertIsDisplayed().fetchSemanticsNode()
            assertEquals(dial.size.height.toFloat(), dial.boundsInRoot.height, 1f)
            compose.runOnIdle {
                val saved = backend.state.value.config.customDevices.single()
                assertEquals(template.controls.first(), saved.controls.first())
                assertEquals(4f, saved.width / saved.height, .001f)
                val added = saved.controls.last()
                assertEquals(added.width * saved.width, added.height * saved.height, .001f)
                assertEquals(listOf(device.id), saved.boundDeviceIds)
                assertEquals(CustomControlKind.DIAL, saved.controls.last().kind)
            }
        } finally {
            prefs.edit().putString("recent_device", previous).apply()
            scope.cancel()
        }
    }

    @Test
    fun workspaceSavesClockwiseShortcutForCustomDevice() {
        checkClockwiseShortcut(singleControlTemplate().controls.single())
    }

    @Test
    fun workspaceSavesClockwiseShortcutForCustomDial() {
        checkClockwiseShortcut(rotaryTemplate().controls.single { it.kind == CustomControlKind.DIAL })
    }

    private fun checkClockwiseShortcut(control: CustomDeviceControl) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("mapper_workspace", 0)
        val previous = prefs.getString("recent_device", null)
        val scope = MainScope()
        val device = DeviceIdentity("pad", "测试键盘", Transport.HID)
        val clockwise = axisKey(7, true)
        val template = singleControlTemplate().copy(
            boundDeviceIds = listOf(device.id),
            controls = listOf(control.copy(positive = clockwise, negative = axisKey(7, false))),
        )
        val backend = CalibrationHost(device)
        backend.state.value = backend.state.value.copy(
            config = backend.state.value.config.saveCustomDevice(template, listOf(device)),
            devicesLoaded = true,
            accessibility = AccessibilityStatus.CONNECTED,
        )
        val host = object : UiHost by backend {
            override val updates = AppUpdateController(context, scope)
        }
        try {
            prefs.edit().putString("recent_device", encodeRecentDevice(device)).apply()
            compose.setContent { MapperApp(host, tourBoxLaunchRequest = 0) }
            compose.onNodeWithContentDescription("${control.label} 顺时针").performScrollTo().performClick()
            compose.onNodeWithText("新建映射").assertIsDisplayed()
            compose.onNodeWithText("选择按键").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Ctrl").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Z").performScrollTo().performClick()
            compose.onNodeWithText("应用").performClick()
            compose.onNodeWithText("保存映射").performClick()
            compose.runOnIdle {
                val rule = backend.state.value.config.activeProfile.rules.single()
                assertEquals(device.id, rule.deviceId)
                assertEquals(clockwise, rule.trigger.control)
                assertEquals(listOf(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z), (rule.action as OutputAction.KeyStroke).keys)
            }
        } finally {
            prefs.edit().putString("recent_device", previous).apply()
            scope.cancel()
        }
    }

    private fun controlNode(label: String): SemanticsNodeInteraction =
        compose.onNodeWithContentDescription(label, useUnmergedTree = true)

    private fun dragControl(label: String): Offset {
        val node = controlNode(label).assertIsDisplayed()
        val before = node.fetchSemanticsNode().boundsInRoot
        val step = with(compose.density) { Offset(7.dp.toPx(), 5.dp.toPx()) }
        node.performTouchInput {
            down(center)
            repeat(4) {
                moveBy(step, delayMillis = 60L)
            }
            up()
        }
        val displacement = node.fetchSemanticsNode().boundsInRoot.topLeft - before.topLeft
        assertTrue("$label should move right", displacement.x > 0f)
        assertTrue("$label should move down", displacement.y > 0f)
        return displacement
    }

    private fun rotaryTemplate() = CustomDeviceTemplate(
        id = "test-device",
        name = "测试设备",
        controls = listOf(
            CustomDeviceControl(
                id = "wheel",
                kind = CustomControlKind.WHEEL,
                label = "滚轮",
                x = .12f,
                y = .18f,
                width = .22f,
                height = .22f,
            ),
            CustomDeviceControl(
                id = "knob",
                kind = CustomControlKind.KNOB,
                label = "旋钮",
                x = .58f,
                y = .18f,
                width = .22f,
                height = .22f,
            ),
            CustomDeviceControl(
                id = "dial",
                kind = CustomControlKind.DIAL,
                label = "转盘",
                x = .35f,
                y = .49f,
                width = .2f,
                height = .32f,
            ),
        ),
    )

    private fun singleControlTemplate() = CustomDeviceTemplate(
        id = "test-device",
        name = "测试设备",
        controls = listOf(
            CustomDeviceControl(
                id = "knob",
                kind = CustomControlKind.KNOB,
                label = "旋钮",
                x = .12f,
                y = .18f,
                width = .14f,
                height = .14f,
            ),
        ),
    )

    private fun motionOff() = CustomDeviceMotion(
        enabled = false,
        preset = CustomDeviceMotionPreset.OFF,
    )

    private fun MutableState<CustomDeviceTemplate>.updateControl(
        id: String,
        transform: (CustomDeviceControl) -> CustomDeviceControl,
    ) {
        value = value.copy(controls = value.controls.map { control ->
            if (control.id == id) transform(control) else control
        })
    }
}
