package io.github.jhonfu.daodian.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.data.suggestions
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.domain.State
import io.github.jhonfu.daodian.enforcement.Health
import io.github.jhonfu.daodian.scheduling.MonitorStatus

@Composable
private fun Preview(draft: Plan, active: Occurrence?, now: Moment) {
    val next = CalendarRules.next(draft.copy(effectiveFrom = 0), now, active?.end ?: 0) ?: return
    val reminder = CalendarRules.reminder(draft, next)
    val label = when {
        active != null -> "本次仍于 ${stamp(active.end)} 恢复。更改从下次生效。"
        !draft.enabled -> "仅保存设置，计划保持关闭。"
        CalendarRules.current(draft.copy(effectiveFrom = 0), now) != null -> "当前已在新时段内，保存时请选择开始方式。"
        else -> "保存后从下次开始生效。"
    }
    Hint("$label\n下次时段  ${stamp(next.start)} 至 ${stamp(next.end)}" +
        if (reminder != null && reminder > now.wall) "\n提前提醒  ${stamp(reminder)}" else "")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditTime(plan: Plan, active: Occurrence?, now: Moment, leadOnly: Boolean,
                      back: () -> Unit, save: (Plan) -> Unit) {
    val context = LocalContext.current
    var start by rememberSaveable { mutableIntStateOf(plan.startMinute) }
    var end by rememberSaveable { mutableIntStateOf(plan.endMinute) }
    var lead by rememberSaveable { mutableStateOf(plan.leadMinutes.toString()) }
    var custom by rememberSaveable { mutableStateOf(plan.leadMinutes !in listOf(0, 1, 5, 10)) }
    val draft = plan.copy(startMinute = start, endMinute = end, leadMinutes = lead.toIntOrNull() ?: -1)
    val error = if (custom && draft.leadMinutes <= 0) "请输入正整数分钟" else draft.error()
    fun time(value: Int, set: (Int) -> Unit) {
        TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, value / 60, value % 60, true).show()
    }
    Page(if (leadOnly) "提前提醒" else "限制时段", back) {
        if (!leadOnly) {
            Panel {
                Setting("开始时间", minute(start), Glyph.MOON, { time(start) { start = it } })
                DividerLine()
                Setting("恢复时间", (if (end < start) "次日 " else "") + minute(end), Glyph.SUN, { time(end) { end = it } })
                DividerLine()
                Setting("每天", if (start != end) draft.lengthText() else null, Glyph.CLOCK)
            }
        }
        Panel {
            Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("提前提醒", fontSize = 17.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 1, 5, 10).forEach { value ->
                        FilterChip(selected = !custom && draft.leadMinutes == value,
                            onClick = { custom = false; lead = value.toString() },
                            label = { Text(if (value == 0) "关闭" else "$value 分钟") })
                    }
                    FilterChip(selected = custom, onClick = { if (!custom) lead = ""; custom = true },
                        label = { Text("自定义") })
                }
                if (custom) OutlinedTextField(value = lead, onValueChange = { lead = it.take(8) },
                    label = { Text("提前分钟数") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, isError = error != null, modifier = Modifier.fillMaxWidth())
                Hint("只在亮屏使用所选应用时发送一次静默通知。锁屏或错过提醒时跳过。")
            }
        }
        if (error != null) Hint(error, color = colors.error) else Preview(draft, active, now)
        Primary(if (active == null) "保存" else "保存下次计划", error == null) { save(draft) }
    }
}

