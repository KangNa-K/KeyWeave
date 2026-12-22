package com.knj.keyweave.model

import com.knj.keyweave.runtime.RuleRouter
import org.junit.Assert.*
import org.junit.Test

class ScopedPlansTest {
    private val pad = DeviceIdentity("pad", "Pad", Transport.HID)
    private val other = pad.copy(id = "other")
    private val target = "org.paint"
    private val global = Rule("global", pad.id, Trigger(InputControl.Key(29)), action = OutputAction.KeyStroke(listOf(32)))
    private val local = global.copy(id = "local", packageName = target, action = OutputAction.KeyStroke(listOf(33)))
    private val second = local.copy(id = "second", deviceId = other.id)
    private val alternate = local.copy(id = "alternate", packageName = "org.notes")
    private val base = Profile("default", "默认方案", listOf(pad, other), listOf(global, local, second, alternate))

    private fun reload(profile: Profile) = ConfigStore.decode(ConfigStore.encode(MappingConfig(profiles = listOf(profile)))).activeProfile

    @Test fun emptyPlanInheritsGlobalAndOtherAppsAndDevicesKeepTheirBindings() {
        val updated = reload(base.savePlan(pad, target, "线稿"))
        val router = RuleRouter()
        router.updateProfile(updated)
        fun resolve(device: DeviceIdentity, app: String) = router.down(RuleRouter.Input(app + device.id, global.trigger.control),
            1L, false, device.id, app).match.rule
        assertEquals(global, resolve(pad, target))
        assertEquals(second, resolve(other, target))
        assertEquals(alternate, resolve(pad, "org.notes"))
        val group = updated.plansFor(pad.id, target)
        assertEquals("线稿", group.active.name)
        assertEquals(base.rules.toSet(), reload(updated.selectPlan(group, "default")).rules.toSet())
    }

    @Test fun duplicateRenameEditAndDeleteAreIsolated() {
        val copied = base.savePlan(pad, target, "副本", duplicate = true)
        val group = copied.plansFor(pad.id, target)
        val binding = copied.rules.single(group::owns)
        assertNotEquals(local.id, binding.id)
        assertEquals(local, binding.copy(id = local.id))
        val changed = copied.copy(rules = copied.rules - binding)
        val renamed = reload(changed.savePlan(pad, target, "上色", rename = true))
        val plans = renamed.plansFor(pad.id, target)
        assertEquals("上色", plans.active.name)
        assertThrows(IllegalArgumentException::class.java) { renamed.savePlan(pad, target, " 上色 ") }
        val restored = reload(renamed.selectPlan(plans, "default", deleteCurrent = true))
        assertEquals(base.rules.toSet(), restored.rules.toSet())
        assertEquals(1, restored.plansFor(pad.id, target).plans.size)
    }
}
