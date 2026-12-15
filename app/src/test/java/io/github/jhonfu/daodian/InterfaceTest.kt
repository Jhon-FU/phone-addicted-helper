package io.github.jhonfu.daodian

import android.graphics.Bitmap
import android.graphics.Canvas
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
}
