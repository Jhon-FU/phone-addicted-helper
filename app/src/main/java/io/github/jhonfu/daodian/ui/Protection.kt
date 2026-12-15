package io.github.jhonfu.daodian.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.jhonfu.daodian.data.AppItem
import io.github.jhonfu.daodian.domain.CardMode
import io.github.jhonfu.daodian.domain.Change
import io.github.jhonfu.daodian.domain.State
import io.github.jhonfu.daodian.domain.entryTargets
import io.github.jhonfu.daodian.enforcement.Health
import io.github.jhonfu.daodian.entry.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Section(val title: String) { CLEANUP("后台锁定"), ENTRY("桌面入口"), SYSTEM("系统限制") }

@Composable
internal fun Protection(s: State, apps: List<AppItem>, health: Health, cardUnconfirmed: Boolean, back: () -> Unit,
                        close: () -> Unit, check: () -> Unit, change: (Change) -> Unit) {
    var section by rememberSaveable { mutableStateOf(Section.CLEANUP) }
    val context = LocalContext.current
    val targets = s.entryTargets
    var status by remember(targets) { mutableStateOf<EntryStatus?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(section, targets, refresh) {
        if (section != Section.CLEANUP) status = context.entryStatus(targets)
    }
    key(section) {
        Page("一键清理与备用入口", back) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Section.entries.forEach { tab ->
                    FilterChip(selected = section == tab, onClick = { section = tab }, label = { Text(tab.title) })
                }
            }
            when (section) {
                Section.CLEANUP -> Cleanup(s, health, cardUnconfirmed, close, check, change)
                Section.ENTRY -> Entries(s, apps, status) { refresh++ }
                Section.SYSTEM -> SystemLimits(s, apps, status) { refresh++ }
            }
        }
    }
}

@Composable
private fun Cleanup(s: State, health: Health, cardUnconfirmed: Boolean, close: () -> Unit, check: () -> Unit,
                    change: (Change) -> Unit) {
    val ctx = LocalContext.current
    val security = remember(ctx) { ctx.systemFrontDoor("com.miui.securitycenter") }
    Panel {
        Setting("隐藏最近任务卡片", if (s.hideFromRecents) "仍可从桌面图标打开到点。关闭此项可恢复原设置。"
            else "回到桌面后，不在最近任务中显示到点，避免误划。") {
            Switch(checked = s.hideFromRecents, onCheckedChange = { change(Change.HideFromRecents(it)) },
                modifier = Modifier.semantics { contentDescription = "隐藏最近任务卡片" })
        }
        if (!s.hideFromRecents) {
            DividerLine()
            Setting("退出时保留任务卡片", if (s.keepCard) "退出后可在最近任务手动锁定" else "关闭界面会移除卡片") {
                Switch(checked = s.keepCard, onCheckedChange = { change(Change.KeepCard(it)) },
                    modifier = Modifier.semantics { contentDescription = "退出时保留任务卡片" })
            }
        }
        DividerLine()
        Setting("前台退出与后台停播", when {
            !health.window && !health.media -> "两项均未就绪，请先恢复授权与连接"
            !health.window -> "无障碍服务未连接，无法退出前台"
            !health.media -> "停播服务未就绪"
            !health.listenerConnected -> "媒体会话可用，通知监听未连接"
            else -> "两项已连接，清理后请复测"
        }, Glyph.CHECK, check)
    }
    if (cardUnconfirmed) {
        Hint("未能确认系统的卡片设置。请从桌面图标重新打开到点，返回桌面后再检查最近任务。", color = colors.secondary)
    }
    if (s.hideFromRecents) {
        Primary(s.cardMode.exitLabel, click = close)
        Hint("先返回桌面，再查看最近任务。直接从到点切换时，系统可能仍显示当前画面。隐藏卡片不会关闭状态通知，也不能阻止系统清理服务。")
    }
    Panel {
        Setting("小米手机怎么设置", "1. 打开手机管家，找右上角设置 → 优化加速（或加速设置）→ 锁定应用，选中「到点」。部分版本可在最近任务长按卡片点锁。")
        DividerLine()
        Setting("再检查自启动", "2. 允许到点自启动。省电「无限制」与后台锁定分开设置，打开应用时要求密码的「应用锁」也不能防清理。")
        if (security != null) {
            TextButton(onClick = { ctx.open(security) }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("打开手机管家") }
        }
    }
    Hint(if (s.hideFromRecents) "3. 如果只能长按卡片上锁，先关闭隐藏，锁好再开启。隐藏后请在手机管家核对锁定状态，并单独复测一键清理。"
        else "3. 保留卡片退出，确认锁标后点一键清理。先直接打开受限应用测试，最后再回到点检查。不同系统菜单有差异，到点无法代为上锁。")
    if (s.cardMode == CardMode.KEEP) Primary(s.cardMode.exitLabel, click = close)
    Hint("若无障碍开关被关掉，需要本人重新开启。切到「桌面入口」或「系统限制」可尝试不依赖后台的方式。")
}

