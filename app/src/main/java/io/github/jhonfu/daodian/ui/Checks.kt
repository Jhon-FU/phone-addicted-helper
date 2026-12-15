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
import io.github.jhonfu.daodian.enforcement.Grant
import io.github.jhonfu.daodian.scheduling.MonitorStatus

internal fun Context.open(intent: Intent) {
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
                    refresh: () -> Unit, protection: () -> Unit, trial: () -> Unit) {
    val ctx = LocalContext.current
    var requested by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        refresh()
    }
    val uri = Uri.fromParts("package", ctx.packageName, null)
    Page("运行检查", back) {
        Hint("最近核对  ${stamp(h.checked, "M月d日 HH:mm:ss")}\n开启计划与授权相互独立。拒绝权限仍可编辑设置。若系统提示受限设置，请先核实安装来源和授权风险。")
        h.fault?.let { Hint(it, color = colors.error) }
        if (!h.window || !h.listenerConnected || !h.media) {
            Hint(when {
                !h.window && !h.media -> "无法退出目标应用，停播服务也未就绪。请分别检查下方两项设置。"
                !h.window -> "无法退出目标应用。请检查下方的无障碍开关。"
                else -> "请检查下方的通知使用权和媒体服务状态。"
            }, color = colors.error)
            OutlinedButton(onClick = refresh, enabled = !h.reconnecting, modifier = Modifier.fillMaxWidth()) {
                Text(when {
                    h.reconnecting -> "正在请求重连通知监听…"
                    !h.listenerConnected && h.mediaGrant == Grant.ENABLED -> "重新检查并尝试连接停播服务"
                    else -> "重新检查服务状态"
                })
            }
        }
        Capability("限制期间的后台服务", when (h.monitor) {
            MonitorStatus.IDLE -> "未到限制时段，当前无需运行"
            MonitorStatus.STARTING -> "正在启动"
            MonitorStatus.RUNNING -> if (h.window && h.media) "运行中" else "运行中 · 部分功能不可用"
            MonitorStatus.UNAVAILABLE -> "服务未运行，请重新检查"
        }, buildList {
            add("仅在测试倒计时、测试和正式限制期间运行。系统强行停止后需重新打开到点并检查授权。")
            if (h.afterStop) add("系统报告本次启动前应用处于停止状态。请核对下方两项连接和定时。")
            h.removedAt?.let { add("收到任务移除通知  ${stamp(it, "M月d日 HH:mm:ss")}") }
            h.lastExit?.let { add("上次进程退出  ${stamp(it.time, "M月d日 HH:mm:ss")}\n${it.reason}") }
        }.joinToString("\n"), h.monitor == MonitorStatus.IDLE || (h.monitor == MonitorStatus.RUNNING && h.window && h.media))
        Capability("前台退出 · 无障碍", when {
            h.window -> "服务已连接"
            h.windowGrant == Grant.ENABLED -> "已在系统中启用，服务未连接"
            h.windowGrant == Grant.NOT_LISTED -> "系统启用列表中没有到点"
            else -> "服务未连接，无法确认开关状态"
        }, buildList {
            if (!h.window) add("当前无法退出目标应用。请在系统无障碍设置中找到到点。若开关已开，请关闭后再开启，返回确认连接。")
            add("允许后系统可提供窗口内容。到点仅核对窗口归属并在必要时返回桌面，不读取文本或输入。")
            if (h.window) add(h.focusResult)
        }.joinToString("\n"), h.window) {
            ctx.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        Capability("后台停播 · 通知使用权", when {
            h.media && h.listenerConnected -> "服务已连接"
            h.media -> "媒体会话可用，通知监听未连接"
            h.mediaGrant == Grant.NOT_LISTED -> "未开启通知使用权"
            h.listenerConnected -> "监听已连接，媒体会话暂不可用"
            h.reconnecting -> "已授权，正在请求重连"
            h.mediaGrant == Grant.ENABLED -> "已授权，服务未连接"
            else -> "服务未连接，无法确认授权"
        }, buildList {
            if (!h.listenerConnected && h.mediaGrant == Grant.ENABLED) add("若重连后仍未连接，请在通知使用权中关闭再开启到点。")
            add("系统可能允许访问通知内容。到点只用此权限获取媒体会话，不读取通知正文。关闭后声音可能继续。")
        }.joinToString("\n"), h.media) {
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
        Capability("发送通知 · 提醒和限制状态", when {
            !h.statusVisible -> "限制状态通知不可见"
            !h.reminders -> "未允许发送或提前提醒渠道已关闭"
            remindersOff -> "计划已关闭提前提醒"
            else -> "可以发送提醒"
        }, "允许后可在通知栏核对服务状态和结束时间。此权限与后台停播的通知使用权相互独立。", h.statusVisible && (remindersOff || h.reminders),
            {
                if (!requested && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else ctx.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            })
        Capability("系统后台限制", when (h.restricted) {
            true -> "系统已限制后台运行"
            false -> "Android 未报告后台限制"
            null -> "需手动确认"
        }, "此项无法检测厂商的一键清理名单。省电设为「无限制」后，仍需单独检查后台锁定。", h.restricted == false) {
            ctx.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
        Panel { Setting("一键清理与备用入口", "设置最近任务卡片、后台锁定和桌面入口", Glyph.MOON, protection) }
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
        Hint("到点离线运行，无账号和分析服务。计划、所选包名及测试结果保存在应用私有目录，不参与应用备份。主动添加桌面入口时，系统和桌面会获得该应用的名称、图标和启动标识。可在桌面移除入口。")
        Hint("无障碍可接触窗口内容，仅核对归属并请求返回桌面。通知使用权可接触通知，仅用来控制目标媒体。精确定时负责到点触发。测试与正式限制期间使用前台服务，通知显示状态与时间。可在系统设置中撤权或卸载。")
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
