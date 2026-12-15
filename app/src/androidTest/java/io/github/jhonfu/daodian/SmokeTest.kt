package io.github.jhonfu.daodian

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @Test fun inspectWithoutGrantingOrSaving() {
        ui.waitUntil(10_000) { ui.onAllNodesWithText("运行检查").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("运行检查").performScrollTo().performClick()
        ui.onNodeWithText("限制期间的后台服务").assertExists()
        ui.onNodeWithText("前台退出 · 无障碍").assertExists()
        ui.onNodeWithText("后台停播 · 通知使用权").assertExists()
        ui.onNodeWithText("一键清理与备用入口").performScrollTo().performClick()
        ui.onNodeWithText("桌面入口").performClick()
        ui.onNodeWithText("仅管这个入口", substring = true).assertExists()
        ui.onNodeWithText("系统限制").performClick()
        ui.onNodeWithText("打开系统设置").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("前台退出 · 无障碍").assertExists()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithContentDescription("关于与隐私").performClick()
        ui.onNodeWithText("详细诊断").assertExists()
    }
}
