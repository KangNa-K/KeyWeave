package com.knj.keyweave.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuJoystickSettingsTest {
    @Test fun oldMenusDefaultToJoystickSelectionEnabled() {
        val oldConfig = """
            {
              "version": 5,
              "profiles": [{
                "id": "default",
                "name": "默认方案",
                "menus": [
                  {"id": "wheel", "name": "工具轮", "wheel": true},
                  {"id": "list", "name": "列表菜单", "wheel": false}
                ]
              }]
            }
        """.trimIndent()

        val restored = ConfigStore.decode(oldConfig)

        assertEquals(5, restored.version)
        restored.activeProfile.menus.forEach { assertTrue(it.joystickSelection) }
    }

    @Test fun disabledJoystickSelectionSurvivesConfigRoundTrip() {
        val menu = ActionMenu("wheel", "工具轮", wheel = true, joystickSelection = false)
        val config = MappingConfig(profiles = listOf(Profile("default", "默认方案", menus = listOf(menu))))

        val restored = ConfigStore.decode(ConfigStore.encode(config))

        assertEquals(config, restored)
        assertFalse(restored.activeProfile.menus.single().joystickSelection)
    }

    @Test fun copyingMenuPreservesJoystickSelection() {
        for (joystickSelection in listOf(true, false)) {
            val menu = ActionMenu("wheel", "工具轮", wheel = true,
                items = listOf(MenuEntry("pen", "画笔", slot = 0)), joystickSelection = joystickSelection)

            val copy = menu.copy(id = "copy", name = "工具轮 副本",
                items = menu.items.map { it.copy(id = "${it.id}-copy") })

            assertEquals(joystickSelection, copy.joystickSelection)
        }
    }
}
