package io.github.jhonfu.daodian

import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.ComponentName
import android.provider.Settings
import io.github.jhonfu.daodian.enforcement.WindowService
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun home() {
        ui.waitUntil(10_000) { ui.onAllNodesWithText("每日计划").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("每日计划总开关").assertIsOff()
        ui.onNodeWithText("01:00 — 08:20").assertExists()
    }

    private fun capture(name: String) {
        val file = File("build/reports/screens/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        ui.runOnIdle {
            val decor = ui.activity.window.decorView
            val image = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(image))
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun narrowScreenAndLargeType() {
        ui.activity.resources.configuration.fontScale = 1.6f
        ui.activity.recreate()
        home()
        ui.onNodeWithText("白天测试").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("每日计划").performScrollTo().assertIsDisplayed()
        capture("large")
    }

    @Test fun homeAndEditor() {
        home()
        capture("home")
        ui.onNodeWithText("限制时段").performClick()
        ui.onNodeWithText("开始时间").assertExists()
        ui.onNodeWithText("自定义").performScrollTo().performClick()
        ui.onNodeWithText("请输入正整数分钟").assertExists()
        ui.onNodeWithText("保存").assertIsNotEnabled()
        ui.onNodeWithText("提前分钟数").performTextInput("17")
        ui.onNodeWithText("保存").assertIsEnabled()
        capture("time")
    }

    @Test @Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
    fun darkModeAndPermissions() {
        home()
        capture("night")
        ui.onNodeWithText("运行检查").performScrollTo().performClick()
        ui.onNodeWithText("前台退出 · 无障碍").assertExists()
        ui.onNodeWithText("后台停播 · 通知使用权").assertExists()
        capture("checks")
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("限制应用").performClick()
        ui.onNodeWithText("搜索应用名称或包名").assertExists()
    }

    @Test fun cleanupChoicesAreSeparateFromSystemLockAndSurviveRecreation() {
        home()
        ui.onNodeWithText("一键清理与备用入口").performScrollTo().performClick()
        val toggle = ui.onNodeWithContentDescription("退出时保留任务卡片")
        toggle.assertIsOff().performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("保留卡片退出").fetchSemanticsNodes().isNotEmpty() }
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("保留卡片退出").fetchSemanticsNodes().isNotEmpty() }
        toggle.assertIsOn()
        capture("cleanup")
        toggle.performClick()
        ui.onNodeWithText("桌面入口").performClick()
        ui.onNodeWithText("先回首页保存", substring = true).assertExists()
        ui.onNodeWithText("系统限制").performClick()
        ui.onNodeWithText("每天 01:00 — 08:20").assertExists()
        ui.onNodeWithText("打开系统设置").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        home()
    }

    @Test fun hidingTheCardIsReversibleAndRestoresThePreviousExitAction() {
        home()
        ui.onNodeWithText("一键清理与备用入口").performScrollTo().performClick()
        val hide = ui.onNodeWithContentDescription("隐藏最近任务卡片")
        val keep = ui.onNodeWithContentDescription("退出时保留任务卡片")
        keep.performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("保留卡片退出").fetchSemanticsNodes().isNotEmpty() }
        hide.assertIsOff().performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("返回桌面").fetchSemanticsNodes().isNotEmpty() }
        keep.assertDoesNotExist()
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("返回桌面").fetchSemanticsNodes().isNotEmpty() }
        hide.assertIsOn().performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("保留卡片退出").fetchSemanticsNodes().isNotEmpty() }
        keep.assertIsOn().performClick()
        hide.assertIsOff()
    }

    @Test fun enabledButUnboundChangesWhileCheckingAreVisible() {
        home()
        ui.onNodeWithText("运行检查").performScrollTo().performClick()
        val resolver = ui.activity.contentResolver
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component = ComponentName(ui.activity, WindowService::class.java)
        // Robolectric's in-memory settings only. Never grant access on a physical device.
        Settings.Secure.putString(resolver, key, component.flattenToShortString())
        resolver.notifyChange(Settings.Secure.getUriFor(key), null)
        ui.waitUntil(5_000) { ui.onAllNodesWithText("已在系统中启用，服务未连接").fetchSemanticsNodes().isNotEmpty() }
        Settings.Secure.putString(resolver, key, "")
        resolver.notifyChange(Settings.Secure.getUriFor(key), null)
        ui.waitUntil(5_000) { ui.onAllNodesWithText("系统启用列表中没有到点").fetchSemanticsNodes().isNotEmpty() }
    }
}
