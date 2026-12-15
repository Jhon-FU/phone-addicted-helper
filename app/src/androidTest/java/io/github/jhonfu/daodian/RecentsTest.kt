package io.github.jhonfu.daodian

import android.app.ActivityManager
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on a disposable debug install. Check the OS flag rather than just the Compose switch. */
@RunWith(AndroidJUnit4::class)
class RecentsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun awaitFlag(hidden: Boolean) {
        val activity = ui.activity
        val manager = requireNotNull(activity.getSystemService(ActivityManager::class.java))
        ui.waitUntil(10_000) {
            manager.appTasks.any { task ->
                val info = task.taskInfo ?: return@any false
                @Suppress("DEPRECATION")
                info.persistentId == activity.taskId && info.baseIntent.component == activity.componentName &&
                    (info.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0) == hidden
            }
        }
    }

    @Test fun changingThePreferenceUpdatesTheAndroidTask() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("exerciseRecents") == "true")
        check(ui.activity.packageName == "io.github.jhonfu.daodian.debug")
        ui.waitUntil(15_000) { ui.onAllNodesWithText("每日计划").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("一键清理与备用入口").performScrollTo().performClick()
        val toggle = ui.onNodeWithContentDescription("隐藏最近任务卡片")
        toggle.assertIsOff()
        awaitFlag(false)
        toggle.performClick()
        awaitFlag(true)
        ui.activityRule.scenario.recreate()
        ui.waitUntil(15_000) { ui.onAllNodesWithText("返回桌面").fetchSemanticsNodes().isNotEmpty() }
        awaitFlag(true)
        toggle.assertIsOn().performClick()
        awaitFlag(false)
        toggle.assertIsOff()
    }
}