@Composable
internal fun PickApps(plan: Plan, apps: List<AppItem>?, active: Occurrence?, now: Moment,
                      back: () -> Unit, save: (Plan) -> Unit) {
    var selected by rememberSaveable(apps == null) { mutableStateOf<List<String>>(plan.packages.toList()) }
    var search by rememberSaveable { mutableStateOf("") }
    val draft = plan.copy(packages = selected.toSet())
    val missing = selected.filter { pkg -> apps?.none { it.pkg == pkg } == true }
    val visible = remember(apps, selected, search) {
        (apps.orEmpty() + missing.map { AppItem(it, "未安装或未找到", false) })
            .filter { it.name.contains(search.trim(), true) || it.pkg.contains(search.trim(), true) }
            .sortedByDescending { it.pkg in selected }
    }
    Page("限制应用", back, scroll = false) {
        OutlinedTextField(search, { search = it }, singleLine = true, placeholder = { Text("搜索应用名称或包名") },
            shape = RoundedCornerShape(17.dp), modifier = Modifier.fillMaxWidth())
        if (apps == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (visible.isEmpty()) Hint("没有匹配的可启动应用")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(visible, key = { it.pkg }) { app ->
                val checked = app.pkg in selected
                val canToggle = !app.protected || checked
                Panel {
                    Row(Modifier.fillMaxWidth().clickable(enabled = canToggle) {
                        selected = if (checked) selected - app.pkg else selected + app.pkg
                    }.padding(13.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        AppIcon(app.pkg)
                        Column(Modifier.weight(1f)) {
                            Text(app.name)
                            Hint(app.pkg)
                            if (app.protected) Hint("系统或辅助功能保护", color = colors.secondary)
                            else if (app.pkg in suggestions) Hint("建议选择", color = colors.primary)
                        }
                        Checkbox(checked, onCheckedChange = null, enabled = canToggle)
                    }
                }
            }
        }
        if (draft.error() != null) Hint(draft.error().orEmpty(), color = colors.error)
        else if (search.isEmpty()) Preview(draft, active, now)
        Primary("保存 · ${selected.size} 个应用", draft.error() == null && apps != null) { save(draft) }
    }
}

@Composable
internal fun ReadOnlyApps(packages: Set<String>, apps: List<AppItem>, back: () -> Unit) {
    Page("本次限制应用", back) {
        Hint("本次规则已固定。返回首页可编辑下次计划。")
        Panel { packages.forEach { pkg -> Setting(apps.find { it.pkg == pkg }?.name ?: "未找到", pkg) { AppIcon(pkg) } } }
    }
}

@Composable
internal fun Trial(s: State, apps: List<AppItem>, now: Moment, health: Health, back: () -> Unit,
                   close: () -> Unit, protection: () -> Unit, change: (Change) -> Unit) {
    var target by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    val trial = s.test
    val warnings = listOfNotNull(
        if (!health.window) "无障碍未连接，无法退出前台" else null,
        if (!health.media) "媒体服务未连接，无法控制播放" else null,
        if (health.schedule.failed || !health.schedule.exact) "定时可能延迟" else null,
        if (health.restricted == true) "系统已限制后台运行" else null,
        if (trial != null && health.monitor == MonitorStatus.UNAVAILABLE) "限制服务未运行，系统定时仍保留。请查看运行检查。" else null,
    )
    val conflict = s.active != null || (CalendarRules.upcoming(s, now)?.start ?: Long.MAX_VALUE) < now.wall + 180_000
    Page("白天测试", back, scroll = false) {
        if (trial != null) {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(15.dp)) {
                Panel {
                    Setting(if (now.wall < trial.start) "等待开始" else "测试中", apps.find { it.pkg == trial.target }?.name ?: trial.target)
                    Setting("开始", stamp(trial.start, "M月d日 HH:mm:ss"))
                    Setting("结束", stamp(trial.end, "M月d日 HH:mm:ss"))
                }
                if (warnings.isNotEmpty()) Hint(warnings.joinToString("\n"), color = colors.error)
                if (!health.statusVisible) Hint("状态通知已关闭。可在「运行检查」开启通知。")
                OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) {
                    Text(when (s.cardMode) {
                        CardMode.HIDE -> "返回桌面，继续测试"
                        CardMode.KEEP -> "保留卡片，继续测试"
                        CardMode.REMOVE -> "关闭界面，继续测试"
                    })
                }
                Hint(when (s.cardMode) {
                    CardMode.HIDE -> "已选择隐藏最近任务卡片。回到桌面后可从图标重新打开到点，测试继续计时。"
                    CardMode.KEEP -> "退出后，在最近任务里锁定到点卡片。保留卡片不会自动上锁。"
                    CardMode.REMOVE -> "此按钮会移除任务卡片。一键清理仍可能关掉无障碍服务。"
                })
                TextButton(onClick = protection) { Text("一键清理与备用入口") }
                Hint("留在所选应用里播放视频，等到开始时间。退出后再打开几次，每次都应返回桌面。可另测后台播放和媒体卡片续播。")
                s.testResults(trial.target).forEach { Hint("${stamp(it.time, "HH:mm:ss")}  ${it.kind} · ${it.result}") }
                Primary("结束测试") { change(Change.CancelTrial) }
            }
        } else if (conflict) {
            Hint("正式计划正在执行或即将开始，暂时无法测试。", color = colors.secondary)
        } else {
            Hint("1 分钟后开始，持续 2 分钟。后台服务覆盖倒计时和整个测试。可随时结束，在「运行检查」查看结果。")
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索测试应用") },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            val list = apps.filter { !it.protected && (it.name.contains(query, true) || it.pkg.contains(query, true)) }
                .sortedByDescending { it.pkg in s.plan.packages || it.pkg in suggestions }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (warnings.isNotEmpty()) item { Hint(warnings.joinToString("。") + "。请查看运行检查。", color = colors.error) }
                items(list, key = { it.pkg }) { app ->
                    Panel {
                        Setting(app.name, app.pkg, onClick = { target = app.pkg }) {
                            RadioButton(selected = target == app.pkg, onClick = null)
                        }
                    }
                }
            }
            val selected = apps.firstOrNull { it.pkg == target && !it.protected }
            Primary(selected?.let { "测试 · ${it.name}" } ?: "安排测试", selected != null) { change(Change.Trial(target)) }
        }
    }
}
