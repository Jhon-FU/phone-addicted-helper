package io.github.jhonfu.daodian.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jhonfu.daodian.HomeModel
import io.github.jhonfu.daodian.R
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.data.suggestions
import io.github.jhonfu.daodian.domain.*
import io.github.jhonfu.daodian.domain.State
import io.github.jhonfu.daodian.enforcement.Health
import io.github.jhonfu.daodian.scheduling.MonitorStatus
import kotlinx.coroutines.launch

internal enum class Screen { HOME, TIME, LEAD, APPS, CHECK, TEST, PRIVACY, NEXT, CURRENT, PROTECTION }

internal val CardMode.exitLabel get() = when (this) {
    CardMode.REMOVE -> "关闭界面"
    CardMode.KEEP -> "保留卡片退出"
    CardMode.HIDE -> "返回桌面"
}

@Composable
fun DaodianApp(vm: HomeModel, cardUnconfirmed: Boolean, close: (CardMode) -> Unit) = Theme {
    val state by vm.engine.state.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val health by vm.engine.health.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var stack by rememberSaveable { mutableStateOf(listOf(Screen.HOME)) }
    val page = stack.last()
    var pending by remember { mutableStateOf<Plan?>(null) }
    var checkBeforeClose by remember { mutableStateOf(false) }
    val s = state
    fun go(target: Screen) {
        val index = stack.indexOf(target)
        stack = if (index < 0) stack + target else stack.take(index + 1)
    }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun prepareClose() {
        vm.engine.submit(force = true, retryMonitor = true) { error ->
            val h = vm.engine.health.value
            if (error != null || !h.ready || h.monitor == MonitorStatus.STARTING) checkBeforeClose = true
            else vm.engine.state.value?.let { close(it.cardMode) }
        }
    }
    BackHandler(page != Screen.HOME) { back() }
    fun apply(change: Change, then: () -> Unit = {}) {
        vm.engine.submit(change) { error ->
            if (error == null) then() else scope.launch { snack.showSnackbar(error) }
        }
    }
    fun save(p: Plan) {
        if (p.enabled && s != null && s.active == null && (!s.plan.enabled ||
            CalendarRules.current(p.copy(effectiveFrom = 0), vm.engine.now()) != null)) pending = p
        else apply(Change.Save(p)) { back() }
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
                if (s == null) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (health.fault == null) CircularProgressIndicator() else {
                            Text(health.fault.orEmpty()); TextButton(onClick = vm::refresh) { Text("重新检查") }
                        }
                    }
                } else {
                    val items = apps.orEmpty()
                    val plan = if (s.plan.revision == 0L && !s.damaged) s.plan.copy(packages = items
                        .filter { !it.protected && it.pkg in suggestions }.map { it.pkg }.toSet()) else s.plan
                    val now = vm.engine.now()
                    key(page) {
                        when (page) {
                            Screen.HOME -> Home(s, plan, items, health, now, ::go, ::prepareClose) {
                                if (plan.enabled) apply(Change.Save(plan.copy(enabled = false)))
                                else if (plan.packages.isEmpty()) go(Screen.APPS)
                                else pending = plan.copy(enabled = true)
                            }
                            Screen.NEXT -> Page("编辑下次计划", ::back) {
                                Hint("本次规则已固定。保存的更改从下一次开始生效。")
                                PlanLinks(plan, ::go)
                                CalendarRules.next(plan, now, s.active?.end ?: 0)?.let { Hint("下次开始  ${stamp(it.start)}") }
                            }
                            Screen.CURRENT -> ReadOnlyApps(s.active?.packages.orEmpty(), items, ::back)
                            Screen.TIME, Screen.LEAD -> EditTime(plan, s.active, now, page == Screen.LEAD, ::back, ::save)
                            Screen.APPS -> PickApps(plan, apps, s.active, now, ::back, ::save)
                            Screen.CHECK -> Checks(s, plan, health, items, ::back, vm::reconnect,
                                { go(Screen.PROTECTION) }) { go(Screen.TEST) }
                            Screen.TEST -> Trial(s, items, now, health, ::back, ::prepareClose,
                                { go(Screen.PROTECTION) }) { apply(it) }
                            Screen.PROTECTION -> Protection(s, items, health, cardUnconfirmed, ::back, ::prepareClose,
                                { go(Screen.CHECK) }) { apply(it) }
                            Screen.PRIVACY -> Privacy(s, ::back) { apply(it) }
                        }
                    }
                    if (checkBeforeClose) AlertDialog(onDismissRequest = { checkBeforeClose = false },
                        title = { Text("限制可能无法完整执行") },
                        text = { Text("有服务或定时尚未就绪。关闭界面会保留计划和测试，建议先查看运行检查。") },
                        confirmButton = { TextButton(onClick = { checkBeforeClose = false; go(Screen.CHECK) }) { Text("运行检查") } },
                        dismissButton = { TextButton(onClick = { checkBeforeClose = false; close(s.cardMode) }) {
                            Text("仍然${s.cardMode.exitLabel}")
                        } })
                    pending?.let { draft ->
                        val inProgress = CalendarRules.current(draft.copy(effectiveFrom = 0), now)
                        val next = CalendarRules.next(draft.copy(effectiveFrom = 0), now)
                        val enabling = !s.plan.enabled
                        fun commit(choice: Choice) {
                            pending = null
                            apply(Change.Save(draft, choice)) {
                                if (enabling) stack = listOf(Screen.HOME, Screen.CHECK) else back()
                            }
                        }
                        AlertDialog(onDismissRequest = { pending = null }, title = { Text(if (enabling) "开启每日计划" else "确认修改") },
                            text = { Text("每天 ${minute(draft.startMinute)} — ${minute(draft.endMinute)}，共 ${draft.packages.size} 个应用。\n\n开始后，本次不能在到点内提前解除。\n\n下次开始  ${next?.let { stamp(it.start) }.orEmpty()}") },
                            confirmButton = {
                                Column(horizontalAlignment = Alignment.End) {
                                    if (inProgress != null) {
                                        TextButton(onClick = { commit(Choice.NOW) }) { Text("现在开始，至 ${stamp(inProgress.end)}") }
                                        TextButton(onClick = { commit(Choice.NEXT) }) { Text("从下次开始") }
                                    } else TextButton(onClick = { commit(Choice.ASK) }) { Text("确认开启") }
                                    TextButton(onClick = { pending = null }) { Text("取消") }
                                }
                            })
                    }
                }
            }
        }
    }
}



