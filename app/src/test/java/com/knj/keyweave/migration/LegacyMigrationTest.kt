package com.knj.keyweave.migration

import com.google.gson.JsonParser
import com.knj.keyweave.model.ConfigValidation
import com.knj.keyweave.model.InputControl
import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MacroStep
import com.knj.keyweave.model.OutputAction
import com.knj.keyweave.model.SendMode
import com.knj.keyweave.model.Transport
import com.knj.keyweave.model.TriggerGesture
import com.knj.keyweave.tourbox.TourBoxDeviceIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyMigrationTest {
    @Test
    fun schema30ResolvesLegacySingleKeyAndScoping() {
        val undo = binding("undo-key", """"keyCode":131,"scanCode":59,"target":{"type":"undo"}""")
        val preview = preview(30, listOf(undo), """"undoAction":{"action":$ctrlZ}""")
        val profile = preview.config.activeProfile

        assertEquals(1, preview.converted)
        assertEquals(0, preview.pending)
        assertEquals("hid-descriptor", profile.devices.single().id)
        assertEquals(Transport.HID, profile.devices.single().transport)
        assertEquals(
            setOf("jp.co.celsys.clipstudiopaint.galaxystore", "jp.co.celsys.clipstudiopaint.googleplay"),
            profile.rules.map { it.packageName }.toSet(),
        )
        profile.rules.forEach { rule ->
            assertEquals(InputControl.Key(131, 59), rule.trigger.control)
            assertEquals(OutputAction.KeyStroke(listOf(113, 54)), rule.action)
        }
        val global = preview.asGlobal().activeProfile.rules.single()
        assertNull(global.packageName)
        assertEquals(profile.rules.first().action, global.action)
    }

    @Test
    fun activeAndSavedProfilesRetainBindingStateAndPendingOptions() {
        val row = binding("direct", """${key(30)},"action":$ctrlZ,"enabled":false""")
        val other = binding("saved", """${key(31)},"action":$ctrlZ""")
        val preview = preview(
            50, listOf(row),
            """"hardwareKeyboardProfiles":{
                "activeId":"active","activeName":"正在使用",
                "inactive":[{"id":"saved","name":"键盘旧方案","keyboard":{"enabled":false,"bindings":[$other]}}]
            }""",
            """"enabled":false,"menuNavigationEnabled":true,"doubleClickIntervalMillis":350,
                "deviceLayouts":[{"device":$hid,"layoutId":"custom","diagram":{"name":"layout"}}]""",
        )
        assertTrue(preview.config.paused)
        assertEquals("active", preview.config.activeProfileId)
        assertEquals(listOf("正在使用", "键盘旧方案"), preview.config.profiles.map { it.name })
        assertEquals(2, preview.converted)
        assertEquals(3, preview.pending)
        assertTrue(preview.notices.single().contains("键盘旧方案"))
        assertTrue(preview.config.activeProfile.rules.none { it.enabled })
        val savedRule = preview.asGlobal().profiles[1].rules.single()
        assertTrue(savedRule.enabled)
        assertEquals(KeyMode.HOLD, (savedRule.action as OutputAction.KeyStroke).mode)
        assertTrue(preview.config.activeProfile.pending.any { it.rawJson.contains("\"layoutId\":\"custom\"") })
    }

    @Test
    fun resolvesExactCommandsAndPreservesRepeatTiming() {
        val command = """{"type":"command","mainControlId":"hand","categoryId":"tools","commandId":"zoom"}"""
        val preview = preview(
            32,
            listOf(
                binding("repeat", """${key(20)},"target":$command,"triggerMode":"REPEAT",
                    "holdDelayMillis":550,"repeatIntervalMillis":75"""),
                binding("center", """${key(21)},"target":{"type":"centerShortcut","id":"center"}"""),
            ),
            """"mainControls":[{"id":"hand","categories":[{"id":"tools","commands":[{"id":"zoom","action":$ctrlZ}]}]}],
                "centerShortcuts":[{"id":"center","action":{"keyCodes":[42]}}]""",
        )
        val rules = preview.asGlobal().activeProfile.rules
        assertEquals(2, preview.converted)
        assertEquals(OutputAction.KeyStroke(listOf(113, 54), KeyMode.REPEAT, 550, 75), rules[0].action)
        assertEquals(OutputAction.KeyStroke(listOf(42)), rules[1].action)
    }

    @Test
    fun supportedMacrosKeepEveryStepAndRepeatAndMixedMacrosStayWhole() {
        val keyStep = """{"type":"keyboard","keyCodes":[113,54],"holdMillis":8}"""
        val mixed = binding("mixed", """${key(22)},"action":{"type":"macro","steps":[
            $keyStep,{"type":"screenTap","xPx":12,"yPx":34},$keyStep]}""")
        val good = binding("keyboard-only", """${key(23)},"action":{"type":"macro","repeatCount":2,"steps":[
            $keyStep,{"type":"delay","millis":250}]}""")
        val preview = preview(50, listOf(mixed, good))
        val steps = listOf(MacroStep.Keys(listOf(113, 54)), MacroStep.Wait(250))
        assertEquals(OutputAction.Macro(steps + steps), preview.asGlobal().activeProfile.rules.single().action)
        assertEquals(1, preview.converted)
        assertEquals(1, preview.pending)
        val pending = preview.config.activeProfile.pending.single()
        assertEquals(JsonParser.parseString(mixed), JsonParser.parseString(pending.rawJson))
        assertTrue(pending.reason.contains("第 2 步"))
        assertTrue(pending.reason.contains("screenTap"))
    }

    @Test
    fun resolvesKeyboardBackedToolAndBrushWhenReleaseDoesNotRestoreTools() {
        val setting = binding("setting", """${key(24)},"target":{"type":"paintWorldPro","id":"settings.zoom"}""")
        val brush = binding("brush", """${key(25)},"restoreToolOnRelease":false,
            "target":{"type":"brush","profileId":"target.default","brushId":"pencil"}""")
        val restore = binding("restoring-brush", """${key(26)},
            "target":{"type":"brush","profileId":"target.default","brushId":"pencil"}""")
        val preview = preview(48, listOf(setting, brush, restore),
            """"paintWorldPro":{"settingsMenu":{"canvasSlots":[{"id":"settings.zoom","action":$ctrlZ}]}},
                "targetSoftwareProfiles":[{"id":"target.default","brushLibrary":{
                    "groups":[{"id":"drawing"}],"brushes":[{"id":"pencil","groupId":"drawing","shortcut":{"keyCodes":[30]}}]}}]""",
        )
        assertEquals(2, preview.converted)
        assertEquals(1, preview.pending)
        assertEquals(listOf(OutputAction.KeyStroke(listOf(113, 54)), OutputAction.KeyStroke(listOf(30))),
            preview.asGlobal().activeProfile.rules.map { it.action })
        assertTrue(preview.config.activeProfile.pending.single().reason.contains("松键恢复"))
    }

    @Test
    fun wheelDirectionAndDetentsUseSavedSliderOnBothTourBoxTransports() {
        val button = binding("tall", """${key(4096)},"action":$ctrlZ""", tourBox)
        val wheel = binding("dial", """"negativeKey":{"keyCode":4111},"positiveKey":{"keyCode":4175},
            "target":"OPACITY","reverseDirection":true,"stepsPerDetent":3""", tourBox)
        val preview = preview(
            50, listOf(button),
            """"opacitySlider":{"enabled":true,"reverseDirection":true,
                "negativeAction":{"keyCodes":[69]},"positiveAction":{"keyCodes":[70]}}""",
            """"wheelBindings":[$wheel]""",
        )
        val global = preview.asGlobal().activeProfile
        assertEquals(2, preview.converted)
        assertEquals(0, preview.pending)
        assertEquals(setOf(TourBoxDeviceIdentity.USB_ID, TourBoxDeviceIdentity.BLE_ID), global.devices.map { it.id }.toSet())
        assertEquals(setOf(Transport.TOURBOX_USB, Transport.TOURBOX_BLE), global.devices.map { it.transport }.toSet())
        assertEquals(6, global.rules.size)
        for (device in global.devices) {
            val rules = global.rules.filter { it.deviceId == device.id }.associateBy { it.trigger.control }
            assertEquals(KeyMode.HOLD, (rules.getValue(InputControl.TourBox(0)).action as OutputAction.KeyStroke).mode)
            assertEquals(OutputAction.Macro(List(3) { MacroStep.Keys(listOf(70)) }),
                rules.getValue(InputControl.TourBox(0x0F, rotary = true)).action)
            assertEquals(OutputAction.Macro(List(3) { MacroStep.Keys(listOf(69)) }),
                rules.getValue(InputControl.TourBox(0x4F, rotary = true)).action)
        }
    }

    @Test
    fun migratesSingleAndDoubleGesturesAndKeepsAmbiguousCombosPending() {
        val combo = binding("old-combo", """"keys":[{"keyCode":113},{"keyCode":36}],"action":$ctrlZ""")
        val single = binding("single", """${key(21)},"action":$ctrlZ""")
        val double = binding("double", "${key(21)},\"action\":$ctrlZ,\"triggerMode\":\"DOUBLE\"")
        val ab = binding("ab", """${key(50)},"action":$ctrlZ,"sendMode":"AB","releaseAction":{"action":{"keyCodes":[42]}}""")
        val preview = preview(48, listOf(combo, single, double, ab),
            keyboard = """"doubleClickIntervalMillis":350""")
        assertEquals(3, preview.converted)
        assertEquals(1, preview.pending)
        assertEquals(350L, preview.config.gestureSettings.doubleClickIntervalMs)
        val rules = preview.asGlobal().activeProfile.rules
        val pair = rules.single { it.sendMode == SendMode.AB }
        assertEquals(OutputAction.KeyStroke(listOf(113, 54)), pair.action)
        assertEquals(listOf(OutputAction.KeyStroke(listOf(42))), pair.extraActions)
        val migrated = rules.filter { it.sendMode == SendMode.STANDARD }
        assertEquals(setOf(TriggerGesture.PRESS, TriggerGesture.DOUBLE), migrated.map { it.trigger.gesture }.toSet())
        assertEquals(KeyMode.HOLD, (migrated.single { it.trigger.gesture == TriggerGesture.PRESS }.action as OutputAction.KeyStroke).mode)
        assertEquals(KeyMode.TAP, (migrated.single { it.trigger.gesture == TriggerGesture.DOUBLE }.action as OutputAction.KeyStroke).mode)
        assertEquals(listOf(combo).map(JsonParser::parseString),
            preview.config.activeProfile.pending.map { JsonParser.parseString(it.rawJson) })
        assertTrue(preview.config.activeProfile.pending[0].reason.contains("顺序"))
    }

    @Test
    fun releaseAndAbResolveTargetsAndTapOnBothTourBoxTransports() {
        val release = binding("release", """${key(30)},"sendMode":"RELEASE","action":$ctrlZ""")
        val double = binding("double", """${key(30)},"triggerMode":"DOUBLE","sendMode":"RELEASE","target":{"type":"undo"}""")
        val ab = binding("ab", """${key(4096)},"sendMode":"AB","action":$ctrlZ,"releaseAction":{"target":{"type":"undo"}}""", tourBox)
        val result = preview(51, listOf(release, double, ab), """"undoAction":{"action":{"keyCodes":[42]}}""")
        assertEquals(3, result.converted)
        assertEquals(0, result.pending)
        val rules = result.asGlobal().activeProfile.rules
        val releases = rules.filter { it.sendMode == SendMode.RELEASE }
        assertEquals(listOf(TriggerGesture.PRESS, TriggerGesture.DOUBLE), releases.map { it.trigger.gesture })
        assertEquals(listOf(OutputAction.KeyStroke(listOf(113, 54)), OutputAction.KeyStroke(listOf(42))), releases.map { it.action })
        assertTrue(releases.all { it.extraActions.isEmpty() })
        val pairs = rules.filter { it.sendMode == SendMode.AB }
        assertEquals(2, pairs.size)
        assertTrue(pairs.all { it.action == releases.first().action && it.extraActions == listOf(releases.last().action) })
    }

    @Test
    fun rotationKeepsSourceOrderAcrossInterleavedRowsAndCountsSourceBindings() {
        val fields = """${key(30)},"rotateOptions":true,"triggerMode":"DOUBLE""""
        val rows = listOf(
            binding("first", """$fields,"action":$ctrlZ"""),
            binding("other", """${key(30)},"action":$ctrlZ"""),
            binding("second", """$fields,"target":{"type":"undo"}"""),
            binding("third", """$fields,"action":{"keyCodes":[43]}"""),
        )
        val result = preview(51, rows, """"undoAction":{"action":{"keyCodes":[42]}}""")
        assertEquals(4, result.converted)
        assertEquals(0, result.pending)
        val rules = result.asGlobal().activeProfile.rules
        assertEquals(2, rules.size)
        val rotation = rules.single { it.sendMode == SendMode.ROTATION }
        assertEquals(TriggerGesture.DOUBLE, rotation.trigger.gesture)
        assertEquals(OutputAction.KeyStroke(listOf(113, 54)), rotation.action)
        assertEquals(listOf(OutputAction.KeyStroke(listOf(42)), OutputAction.KeyStroke(listOf(43))), rotation.extraActions)
    }

    @Test
    fun incompleteOrInvalidCyclesRetainEveryOriginalRow() {
        val rows = listOf(
            binding("alone", """${key(30)},"rotateOptions":true,"action":$ctrlZ"""),
            binding("good", """${key(31)},"rotateOptions":true,"action":$ctrlZ"""),
            binding("bad", """${key(31)},"rotateOptions":true,"action":{"type":"quickAccess"}"""),
            binding("mixed", """${key(32)},"rotateOptions":true,"action":$ctrlZ"""),
            binding("ordinary", """${key(32)},"action":$ctrlZ"""),
        )
        val result = preview(51, rows)
        assertEquals(0, result.converted)
        val pending = result.config.activeProfile.pending
        assertEquals(rows.map(JsonParser::parseString), pending.map { JsonParser.parseString(it.rawJson) })
        assertTrue(pending.first().reason.contains("至少"))
        assertTrue(pending[1].reason.contains("第 2 项"))
    }

    @Test
    fun abReservesOnlySingleUnsharedPhysicalKeysIncludingLearnedChords() {
        val fields = """"sendMode":"AB","action":$ctrlZ,"releaseAction":{"action":$ctrlZ}"""
        val chord = """"keys":[{"keyCode":114},{"keyCode":36}]"""
        val rows = listOf(
            binding("shared", """${key(30)},$fields"""),
            binding("double", """${key(30)},"triggerMode":"DOUBLE","action":$ctrlZ"""),
            binding("modifier", """${key(113)},$fields"""),
            binding("combo", """$chord,$fields"""),
            binding("learned", """${key(31)},$fields"""),
            binding("rotary", """${key(4111)},$fields""", tourBox),
            binding("abDouble", """${key(32)},$fields,"triggerMode":"DOUBLE""""),
        )
        val layout = """{"device":$hid,"mappings":[{"controlIds":["a","b"],${key(31)}}]}"""
        val result = preview(51, rows, keyboard = """"deviceLayouts":[$layout]""")
        assertEquals(1, result.converted)
        assertEquals(TriggerGesture.DOUBLE, result.asGlobal().activeProfile.rules.single().trigger.gesture)
        assertEquals(7, result.pending)
    }

    @Test
    fun releaseAndBothAbSlotsSupportMacrosAndMenus() {
        val macro = """{"type":"macro","steps":[{"type":"keyboard","keyCodes":[42]}]}"""
        val menu = """"target":{"type":"customMenu","menuId":"tools"}"""
        val rows = listOf(
            binding("open", """${key(30)},"sendMode":"RELEASE",$menu"""),
            binding("run", """${key(31)},"sendMode":"RELEASE","action":$macro"""),
            binding("openRun", """${key(32)},"sendMode":"AB",$menu,"releaseAction":{"action":$macro}"""),
            binding("runOpen", """${key(33)},"sendMode":"AB","action":$macro,"releaseAction":{$menu}"""),
        )
        val result = preview(51, rows, """"customMenus":[{"id":"tools","name":"工具","items":[]}]""")
        assertEquals(4, result.converted)
        assertEquals(0, result.pending)
        val rules = result.asGlobal().activeProfile.rules
        val open = OutputAction.OpenMenu("tools")
        val run = OutputAction.Macro(listOf(MacroStep.Keys(listOf(42))))
        assertEquals(listOf(SendMode.RELEASE, SendMode.RELEASE, SendMode.AB, SendMode.AB), rules.map { it.sendMode })
        assertEquals(listOf(open, run, open, run), rules.map { it.action })
        assertEquals(listOf(run), rules[2].extraActions)
        assertEquals(listOf(open), rules[3].extraActions)
    }

    @Test
    fun incompatibleSendModesRetainWholeBindings() {
        val rows = listOf(
            binding("missing", """${key(30)},"sendMode":"AB","action":$ctrlZ"""),
            binding("badB", """${key(31)},"sendMode":"AB","action":$ctrlZ,"releaseAction":{"action":{"type":"quickAccess"}}"""),
            binding("hold", """${key(32)},"sendMode":"RELEASE","triggerMode":"LONG_PRESS","action":$ctrlZ"""),
            binding("missingMenu", """${key(33)},"sendMode":"RELEASE","target":{"type":"customMenu","menuId":"missing"}"""),
            binding("pass", """${key(34)},"sendMode":"RELEASE","action":{"type":"passthrough"}"""),
            binding("unknown", """${key(35)},"sendMode":"OTHER","action":$ctrlZ"""),
        )
        val result = preview(51, rows)
        assertEquals(0, result.converted)
        assertEquals(rows.map(JsonParser::parseString), result.config.activeProfile.pending.map { JsonParser.parseString(it.rawJson) })
    }

    @Test
    fun invalidOrCompanionTargetsAndBrokenWheelsKeepEntireRecords() {
        val screenTap = """{"type":"command","categoryId":"compact","commandId":"spot"}"""
        val taps = binding("tap", """${key(34)},"target":$screenTap""")
        val undo = binding("multi", """${key(35)},"target":{"type":"undo"}""")
        val wheel = binding("wheel", """"negativeKey":{"keyCode":40},"positiveKey":{"keyCode":41}""")
        val preview = preview(
            48, listOf(taps, "17", undo),
            """"compactOnlyCategories":[{"id":"compact","commands":[{"id":"spot","screenTapAction":{"xPx":29}}]}],
                "undoAction":{"action":{"type":"multiChannel","keyboardFallback":$ctrlZ,
                    "quickAccess":{"type":"quickAccess","commandName":"undo"}}},
                "slider":{"positiveAction":$ctrlZ}""",
            """"wheelBindings":[$wheel]""",
        )
        assertEquals(0, preview.converted)
        assertEquals(4, preview.pending)
        val pending = preview.config.activeProfile.pending
        assertTrue(pending[0].reason.contains("整屏取点"))
        assertEquals("17", pending[1].rawJson)
        assertTrue(pending[2].reason.contains("Companion"))
        assertEquals(JsonParser.parseString(wheel), JsonParser.parseString(pending[3].rawJson))
    }

    @Test
    fun normalizedLegacyModifierCoversBothSidesAndKeepsTheEnabledRule() {
        val disabled = binding("disabled", """${key(114)},"action":$ctrlZ,"enabled":false""")
        val enabled = binding("enabled", """${key(113)},"action":$ctrlZ""")
        val preview = preview(48, listOf(disabled, enabled))
        assertEquals(1, preview.converted)
        assertEquals(1, preview.pending)
        val global = preview.asGlobal().activeProfile.rules
        assertFalse(global.any { !it.enabled })
        assertEquals(setOf(InputControl.Key(113), InputControl.Key(114)), global.map { it.trigger.control }.toSet())
    }

    @Test
    fun wheelReservesLaterPinsAndKeepsGroupOffsetsAndMenuTriggers() {
        val open = binding("open", """${key(4096)},"target":{"type":"customMenu","menuId":"tools"}""", tourBox)
        val direct = """{"action":$ctrlZ}"""
        val preview = preview(51, listOf(open), """
            "undoAction":{"action":$ctrlZ},
            "customMenus":[{"id":"tools","name":"工具","layout":"LIST","toolWheel":true,
                "wheelGroupName":"钢笔","items":[
                    {"id":"auto","name":"A","action":$direct},
                    {"id":"pin","name":"B","radialDirection":"UP","enabled":false,"action":{"target":{"type":"undo"}}},
                    {"id":"right","name":"C","toolWheelDirection":"RIGHT","action":$direct}],
                "extraWheelGroups":[
                    {"name":"擦除","items":[{"id":"left","name":"D","toolWheelDirection":"LEFT","action":$direct}]},
                    {"name":"混合","items":[{"id":"end","name":"E","radialDirection":"UPPER_LEFT","action":$direct}]}]}]
        """)
        assertEquals(0, preview.pending)
        assertEquals(1, preview.converted)
        assertTrue(preview.notices.isEmpty())
        val profile = preview.asGlobal().activeProfile
        val menu = profile.menus.single()
        assertTrue(menu.wheel)
        assertEquals(listOf("钢笔", "擦除", "混合"), menu.groups)
        assertEquals(listOf(1, 0, 2, 14, 23), menu.items.map { it.slot })
        assertFalse(menu.items[1].enabled)
        assertTrue(menu.items.all { it.action == OutputAction.KeyStroke(listOf(113, 54)) })
        assertEquals(2, profile.rules.size)
        assertTrue(profile.rules.all {
            it.trigger.control == InputControl.TourBox(0) && it.action == OutputAction.OpenMenu("tools")
        })
    }

    @Test
    fun flattenedMenusKeepUnsupportedRowsOnceAcrossHardwareProfiles() {
        val drag = """{"id":"drag","name":"拖动","mouseDrag":{"button":"c1","wheel":"KNOB"}}"""
        val parameter = """{"id":"size","name":"大小","parameter":"BRUSH_SIZE","action":null}"""
        val nested = """{"id":"nested","name":"嵌套","action":{"target":{"type":"customMenu","menuId":"grid"}}}"""
        val preview = preview(50, emptyList(), """
            "hardwareKeyboardProfiles":{"inactive":[{"id":"other","name":"备用","keyboard":{"bindings":[]}}]},
            "customMenus":[
                {"id":"grid","name":"网格","layout":"GRID","enabled":false,"dismissOnExecute":false,
                 "items":[$drag,$parameter,$nested]},
                {"id":"six","name":"滑选","layout":"LIST","radial":true,"items":[
                    {"id":"key","name":"快捷键","radialDirection":"DOWN","action":{"action":$ctrlZ}}]}]
        """)
        assertEquals(3, preview.pending)
        assertEquals(listOf(drag, parameter, nested).map(JsonParser::parseString),
            preview.config.profiles.flatMap { it.pending }.map { JsonParser.parseString(it.rawJson) })
        assertEquals(2, preview.notices.size)
        assertTrue(preview.notices.first().contains("双列网格"))
        assertTrue(preview.notices.last().contains("六向滑选"))
        preview.config.profiles.forEach { profile ->
            val grid = profile.menus.first()
            assertFalse(grid.enabled)
            assertTrue(grid.keepOpen)
            assertTrue(grid.items.all { it.action == null })
            val item = profile.menus.last().items.single()
            assertNull(item.slot)
            assertEquals(OutputAction.KeyStroke(listOf(113, 54)), item.action)
        }
    }

    @Test
    fun brokenMenuRetainsWholeSourceWithoutPartialIssuesOrDanglingRules() {
        val bad = """{"id":"bad","name":"冲突","toolWheel":true,"items":[{"id":"empty","name":"空"}],
            "extraWheelGroups":[{"name":"重复","items":[
            {"id":"a","radialDirection":"UP"},{"id":"b","radialDirection":"UP"}]}]}"""
        val open = binding("missing", """${key(30)},"target":{"type":"customMenu","menuId":"bad"}""")
        val preview = preview(51, listOf(open), """"customMenus":[$bad,{"id":"ok","name":"正常","toolWheel":true}]""")
        assertEquals(0, preview.converted)
        assertEquals(2, preview.pending)
        assertEquals(listOf("画笔", "橡皮", "涂抹"), preview.config.activeProfile.menus.single().groups)
        assertEquals(setOf(open, bad).map(JsonParser::parseString).toSet(),
            preview.config.activeProfile.pending.map { JsonParser.parseString(it.rawJson) }.toSet())
        assertEquals(1, preview(51, emptyList(), """"customMenus":{}""").pending)
    }

    @Test
    fun schema51LongPressUsesGlobalThresholdAndRejectsRotaryHolds() {
        val press = binding("press", """${key(31)},"action":$ctrlZ""")
        val long = binding("long", """${key(31)},"triggerMode":"LONG_PRESS","action":$ctrlZ""")
        val rotary = binding("rotary", """${key(4164)},"triggerMode":"LONG_PRESS","action":$ctrlZ""", tourBox)
        val preview = preview(51, listOf(press, long, rotary), keyboard = """"longPressThresholdMillis":650""")
        assertEquals(650L, preview.config.gestureSettings.longPressThresholdMs)
        assertEquals(2, preview.converted)
        assertEquals(JsonParser.parseString(rotary), JsonParser.parseString(preview.config.activeProfile.pending.single().rawJson))
        val rules = preview.asGlobal().activeProfile.rules
        assertEquals(listOf(TriggerGesture.PRESS, TriggerGesture.LONG_PRESS), rules.map { it.trigger.gesture })
        assertEquals(listOf(KeyMode.HOLD, KeyMode.TAP), rules.map { (it.action as OutputAction.KeyStroke).mode })
    }

    @Test
    fun allSchemaNumbersAndLegacyVersionAliasAreAccepted() {
        for (version in 30..51) {
            val input = if (version == 30) """"keyCode":31""" else key(31)
            val row = binding("undo", """$input,"target":{"type":"undo"}""")
            val result = preview(version, listOf(row), """"undoAction":{"action":$ctrlZ}""")
            assertEquals(0, result.pending)
            assertEquals(1, result.converted)
        }
        assertEquals(0, LegacyMigration.preview("""{"version":30}""").converted)
        for (bad in listOf("null", "[]", "{}", "{oops}", """{"schemaVersion":29}""", """{"schemaVersion":52}""")) {
            assertThrows(IllegalArgumentException::class.java) { LegacyMigration.preview(bad) }
        }
    }

    private fun preview(version: Int, rows: List<String>, root: String = "", keyboard: String = ""): LegacyPreview {
        val extraRoot = if (root.isEmpty()) "" else ",$root"
        val extraKeyboard = if (keyboard.isEmpty()) "" else ",$keyboard"
        val json = """{"schemaVersion":$version,"hardwareKeyboard":{"bindings":[${rows.joinToString()}]$extraKeyboard}$extraRoot}"""
        return LegacyMigration.preview(json).also {
            ConfigValidation.validate(it.config)
            ConfigValidation.validate(it.asGlobal())
        }
    }

    private fun binding(id: String, fields: String, device: String = hid) =
        """{"id":"$id","device":$device,$fields}"""

    private fun key(code: Int) = """"keys":[{"keyCode":$code,"scanCode":0}]"""

    private val hid = """{"descriptor":"hid-descriptor","vendorId":10,"productId":20,"name":"Micro"}"""
    private val tourBox = """{"descriptor":"cspdeck:tourbox-elite:ble","vendorId":0,"productId":0,"name":"TourBox"}"""
    private val ctrlZ = """{"type":"shortcut","keyCodes":[113,54],"holdMillis":8}"""
}
