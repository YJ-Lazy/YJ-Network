// SPDX-License-Identifier: GPL-3.0
@file:Suppress("DEPRECATION")
package io.nekohasekai.sfa.compose.screen.routing

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import io.nekohasekai.sfa.bg.RootClient
import io.nekohasekai.sfa.bg.RootDaemonService
import io.nekohasekai.sfa.bg.RouteGuard
import io.nekohasekai.sfa.compose.model.Connection
import io.nekohasekai.sfa.compose.screen.connections.ConnectionsViewModel
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun bytes(context: Context, value: Long) = Formatter.formatShortFileSize(context, value)

private fun source(connection: Connection): String {
    val owner = connection.processInfo
    val name = owner?.packageNames?.firstOrNull()
    if (owner != null && name != null && owner.userId >= 0) return (owner.userId / 100000).toString() + "/" + name
    if (name != null) return "0/$name"
    val address = connection.source.substringBefore(':')
    if (RoutePolicy.validHost(address) && owner == null) return "host/$address"
    return if (owner != null && owner.userId >= 0) "UID " + owner.userId else connection.inbound
}

@Composable
private fun PathDiagram(labels: List<String>, verified: Boolean) {
    val accent = if (verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val edge = MaterialTheme.colorScheme.outlineVariant
    labels.forEachIndexed { i, label ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(30.dp, 44.dp)) {
                if (i != 0) drawLine(edge, Offset(center.x, 0f), center, 2.dp.toPx())
                if (i < labels.lastIndex) drawLine(edge, center, Offset(center.x, size.height), 2.dp.toPx())
                drawCircle(accent, if (i == 0 || i == labels.lastIndex) 5.dp.toPx() else 3.dp.toPx())
            }
            Text(label, Modifier.weight(1f).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun Topology(t: Labels, env: Environment, book: RouteBook, status: Status, vm: ConnectionsViewModel = viewModel()) {
    val context = LocalContext.current
    val live by vm.uiState.collectAsState()
    val configured by LinkMonitor.applied.collectAsState()
    val tags by LinkMonitor.outputs.collectAsState()
    val requestError by LinkMonitor.requestError.collectAsState()
    val phase by RootDaemonService.phase.collectAsState()
    val running = status == Status.Started && RootDaemonService.managing && phase == "running"
    val watching = status == Status.Started && (!RootDaemonService.managing || running)
    val planned = if (running) configured else RoutePolicy.decide(book, env)
    LaunchedEffect(watching) { vm.updateServiceStatus(if (watching) Status.Started else Status.Stopped) }
    DisposableEffect(vm) { vm.setVisible(true); onDispose { vm.setVisible(false) } }
    val sessions = live.allConnections.filter { watching && it.isActive }
    val grouped = sessions.groupBy(::source)
    val keys = (planned.map { it.rule.target } + grouped.keys).distinct()
    var selected by remember { mutableStateOf<String?>(null) }
    var speeds by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(running) {
        if (!running || !RootClient.rootGranted) { speeds = emptyMap(); return@LaunchedEffect }
        var previous = emptyMap<String, Usage>()
        var then = SystemClock.elapsedRealtime()
        while (true) {
            val now = withContext(Dispatchers.IO) { runCatching { TrafficHistory.counters() }.getOrDefault(emptyMap()) }
            val timestamp = SystemClock.elapsedRealtime()
            val elapsed = (timestamp - then).coerceAtLeast(1L)
            speeds = now.mapValues { (iface, counter) -> counter.since(previous[iface]).total * 1000 / elapsed }
            previous = now
            then = timestamp
            delay(2500)
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Panel(t("物理网络", "Physical networks")) {
                if (env.links.isEmpty()) Hint(t("没有可见的上游网络。", "No visible upstream network."))
                for (link in env.links) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.channel(link.type) + (link.sim?.let { " · SIM #$it" } ?: "") +
                                (if (link.main) t(" · 默认", " · Default") else ""))
                            Hint(link.iface + (if (link.online) t(" · 已验证", " · Validated") else t(" · 未验证", " · Unvalidated")) +
                                (if (link.metered) t(" · 计费", " · Metered") else ""))
                        }
                        speeds[link.iface]?.let { Text(bytes(context, it) + "/s") }
                    }
                }
                if (requestError) Text(t("系统拒绝了蜂窝网络请求。", "Cellular request unavailable."), color = MaterialTheme.colorScheme.error)
                Hint(t("双 Wi-Fi 和双卡需要设备支持并发。这里只使用系统已提供的网络。",
                    "Dual Wi-Fi and SIM concurrency depend on the device. Only available Android networks are used."))
                TextButton(onClick = { runCatching { context.startActivity(Intent(AndroidSettings.ACTION_WIFI_SETTINGS)) } }) {
                    Text(t("系统 Wi-Fi 设置", "Wi-Fi settings"))
                }
            }
        }
        item {
            Text(t("连接路径", "Connection paths") + "   ·   " + sessions.size, style = MaterialTheme.typography.titleMedium)
            Hint(t("点按路径展开命中规则。出站来自核心连接记录，网卡是绑定目标，速率是整张网卡的合计。",
                "Tap to inspect a matched rule. Outbounds are reported by the core. Interface binding is the target. Rates cover the entire interface."))
            if (keys.isEmpty()) Hint(t("尚无规则或活动连接。", "No rules or active connections."))
        }
        items(keys) { key ->
            val target = planned.firstOrNull { it.rule.target == key }
            val active = grouped[key].orEmpty()
            val expected = tags[key]
            val matched = if (expected == null) 0 else active.count { it.outbound == expected || expected in it.chain }
            val actual = active.map { it.outbound }.distinct()
            Card(Modifier.fillMaxWidth().clickable { selected = if (selected == key) null else key }) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.target(key), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(when {
                            active.isEmpty() -> t("暂无流量", "No traffic")
                            expected == null -> t("活动连接", "Active") + " · " + active.size
                            matched == active.size -> t("出站一致", "Matched")
                            matched == 0 -> t("出站不同", "Different")
                            else -> t("混合出口", "Mixed")
                        }, color = if (expected != null && active.isNotEmpty() && matched != active.size)
                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge)
                    }
                    val via = target?.let { if (it.blocked) t.via("@reject") else t.via(it.rule.via) }
                    PathDiagram(listOfNotNull(
                        active.map { it.inboundType }.distinct().joinToString().ifBlank { t("规则预览", "Preview") },
                        if (actual.isEmpty()) via else actual.take(3).joinToString(),
                        if (target != null && !target.blocked)
                            t("目标  ", "Target  ") + (target.iface ?: t.channel("auto")) +
                                if (target.fallback) t(" · 备用", " · Backup") else "" else null,
                    ), active.isNotEmpty())
                    if (selected == key) {
                        if (via != null) Hint(t("指定出口  ", "Policy  ") + via)
                        for (conn in active.take(8)) {
                            HorizontalDivider()
                            Text((conn.chain.ifEmpty { listOf(conn.outbound) }).joinToString(" → "),
                                style = MaterialTheme.typography.bodyMedium)
                            Hint(conn.rule.ifBlank { t("最终路由", "Final") } + "   ·   " +
                                bytes(context, conn.downloadTotal + conn.uploadTotal))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Statistics(t: Labels) {
    val context = LocalContext.current
    var period by remember { mutableStateOf("1") }
    var generation by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<UsageReport?>(null) }
    var names by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var failed by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { generation++ }
    LaunchedEffect(period, generation) {
        report = null
        failed = false
        try {
            val data = withContext(Dispatchers.IO) {
                val info = TrafficHistory.report(context, period.toInt())
                val labels = info.apps.orEmpty().keys.associateWith { uid ->
                    context.packageManager.getPackagesForUid(uid)?.joinToString() ?: "UID $uid"
                }
                info to labels
            }
            names = data.second
            report = data.first
        } catch (_: Exception) { failed = true }
    }
    val data = report
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Choices(listOf("1", "7", "30"), period,
                { if (it == "1") t("今日", "Today") else t("近 $it 天", "$it days") }) { period = it }
            if (data == null) {
                if (failed) Text(t("读取失败", "Unavailable")) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (data != null) {
            item {
                Panel(t("网卡流量", "Interface usage")) {
                    Hint(t("仅统计开启记录后的 Root 运行时段。虚拟接口和实体网卡可能重复计量，分开显示。",
                        "Only recorded Root service intervals. Virtual and physical counters overlap and are shown separately."))
                    if (data.links.isEmpty()) Hint(t("没有本地记录。", "No local samples."))
                    if (data.daily.size > 1 && data.daily.any { it > 0 }) {
                        Hint(t("常见 Wi-Fi、移动与有线接口每日趋势", "Daily Wi-Fi, cellular and Ethernet trend"))
                        val peak = data.daily.maxOrNull()!!.toFloat()
                        Row(Modifier.fillMaxWidth().height(66.dp), horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.Bottom) {
                            for (day in data.daily) Box(Modifier.weight(1f).fillMaxHeight((day / peak).coerceIn(.02f, 1f))
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
                        }
                    }
                    for ((iface, usage) in data.links.entries.sortedByDescending { it.value.total }) {
                        Meter(iface, usage, data.links.values.maxOf { it.total })
                    }
                    Row {
                        TextButton(onClick = { generation++ }) { Text(t("刷新", "Refresh")) }
                        TextButton(enabled = data.links.isNotEmpty(), onClick = { clearing = true }) { Text(t("清空网卡历史", "Clear local history")) }
                    }
                }
            }
            item {
                Text(t("应用流量", "Application usage"), style = MaterialTheme.typography.titleMedium)
                Hint(t("系统按 UID 汇总 Wi-Fi 和移动数据，可能延迟。共用 UID 的应用合并统计。",
                    "Android Wi-Fi and cellular totals by UID. System updates may lag. Shared UIDs are combined."))
                if (data.apps == null) {
                    TextButton(onClick = { runCatching { context.startActivity(Intent(AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS)) } }) {
                        Text(t("授权使用情况访问权限", "Grant usage access"))
                    }
                } else if (data.partial) Hint(t("部分网络统计不可用。", "One transport was unavailable."))
            }
            val appRows = data.apps.orEmpty().entries.filter { it.value.total > 0 }.sortedByDescending { it.value.total }
            items(appRows) { (uid, usage) ->
                Meter(names[uid] ?: "UID $uid", usage, appRows.first().value.total)
            }
        }
    }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false },
        title = { Text(t("删除本地 30 天网卡记录？", "Delete all local interface history?")) },
        confirmButton = { TextButton(onClick = {
            clearing = false
            scope.launch { withContext(Dispatchers.IO) { TrafficHistory.clear(context) }; generation++ }
        }) { Text(t("清空", "Clear")) } }, dismissButton = {
            TextButton(onClick = { clearing = false }) { Text(t("取消", "Cancel")) }
        })
}

@Composable
private fun Meter(name: String, usage: Usage, max: Long) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { usage.total.toFloat() / max.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
        Hint("↓ " + bytes(context, usage.down) + "    ↑ " + bytes(context, usage.up))
    }
}

