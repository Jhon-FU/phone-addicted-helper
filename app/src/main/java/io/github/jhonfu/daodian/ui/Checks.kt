package io.github.jhonfu.daodian.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jhonfu.daodian.BuildConfig
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.domain.Change
import io.github.jhonfu.daodian.domain.Plan
import io.github.jhonfu.daodian.domain.State
import io.github.jhonfu.daodian.enforcement.Health

private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent) }.onFailure {
        Toast.makeText(this, "系统未提供此入口，请在设置中手动查找", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun Capability(title: String, value: String, detail: String, ok: Boolean, action: (() -> Unit)? = null) {
    Panel {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(value, color = if (ok) colors.primary else colors.secondary)
            Hint(detail)
            if (action != null) OutlinedButton(onClick = action) { Text("前往设置") }
        }
    }
}

@Composable
internal fun Checks(s: State, plan: Plan, h: Health, items: List<AppItem>, back: () -> Unit,
                    refresh: () -> Unit, trial: () -> Unit) {
    val ctx = LocalContext.current
    var requested by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        refresh()
    }
    val uri = Uri.fromParts("package", ctx.packageName, null)
    fun state(ready: Boolean, granted: Boolean) = when {
        ready -> "服务已连接"
        granted -> "已授权，服务未连接"
        else -> "尚未授权"
    }
    Page("运行检查", back) {
        Hint("最近核对  ${stamp(h.checked, "M月d日 HH:mm:ss")}\n开启计划与授权相互独立。拒绝权限仍可编辑设置。若系统提示受限设置，请先核实安装来源和授权风险。")
        h.fault?.let { Hint(it, color = colors.error) }
        Capability("前台退出 · 无障碍", state(h.window, h.windowGranted),
            "允许后系统可提供窗口内容。到点仅核对窗口归属并在必要时返回桌面，不读取文本或输入。\n${h.focusResult}", h.window) {
            ctx.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        Capability("后台停播 · 通知使用权", state(h.media, h.mediaGranted),
            "系统可能允许访问通知内容。到点只用此权限获取媒体会话，不读取通知正文。关闭后声音可能继续。", h.media) {
            ctx.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        val accurate = h.schedule.exact && !h.schedule.failed
        Capability("准时执行 · 闹钟和提醒", when {
            h.schedule.failed -> "排程失败，请重新检查"
            accurate -> "允许精确定时"
            else -> "连续观看时可能无法准时中断"
        }, (h.schedule.next?.let { "下次任务  ${stamp(it, "M月d日 HH:mm:ss")}" } ?: "当前没有定时任务") +
            "\n未开启时仍会在窗口变化、解锁和服务重连时检查。", accurate,
            if (Build.VERSION.SDK_INT >= 31) ({ ctx.open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri)) }) else null)
        val remindersOff = plan.leadMinutes == 0
        Capability("发送通知 · 提醒和测试", when {
            !h.countdownVisible -> "白天测试倒计时通知不可见"
            !h.reminders -> "未允许发送或提前提醒渠道已关闭"
            remindersOff -> "计划已关闭提前提醒"
            else -> "可以发送提醒"
        }, "通知关闭时仍会执行测试。此权限与后台停播的通知使用权相互独立。", h.countdownVisible && (remindersOff || h.reminders),
            {
                if (!requested && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else ctx.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            })
        Capability("系统后台限制", when (h.restricted) {
            true -> "系统已限制后台运行"
            false -> "未检测到系统后台限制"
            null -> "需手动确认"
        }, "自启动与厂商省电设置需手动确认。建议先按默认设置实测。系统强停后需要重新打开到点。", h.restricted == false) {
            ctx.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
        Text("应用测试记录", fontWeight = FontWeight.SemiBold)
        val targets = (s.active?.packages ?: plan.packages) + s.testedPackages
        if (targets.isEmpty()) Hint("尚未选择应用")
        targets.forEach { pkg ->
            val app = items.find { it.pkg == pkg }
            val records = s.testResults(pkg)
            val info = buildList {
                if (app == null || app.protected) add("未找到或已保护，无法执行")
                h.playback[pkg]?.let { add("当前媒体 · ${it.text}") }
                if (records.isEmpty()) add("尚未实测")
                records.forEach { add("${stamp(it.time, "HH:mm:ss")} ${it.kind} · ${it.result}") }
            }.joinToString("\n")
            Panel { Setting(app?.name ?: pkg, info) { AppIcon(pkg) } }
        }
        Hint("播放器报告仅代表当时的会话，请亲自确认声音和画面。若仍能持续播放，此模式暂不支持。可考虑关闭目标应用的后台播放后复测，白天也会受影响。")
        Primary("白天测试", click = trial)
        OutlinedButton(onClick = refresh, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("重新检查") }
        TextButton(onClick = back, modifier = Modifier.fillMaxWidth()) { Text("完成，返回") }
    }
}

@Composable
internal fun Privacy(s: State, back: () -> Unit, change: (Change) -> Unit) {
    val ctx = LocalContext.current
    var clear by remember { mutableStateOf(false) }
    Page("关于与隐私", back) {
        Panel {
            Setting("到点 ${BuildConfig.VERSION_NAME}", "构建 ${BuildConfig.VERSION_CODE} · ${if (BuildConfig.DEBUG) "调试版" else "兼容性测试版"}", Glyph.MOON)
            DividerLine()
            Setting("项目仓库", "Jhon-FU / phone-addicted-helper", onClick = {
                ctx.open(Intent(Intent.ACTION_VIEW, "https://github.com/Jhon-FU/phone-addicted-helper".toUri()))
            })
        }
        Hint("到点离线运行，无账号和分析服务。计划、所选包名及测试结果仅保存在应用私有目录，不参与系统备份。卸载后清除。")
        Hint("无障碍可接触窗口内容，仅核对归属并请求返回桌面。通知使用权可接触通知，仅用来控制目标媒体。精确定时负责到点触发，发送通知用于静默提醒和测试倒计时。可在系统设置中撤权或卸载。")
        Panel {
            Setting("详细诊断", "只记录目标、时间、事件与结果，保留最多 7 天或 200 条。") {
                Switch(checked = s.diagnostics, onCheckedChange = { change(Change.Logging(it)) })
            }
            DividerLine()
            Setting("清空诊断和测试结果", "${s.records.size} 条诊断 · ${s.testedPackages.size} 个应用", onClick = { clear = true })
        }
        s.records.takeLast(20).asReversed().forEach { item ->
            Hint("${stamp(item.time, "M月d日 HH:mm:ss")} · ${item.kind} · ${item.result}\n${item.target}")
        }
        if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清空记录？") },
            text = { Text("清除后无法恢复。不会修改计划或结束当前限制。") },
            confirmButton = { TextButton(onClick = { clear = false; change(Change.Clear) }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } })
    }
}