@Composable
private fun Entries(s: State, apps: List<AppItem>, status: EntryStatus?, refresh: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    Hint("把「到点·应用名」放在常用位置，原图标移到别处。每次点新图标都会重新核对计划，无需事先打开到点。")
    Hint("仅管这个入口。原图标、通知和分享链接仍可绕过它。入口本身不能中断正在播放的视频。", color = colors.secondary)
    if (s.entryTargets.isEmpty() || s.damaged) {
        Hint("先回首页保存「限制应用」，再为它添加桌面入口。")
        return
    }
    if (!s.plan.enabled) Hint("每日计划未开启，仅在对应的白天测试生效时拦截。")
    if (status?.supportsPinning == false) Hint("当前桌面不支持添加入口或禁止创建快捷方式。仍可用「试开」验证规则。")
    val catalog = apps.associateBy { it.pkg }
    s.entryTargets.forEach { pkg ->
        val app = catalog[pkg]
        val available = app != null && !app.protected
        Panel {
            Setting(app?.name ?: pkg, when {
                !available -> "未找到或受保护"
                status?.pinned?.contains(pkg) == true -> "系统已记录桌面入口"
                else -> pkg
            }) { AppIcon(pkg) }
            FlowRow(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(enabled = available && !pending && status?.supportsPinning == true, onClick = {
                    pending = true
                    scope.launch {
                        val requested = try { ctx.pinEntry(requireNotNull(app)) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { false }
                        finally { pending = false }
                        refresh()
                        val message = if (requested) "请在桌面确认添加，并检查新图标" else "无法添加，请检查桌面快捷方式权限和应用名单"
                        Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (status?.pinned?.contains(pkg) == true) "重新添加" else "添加到桌面") }
                TextButton(enabled = available, onClick = { ctx.open(ctx.entryIntent(pkg)) }) { Text("试开") }
            }
        }
    }
    Hint("添加时会把该应用的名称、图标和启动标识交给系统桌面。移出名单后，请在桌面删除旧入口。")
    TextButton(onClick = refresh) { Text("刷新桌面入口状态") }
}

@Composable
private fun SystemLimits(s: State, apps: List<AppItem>, status: EntryStatus?, refresh: () -> Unit) {
    val ctx = LocalContext.current
    val plan = s.plan
    val names = apps.associate { it.pkg to it.name }
    val end = (if (plan.startMinute > plan.endMinute) "次日 " else "") + minute(plan.endMinute)
    Panel {
        Setting("每天 ${minute(plan.startMinute)} — $end", plan.packages.joinToString("、") { names[it] ?: it }
            .ifEmpty { "尚未保存限制应用" }, Glyph.CLOCK)
        if (s.active != null) {
            DividerLine()
            Setting("本次至 ${stamp(s.active.end)}", s.active.packages.joinToString("、") { names[it] ?: it })
        }
    }
    Hint("在系统设置搜索「健康使用手机」「屏幕时间管理」或「数字健康」。如果有能选择应用并安排时间的专注模式，按上方名单和时段单独设置，勾选每一天。")
    Hint("只有每日时长、勿扰或整机停用时，无法精确匹配这份计划。系统规则独立生效，改时间、改名单或关闭到点后都要手动同步。")
    Primary("打开系统设置") { ctx.open(Intent(Settings.ACTION_SETTINGS)) }
    if (s.entryTargets.isEmpty()) return
    status?.let { snapshot ->
        Hint("${stamp(snapshot.checkedAt, "HH:mm:ss")} 的系统暂停状态。仅代表此刻，不能证明已设好日程。部分厂商使用其他限制方式。")
        s.entryTargets.forEach { pkg ->
            val usage = remember(pkg, ctx) { ctx.appUsage(pkg) }
            Panel {
                Setting(names[pkg] ?: pkg, when (snapshot.suspended[pkg]) {
                    true -> "系统已暂停此应用"
                    false -> "未检测到系统暂停"
                    null -> "系统未提供可核对的结果"
                }) { AppIcon(pkg) }
                if (usage != null) TextButton(onClick = { ctx.open(usage) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("查看应用使用设置")
                }
            }
        }
        OutlinedButton(onClick = refresh, modifier = Modifier.fillMaxWidth()) { Text("重新检查系统暂停状态") }
    }
}

// Only normal launcher activities and platform Settings actions, never private vendor controls.
@Suppress("DEPRECATION")
private fun Context.systemFrontDoor(pkg: String): Intent? = runCatching {
    val flags = packageManager.getApplicationInfo(pkg, 0).flags
    if (flags and ApplicationInfo.FLAG_SYSTEM != 0) packageManager.getLaunchIntentForPackage(pkg) else null
}.getOrNull()

@Suppress("DEPRECATION")
private fun Context.appUsage(pkg: String): Intent? {
    if (Build.VERSION.SDK_INT < 29) return null
    val intent = Intent(Settings.ACTION_APP_USAGE_SETTINGS).putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
    val host = runCatching {
        packageManager.queryIntentActivities(intent, PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.exported }?.activityInfo
    }.getOrNull() ?: return null
    return intent.setClassName(host.packageName, host.name)
}
