package com.knj.keyweave.runtime

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.pm.PackageManager.NameNotFoundException
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Region
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import com.knj.keyweave.model.TouchLayout

internal class FocusResolver(private val service: AccessibilityService) {
    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val displayManager = service.getSystemService(DisplayManager::class.java)
    private val uids = mutableMapOf<String, Int>()

    fun resolve(): WindowTarget? {
        if (keyguard.isKeyguardLocked || !power.isInteractive) return null
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        if (display.state != Display.STATE_ON) return null
        @Suppress("DEPRECATION") // Accessibility coordinates use the full display, even in split screen.
        val size = Point().also(display::getRealSize)
        val screen = Rect(0, 0, size.x, size.y)
        val windows = service.windowsOnAllDisplays[Display.DEFAULT_DISPLAY] ?: return null
        val focused = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?: return null
        if (focused.isInPictureInPictureMode) return null
        if (windows.any { it.type == AccessibilityWindowInfo.TYPE_SYSTEM && it.layer > focused.layer && (it.isFocused || it.isActive) }) {
            return null
        }
        val name = focused.root?.packageName?.toString() ?: return null
        if (isSensitivePackage(name)) return null
        val bounds = Rect().also(focused::getBoundsInScreen)
        if (!bounds.intersect(screen) || bounds.width() < 2 || bounds.height() < 2) return null
        val region = Region(bounds)
        if (Build.VERSION.SDK_INT >= 33) focused.getRegionInScreen(region)
        region.op(bounds, Region.Op.INTERSECT)
        windows.filter { it.layer > focused.layer && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .forEach { other ->
                val occupied = Rect().also(other::getBoundsInScreen)
                if (other.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) {
                    // Trim the pane along the divider edge without splitting the recording area into short bands.
                    if (occupied.height() > occupied.width()) {
                        occupied.top = screen.top
                        occupied.bottom = screen.bottom
                    } else {
                        occupied.left = screen.left
                        occupied.right = screen.right
                    }
                }
                region.op(occupied, Region.Op.DIFFERENCE)
            }
        val split = windows.any { it.type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER } ||
            windows.any { other ->
                if (other.id == focused.id || other.type != AccessibilityWindowInfo.TYPE_APPLICATION || other.isInPictureInPictureMode) false
                else {
                    val adjacent = Rect().also(other::getBoundsInScreen)
                    !Rect.intersects(bounds, adjacent) && adjacent.width() >= screen.width() / 4 &&
                        adjacent.height() >= screen.height() / 4
                }
            }
        val portrait = size.y >= size.x
        val layout = when {
            split && portrait -> TouchLayout.SPLIT_PORTRAIT
            split -> TouchLayout.SPLIT_LANDSCAPE
            portrait -> TouchLayout.PORTRAIT
            else -> TouchLayout.LANDSCAPE
        }
        @Suppress("DEPRECATION")
        val uid = uids[name] ?: try {
            service.packageManager.getApplicationInfo(name, 0).uid.also { uids[name] = it }
        } catch (_: NameNotFoundException) {
            null
        }
        return WindowTarget(name, focused.id, uid, bounds, region, layout)
    }

    fun clearPackageCache() { uids.clear() }

    private fun isSensitivePackage(name: String): Boolean =
        name == "com.android.systemui" || name.endsWith(".permissioncontroller") ||
            name.endsWith(".packageinstaller") || name == "android"
}