@Composable
private fun Home(s: State, plan: Plan, apps: List<AppItem>, health: Health, now: Moment,
                 go: (Screen) -> Unit, close: () -> Unit, toggle: () -> Unit) {
    val active = s.active
    val locked = active != null
    val next = CalendarRules.upcoming(s, now)
    val packages = active?.packages ?: plan.packages
    val status = when {
        locked -> if (health.ready) "限制时段内" else "限制时段内 · 执行不完整"
        !plan.enabled -> "计划已关闭"
        next != null -> "${stamp(next.start)} 开始"
        else -> "请检查计划时间"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
        .padding(top = 18.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("到点", fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (plan.enabled || locked || s.test != null) TextButton(onClick = close) {
                Text(s.cardMode.exitLabel)
            }
            IconButton(onClick = { go(Screen.PRIVACY) }, modifier = Modifier.semantics { contentDescription = "关于与隐私" }) {
                GlyphIcon(Glyph.INFO, tint = colors.onBackground)
            }
        }
        Panel {
            Setting("每日计划", status) {
                Switch(checked = plan.enabled, enabled = !locked, onCheckedChange = { toggle() },
                    modifier = Modifier.semantics { contentDescription = "每日计划总开关" })
            }
            Box(Modifier.fillMaxWidth().padding(9.dp, 0.dp, 9.dp, 9.dp).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(if (isSystemInDarkTheme()) listOf(Color(0xFF1B325F), Color(0xFF29375C))
                    else listOf(Color(0xFFE4EFFF), Color(0xFFEDEEFF))))
                .clickable { go(if (locked) Screen.CURRENT else Screen.TIME) }) {
                NightSky(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 3.dp))
                Column(Modifier.fillMaxWidth().padding(17.dp, 19.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlyphIcon(Glyph.CLOCK, Modifier.size(17.dp))
                        Text(if (locked) "本次至" else "限制时段", Modifier.padding(start = 6.dp),
                            color = colors.primary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                    val times = if (active != null) stamp(active.end, "HH:mm") else
                        "${minute(plan.startMinute)} — ${minute(plan.endMinute)}"
                    val font = if (LocalDensity.current.fontScale > 1.2f) 25 else 33
                    Text(times, fontSize = font.sp, lineHeight = (font + 8).sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.8).sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint(if (locked) "本次规则已固定" else "每天 · ${plan.lengthText()}", Modifier.weight(1f))
                        GlyphIcon(Glyph.NEXT, Modifier.size(16.dp))
                    }
                }
            }
        }
        if (s.damaged || health.fault != null) Hint(if (s.damaged) "计划文件损坏，已停止执行。请重新选择应用并保存计划。" else health.fault.orEmpty(), color = colors.error)
        Panel {
            Setting("限制应用", "${packages.size} 个" + if (locked) " · 本次只读" else "", Glyph.APPS,
                { go(if (locked) Screen.CURRENT else Screen.APPS) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    packages.take(if (LocalDensity.current.fontScale > 1.25f) 1 else 2).forEach { AppIcon(it) }
                }
            }
            DividerLine()
            if (!locked) {
                Setting("提前提醒", if (plan.leadMinutes == 0) "关闭" else "提前 ${plan.leadMinutes} 分钟", Glyph.BELL, { go(Screen.LEAD) })
                DividerLine()
            }
            val gaps = listOfNotNull(if (!health.window) "前台退出" else null,
                if (!health.media) "后台停播" else null,
                if (!health.schedule.exact || health.schedule.failed) "准时执行" else null)
            Setting("运行检查", when {
                health.monitor == MonitorStatus.UNAVAILABLE -> "限制服务未运行，点按检查"
                gaps.isNotEmpty() -> if (locked) gaps.joinToString("、") + "不可用" else "${gaps.size} 项能力待检查"
                !health.ready -> "部分能力异常，请检查"
                !health.listenerConnected -> "媒体会话可用 · 通知监听断开"
                else -> "服务已连接 · 请按应用实测"
            }, Glyph.CHECK, { go(Screen.CHECK) })
        }
        if (locked) Primary("编辑下次计划") { go(Screen.NEXT) }
        Panel {
            Setting("白天测试", s.test?.let { "${stamp(it.start, "HH:mm:ss")} — ${stamp(it.end, "HH:mm:ss")}" }
                ?: "用 3 分钟检查退出和停播", Glyph.PLAY, { go(Screen.TEST) })
            DividerLine()
            Setting("一键清理与备用入口", when (s.cardMode) {
                CardMode.HIDE -> "隐藏最近任务卡片 · 桌面入口与系统限制"
                CardMode.KEEP -> "保留任务卡片 · 桌面入口与系统限制"
                CardMode.REMOVE -> "卡片显示、后台锁定与桌面入口"
            },
                Glyph.MOON, { go(Screen.PROTECTION) })
        }
        if (plan.revision == 0L) {
            val absent = suggestions.filterKeys { pkg -> apps.none { it.pkg == pkg } }.values
            if (absent.isNotEmpty()) Hint("${absent.joinToString("、")} 未安装或未找到，可在限制应用中手选。")
        }
        Hint(if (locked) "本次结束后才能关闭总开关。你仍可在系统设置中管理授权。" else
            "开始前可随时修改或关闭。开始后，本次不能在到点内提前解除。", Modifier.padding(horizontal = 5.dp))
    }
}

@Composable
private fun NightSky(modifier: Modifier) {
    Box(modifier.size(86.dp, 62.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            for ((x, y) in listOf(.12f to .57f, .32f to .27f, .81f to .7f, .9f to .23f)) {
                drawCircle(Color(0xFF89AFFF), 1.5.dp.toPx(), Offset(size.width * x, size.height * y))
            }
        }
        Image(painterResource(R.drawable.moon_clock), null,
            Modifier.align(Alignment.Center).size(43.dp).background(Color(0xFF467EF0), CircleShape))
    }
}

@Composable
private fun PlanLinks(p: Plan, go: (Screen) -> Unit) = Panel {
    Setting("限制时段", "${minute(p.startMinute)} — ${minute(p.endMinute)}", Glyph.CLOCK, { go(Screen.TIME) })
    DividerLine()
    Setting("限制应用", "${p.packages.size} 个", Glyph.APPS, { go(Screen.APPS) })
    DividerLine()
    Setting("提前提醒", if (p.leadMinutes == 0) "关闭" else "${p.leadMinutes} 分钟", Glyph.BELL, { go(Screen.LEAD) })
}
