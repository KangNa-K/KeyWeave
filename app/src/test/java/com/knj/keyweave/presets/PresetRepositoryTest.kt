package com.knj.keyweave.presets

import com.knj.keyweave.model.KeyMode
import com.knj.keyweave.model.MappingConfig
import com.knj.keyweave.runtime.requiresPockRefMainWindow
import com.knj.keyweave.runtime.requiresPockRefOverlay
import com.knj.keyweave.tourbox.TourBoxControl
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetRepositoryTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }

    private fun read(path: String): String = assets.resolve(path).readText()

    @Test
    fun loadsApplicationsOfflineWithAssetRelativePaths() {
        val paths = mutableListOf<String>()
        val apps = PresetRepository.load { path ->
            paths.add(path)
            read(path)
        }
        assertEquals("presets/catalog.json", paths.first())
        assertTrue(paths.all { it.startsWith("presets/") && it.endsWith(".json") })
        assertEquals(paths.distinct(), paths)
        assertEquals(listOf("clip_studio_paint", "krita", "pockref"), apps.map { it.id })
        assertEquals(setOf("jp.co.celsys.clipstudiopaint.googleplay", "jp.co.celsys.clipstudiopaint.galaxystore"),
            apps.first().packages.toSet())
        assertEquals(listOf("org.krita"), apps.single { it.id == "krita" }.packages)
        for (app in apps) {
            assertTrue(app.aliases.isNotEmpty())
            val categories = if (app.id == "pockref") {
                listOf("常用", "图板与导出", "选区与编组", "画布操作", "图片处理", "排列与对齐", "设置与帮助")
            } else {
                listOf("常用", "绘画工具", "画笔控制", "画布操作", "图层管理", "选区操作", "窗口与面板")
            }
            assertTrue(app.actions.map { it.category }.containsAll(categories))
            assertTrue(app.hint.contains("Android"))
        }
    }

    @Test
    fun pockrefMatchesAndroidCanvasShortcuts() {
        val app = PresetRepository.load(::read).single { it.id == "pockref" }
        assertEquals(listOf("com.pockref.app"), app.packages)
        assertEquals(41, app.actions.map { it.keys }.distinct().size)
        val minimal = app.actions.single { it.id == "window.toggle_minimal" }
        assertEquals("切换极简模式", minimal.name)
        val stroke = app.stroke(minimal, MappingConfig())
        assertEquals(listOf(61), stroke.keys)
        assertTrue(stroke.requiresPockRefOverlay())
        assertTrue(!requiresPockRefMainWindow(minimal.id))
        assertTrue(!stroke.copy(source = null).requiresPockRefOverlay())
        assertTrue(app.actions.all { it.mode == KeyMode.TAP })
        val keys = app.actions.associate { it.id to it.keys }
        assertEquals(listOf(113, 81), keys["canvas.zoom.in"])
        assertEquals(listOf(113, 57, 59, 31), keys["image.crop"])
        assertEquals(listOf(113, 57, 22), keys["align.width"])
        assertEquals(listOf(113, 57, 21), keys["align.height"])
        assertEquals(listOf(112), keys["edit.delete"])
        assertEquals(listOf(111), keys["selection.deselect"])
    }

    @Test
    fun resolvesAppSpecificKeysAndModifiersInPressOrder() {
        val (csp, krita) = PresetRepository.load(::read).map { app -> app.actions.associateBy { it.id } }
        for (actions in listOf(csp, krita)) {
            assertEquals(listOf(113, 54), actions.getValue("edit.undo").keys)
            assertEquals(listOf(71), actions.getValue("brush.size.decrease").keys)
            assertEquals(listOf(72), actions.getValue("brush.size.increase").keys)
            assertEquals(KeyMode.HOLD, actions.getValue("canvas.pan").mode)
            assertEquals(KeyMode.HOLD, actions.getValue("tool.sample").mode)
        }
        assertEquals(listOf(113, 53), csp.getValue("edit.redo").keys)
        assertEquals(listOf(70), csp.getValue("canvas.rotate.right").keys)
        assertEquals(listOf(113, 74), csp.getValue("canvas.zoom.in").keys)
        assertEquals(listOf(113, 59, 54), krita.getValue("edit.redo").keys)
        assertEquals(listOf(57), csp.getValue("tool.sample").keys)
        assertEquals(listOf(113), krita.getValue("tool.sample").keys)
        assertEquals(listOf(113, 32), csp.getValue("selection.deselect").keys)
        assertEquals(listOf(113, 59, 29), krita.getValue("selection.deselect").keys)
        assertEquals(listOf(113, 59, 42), csp.getValue("layer.new").keys)
        assertEquals(listOf(124), krita.getValue("layer.new").keys)
    }

    @Test
    fun bothWorkflowsHavePhysicalControlsAndThreeTapOnlyWheelGroups() {
        for (app in PresetRepository.load(::read)) {
            val actions = app.actions.associateBy { it.id }
            val pairs = if (app.id == "pockref") {
                listOf("切换图片", "画布缩放", "置底与置顶", "撤销与重做")
            } else {
                listOf("画笔大小", "画布缩放", "画布旋转", "画笔不透明度", "图层切换", "撤销与重做")
            }
            assertTrue(app.pairs.map { it.name }.containsAll(pairs))
            val workflows = app.layouts.groupBy { it.name }
            if (app.id == "pockref") assertEquals(1, workflows.size) else assertTrue(workflows.size >= 2)
            for (layouts in workflows.values) {
                val tourBox = layouts.single { !it.hid }
                val hid = layouts.single { it.hid }
                assertEquals((1..8).map { "slot$it" }, hid.bindings.map { it.control }.distinct() + hid.prefixes)
                assertEquals(tourBox.wheel, hid.wheel)
                assertEquals(24, tourBox.wheel.size)
                assertTrue(tourBox.wheel.all { actions.getValue(it).mode == KeyMode.TAP })
                val controls = tourBox.bindings.filter { it.prefix == null }.associate { it.control to it.action }
                assertEquals(TourBoxControl.entries.map { it.name }.toSet(), controls.keys + tourBox.prefixes)
                assertEquals("edit.undo", controls["SHORT"])
                assertEquals("edit.redo", controls["TALL"])
                if (app.id == "pockref") {
                    assertEquals(listOf("SIDE"), tourBox.prefixes)
                    assertEquals("canvas.focus", controls["TOP"])
                    assertEquals("layout.pack", tourBox.defaults["SIDE+TOP"])
                } else {
                    assertEquals("canvas.pan", controls["SIDE"])
                    assertEquals("tool.sample", controls["TOP"])
                }
                assertEquals("@wheel", controls["TOUR"])
                for ((negative, positive) in listOf("KNOB_CCW" to "KNOB_CW", "DIAL_CCW" to "DIAL_CW", "SCROLL_DOWN" to "SCROLL_UP")) {
                    assertTrue(app.pairs.any { it.negative == controls[negative] && it.positive == controls[positive] })
                }
            }
        }
    }

    private fun reject(file: String, original: String, replacement: String) {
        val path = "presets/$file.json"
        val json = read(path)
        assertTrue(json.contains(original))
        assertThrows(IllegalArgumentException::class.java) {
            PresetRepository.load { if (it == path) json.replaceFirst(original, replacement) else read(it) }
        }
    }

    @Test
    fun rejectsUnknownKeysDuplicateActionsAndUnusablePairs() {
        val file = "applications/krita"
        reject(file, "\"Z\"", "\"BAD_KEY\"")
        reject(file, "\"edit.redo\"", "\"edit.undo\"")
        reject(file, "\"negative\": \"brush.size.decrease\"", "\"negative\": \"canvas.pan\"")
        reject(file, "\"positive\": \"brush.size.increase\"", "\"positive\": \"missing\"")
    }

    @Test
    fun rejectsUnknownControlsDuplicateSlotsAndInvalidMenuOrRotaryActions() {
        reject("layouts/tourbox_drawing", "SHORT", "UNKNOWN")
        reject("layouts/hid_drawing", "slot2", "slot1")
        reject("layouts/tourbox_drawing", "brush.size.decrease", "tool.sample")
        reject("layouts/tourbox_drawing", "@wheel", "edit.undo")
        reject("workflows/csp_illustration", "tool.pen", "canvas.pan")
        reject("workflows/krita_drawing", "tool.brush", "unknown")
        reject("catalog", "krita", "../krita")
    }
}
