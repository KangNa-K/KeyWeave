package com.knj.keyweave.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.knj.keyweave.BuildConfig
import com.knj.keyweave.update.AppUpdateState
import com.knj.keyweave.update.UpdateManifest
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UpdateNoticeTest {
    @get:Rule val compose = createComposeRule()

    private val manifest = UpdateManifest(
        versionCode = BuildConfig.VERSION_CODE + 1,
        versionName = "99.0.0",
        apkUrl = "https://example.invalid/keyweave-update.apk",
        sha256 = "0".repeat(64),
        size = 1L,
        notes = "优化更新弹窗的布局与阅读体验。",
    )
    private val state = mutableStateOf(AppUpdateState(manifest = manifest, noticeVisible = true))
    private val longNotes = (1..80).joinToString("\n") { index ->
        "第 $index 项 · 优化按键映射、诊断与校准的使用体验，并保留已有配置。"
    }
    private val sourceText = "更新来源：GitHub · KangNa-K/KeyWeave-updates"
    private var laterRequests = 0
    private var updateRequests = 0

    @Test fun hiddenOrMissingManifestDoesNotShowDialog() {
        state.value = AppUpdateState()
        showNotice()
        compose.onNode(isDialog()).assertDoesNotExist()

        for (hiddenState in listOf(
            AppUpdateState(manifest = manifest, noticeVisible = false),
            AppUpdateState(manifest = null, noticeVisible = true),
        )) {
            compose.runOnIdle { state.value = hiddenState }
            compose.onNode(isDialog()).assertDoesNotExist()
            button("稍后提醒").assertDoesNotExist()
        }

        compose.runOnIdle { state.value = AppUpdateState(manifest = manifest, noticeVisible = true) }
        compose.onNode(isDialog()).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(noticeVisible = false) }
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, laterRequests)
            assertEquals(0, updateRequests)
        }
    }

    @Test fun visibleNoticeShowsSeparateVersionsAndDispatchesBothCallbacks() {
        showNotice()

        compose.onNode(isDialog()).assertIsDisplayed()
        compose.onNodeWithText("发现新版本").assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
            .assertIsDisplayed()
        compose.onNodeWithText("KeyWeave ${manifest.versionName}（${manifest.versionCode}）")
            .assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()))
        compose.onNodeWithText(manifest.notes).assertIsDisplayed()

        button("稍后提醒").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, laterRequests)
            assertEquals(0, updateRequests)
        }
        button("下载并安装").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, laterRequests)
            assertEquals(1, updateRequests)
        }
    }

    @Test fun longNotesScrollWithoutMovingHeaderOrFooterActions() {
        state.value = state.value.copy(manifest = manifest.copy(notes = longNotes))
        showNotice()

        val heading = compose.onNodeWithText("发现新版本").assertIsDisplayed()
        val later = button("稍后提醒").assertIsDisplayed().assertIsEnabled()
        val update = button("下载并安装").assertIsDisplayed().assertIsEnabled()
        val headingBounds = heading.getUnclippedBoundsInRoot()
        val laterBounds = later.getUnclippedBoundsInRoot()
        val updateBounds = update.getUnclippedBoundsInRoot()
        val notes = compose.onNode(hasScrollAction()).assertIsDisplayed()
        val initialScroll = notes.fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue("Long release notes must overflow their own scroll area",
            notes.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f)
        captureDialog("update-notice-long.png")

        compose.onNodeWithText(sourceText).performScrollTo().assertIsDisplayed()
        assertTrue("Reading the end of the notes must scroll their content",
            notes.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > initialScroll)
        heading.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        later.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        update.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        assertEquals("Heading stays fixed while reading notes", headingBounds, heading.getUnclippedBoundsInRoot())
        assertEquals("Later action stays fixed while reading notes", laterBounds, later.getUnclippedBoundsInRoot())
        assertEquals("Update action stays fixed while reading notes", updateBounds, update.getUnclippedBoundsInRoot())

        later.performTouchInput { click() }
        update.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, laterRequests)
            assertEquals(1, updateRequests)
        }
    }

    @Test fun busyStatesDisableUpdateAndKeepLaterActionAvailable() {
        val available = state.value
        val busyStates = listOf(
            available.copy(checking = true) to "下载并安装",
            available.copy(downloading = true) to "正在下载…",
            available.copy(preparing = true, readyApk = File("update-notice-ready.apk")) to "正在准备安装…",
        )
        showNotice()

        for ((busyState, actionLabel) in busyStates) {
            compose.runOnIdle { state.value = busyState }
            button(actionLabel).assertIsDisplayed().assertIsNotEnabled().performTouchInput { click() }
            button("稍后提醒").assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
            compose.runOnIdle { assertEquals("Busy update action must ignore taps", 0, updateRequests) }
            if (busyState.preparing) {
                compose.onNode(hasText("正在准备安装…") and hasNoClickAction()).assertIsDisplayed()
                progressIndicator().assertIsDisplayed()
                    .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
                    .assert(hasAnyAncestor(hasScrollAction()).not())
            }
        }

        compose.runOnIdle { state.value = available }
        button("下载并安装").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(busyStates.size, laterRequests)
            assertEquals(1, updateRequests)
        }
    }

    @Test fun downloadingKeepsProgressAndMessageVisibleWhileNotesScroll() {
        val message = "网络连接已恢复"
        state.value = state.value.copy(
            manifest = manifest.copy(notes = longNotes), downloading = true, progress = 37, message = message,
        )
        showNotice()

        val progressLabel = compose.onNodeWithText("正在下载 37%").assertIsDisplayed()
        val indicator = progressIndicator().assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(.37f, 0f..1f))
        val status = compose.onNodeWithText(message).assertIsDisplayed()
        val progressBounds = progressLabel.getUnclippedBoundsInRoot()
        val indicatorBounds = indicator.getUnclippedBoundsInRoot()
        val messageBounds = status.getUnclippedBoundsInRoot()
        captureDialog("update-notice-downloading.png")

        compose.onNodeWithText(sourceText).performScrollTo().assertIsDisplayed()
        progressLabel.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        indicator.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        status.assertIsDisplayed().assert(hasAnyAncestor(hasScrollAction()).not())
        assertEquals("Download status stays fixed while reading notes",
            progressBounds, progressLabel.getUnclippedBoundsInRoot())
        assertEquals("Progress indicator stays fixed while reading notes",
            indicatorBounds, indicator.getUnclippedBoundsInRoot())
        assertEquals("Update message stays fixed while reading notes",
            messageBounds, status.getUnclippedBoundsInRoot())
        button("正在下载…").assertIsDisplayed().assertIsNotEnabled()
        button("稍后提醒").assertIsDisplayed().assertIsEnabled()

        for (progress in listOf(0, 100)) {
            compose.runOnIdle { state.value = state.value.copy(progress = progress) }
            compose.onNodeWithText("正在下载 $progress%").assertIsDisplayed()
            progressIndicator().assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(progress / 100f, 0f..1f))
        }
        compose.runOnIdle { state.value = state.value.copy(message = null) }
        compose.onNodeWithText(message).assertDoesNotExist()
    }

    @Test fun cachedApkOffersInstallAndReturnsToDownloadWhenCleared() {
        val permissionMessage = "授权后返回继续安装"
        state.value = state.value.copy(readyApk = File("update-notice-ready.apk"), message = permissionMessage)
        showNotice()

        compose.onNodeWithText(permissionMessage).assertIsDisplayed()
            .assert(hasAnyAncestor(hasScrollAction()).not())
        button("下载并安装").assertDoesNotExist()
        button("安装更新").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(0, laterRequests)
            assertEquals(1, updateRequests)
            state.value = state.value.copy(readyApk = null, message = "安装包已失效，请重新下载")
        }

        compose.onNodeWithText(permissionMessage).assertDoesNotExist()
        compose.onNodeWithText("安装包已失效，请重新下载").assertIsDisplayed()
        button("安装更新").assertDoesNotExist()
        button("下载并安装").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(2, updateRequests) }
    }

    private fun showNotice() {
        compose.setContent {
            KeyWeaveManagementTheme {
                UpdateNotice(state.value, onLater = { laterRequests++ }, onUpdate = { updateRequests++ })
            }
        }
    }

    private fun button(label: String) = compose.onNode(hasText(label) and hasClickAction())

    private fun progressIndicator() = compose.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
    )

    private fun captureDialog(fileName: String) {
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.openFileOutput(fileName, Context.MODE_PRIVATE).use { output ->
            assertTrue("Save dialog screenshot $fileName", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    }
}