private fun dnsTest(context: Context, link: Link, t: Labels): String {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return runCatching {
        val network = cm.allNetworks.single { cm.getLinkProperties(it)?.interfaceName == link.iface }
        val before = SystemClock.elapsedRealtime()
        val answers = network.getAllByName("example.com")
        val elapsed = SystemClock.elapsedRealtime() - before
        val v4 = answers.count { it is java.net.Inet4Address }
        val v6 = answers.count { it is java.net.Inet6Address }
        "A  $v4   ·   AAAA  $v6   ·   $elapsed ms" +
            if (v6 > 0 && !link.v6) t("  ·  无 IPv6 默认路由", "  ·  No IPv6 default route") else ""
    }.getOrDefault(t("解析失败或网络已切换", "Resolution failed or the network changed"))
}

@Composable
internal fun Diagnostics(t: Labels, env: Environment, stopped: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var audit by remember { mutableStateOf<RouteGuard.Audit?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var confirmRefresh by remember { mutableStateOf(false) }
    val phase by RootDaemonService.phase.collectAsState()
    val refreshError by LinkMonitor.refreshError.collectAsState()
    var note by remember { mutableStateOf("") }
    var probing by remember { mutableStateOf("") }
    val answers = remember(env.links) { mutableStateMapOf<String, String>() }
    fun inspect(receipt: String? = null) {
        if (busy) return
        busy = true
        note = ""
        audit = null
        scope.launch {
            try {
                if (receipt != null) {
                    note = if (RouteGuard.repair(context, receipt)) t("已完成清理和复查。", "Repair verified.")
                    else t("清理未完成，请核对最新状态。", "Repair incomplete. Review the latest status.")
                }
                audit = RouteGuard.audit(context)
                if (audit == null) note += t("未授权、存在其他会话或无法完整读取规则。", "Root denied, other owner or incomplete inspection.")
            } finally { busy = false }
        }
    }
    LaunchedEffect(stopped, phase) { confirm = null; confirmRefresh = false; audit = null; note = "" }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        if (Build.VERSION.SDK_INT >= 26) item {
            Panel(t("Root 规则核验", "Root rule verification")) {
                Hint(t("比对同次开机的 TUN、TProxy 快照。后台有活动会话、快照缺失或内容变化时禁止清理。",
                    "Compares TUN and TProxy snapshots from this boot. A live session or a changed or missing receipt locks repair."))
                audit?.let { result ->
                    Text(when (result.state) {
                        "residue" -> t("已核实存在残留", "Verified residual rules")
                        "matched" -> t("与运行快照一致", "Matches the running snapshot")
                        "empty" -> t("未发现匹配的规则", "No matching rules")
                        else -> t("内容变化或归属不明", "Changed or unverified")
                    }, color = if (result.state == "residue") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text("syj0    " + (if (result.tunPresent) t("存在", "Present") else "—") + "    ·    sing-box    " +
                        when (result.core) {
                            0 -> t("未检出", "Not observed")
                            1 -> t("运行中", "Running")
                            else -> t("其他或未知", "Other or unknown")
                        })
                    Hint("TUN  " + result.tun + "    ·    TProxy  " + result.tproxy +
                        t("    ·    DNS 特征  ", "    ·    DNS indicators  ") + result.dns)
                    Hint(t("策略规则    ", "Policy rules    ") + "IPv4  " + result.v4 + "    ·    IPv6  " + result.v6)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = { inspect() }) { Text(t("检查", "Check")) }
                    Button(enabled = stopped && !busy && audit?.receipt != null,
                        onClick = { confirm = audit?.receipt }) { Text(t("清理残留", "Repair")) }
                }
                if (refreshError) Text(t("新规则未能生成，已保留原会话。请检查出站、应用或网络后重试。",
                    "Could not prepare the new rules. The previous session was kept. Check the outbound, app or network and retry."),
                    color = MaterialTheme.colorScheme.error)
                if (phase == "running" && RootDaemonService.managing) {
                    TextButton(enabled = !busy, onClick = { confirmRefresh = true }) {
                        Text(t("重新应用当前规则", "Reapply current rules"))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (note.isNotEmpty()) Hint(note)
                Hint(t("其他后端和不匹配的规则只做提示。可在服务设置中关闭旧会话、导出诊断。",
                    "Other backends are observation only. Service settings include session recovery and diagnostic export."))
            }
        }
        item {
            Text(t("分网络 DNS 检测", "DNS by network"), style = MaterialTheme.typography.titleMedium)
            Hint(t("手动检测才会在指定网络解析 example.com，可能命中系统缓存。解析成功不能排除应用自带 DoH 或 DNS 泄漏。",
                "Only a manual test resolves example.com on that network. A cached answer or success cannot rule out DoH or DNS leaks."))
        }
        items(env.links) { link ->
            Panel(t.channel(link.type) + "   ·   " + link.iface) {
                Text(link.dns.joinToString("\n").ifBlank { t("无系统 DNS 地址", "No DNS server reported") })
                Hint((if (link.privateDns) t("私人 DNS 已启用", "Private DNS active") else t("未检出私人 DNS", "Private DNS not reported")) +
                    (if (link.v6) t("   ·   有 IPv6 默认路由", "   ·   IPv6 default route") else t("   ·   无 IPv6 默认路由", "   ·   No IPv6 default route")))
                if (link.dns.any { ':' in it } && !link.v6) Hint(t("有 IPv6 DNS 地址，请检查其专用路由。", "Check for a specific route to the IPv6 resolver."))
                answers[link.iface]?.let { Text(it) }
                TextButton(enabled = probing.isEmpty(), onClick = {
                    probing = link.iface
                    scope.launch {
                        try { answers[link.iface] = withContext(Dispatchers.IO) { dnsTest(context, link, t) } }
                        finally { probing = "" }
                    }
                }) { Text(if (probing == link.iface) t("检测中…", "Testing…") else t("检测解析", "Test DNS")) }
            }
        }
    }
    if (confirmRefresh) AlertDialog(onDismissRequest = { confirmRefresh = false },
        title = { Text(t("重新应用当前规则？", "Reapply current rules?")) },
        text = { Text(t("将按当前网络重新计算规则并重启本次 Root 会话。现有连接会中断。", "This restarts the active Root session with the current link policy and interrupts connections.")) },
        confirmButton = {
            TextButton(onClick = {
                confirmRefresh = false
                note = if (RootDaemonService.requestRuleRefresh()) t("已请求重新应用。", "Refresh requested.")
                    else t("会话已变更，请重新检查。", "Session changed. Check again.")
            }) { Text(t("重新应用", "Reapply")) }
        },
        dismissButton = { TextButton(onClick = { confirmRefresh = false }) { Text(t("取消", "Cancel")) } })
    confirm?.let { receipt ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(t("确认清理残留？", "Repair verified rules?")) },
            text = { Text(t("清理前会重新检查守护进程和规则指纹。此操作可能中断已有连接。", "The daemon and rule fingerprint will be checked again. Connections may be interrupted.")) },
            confirmButton = { TextButton(onClick = { confirm = null; inspect(receipt) }) { Text(t("清理", "Repair")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(t("取消", "Cancel")) } })
    }
}
