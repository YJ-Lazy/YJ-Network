// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.routing

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.BoxService
import io.nekohasekai.sfa.bg.RootDaemonService
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.routing.*
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal class Labels(private val chinese: Boolean) {
    operator fun invoke(zh: String, en: String) = if (chinese) zh else en
    fun via(value: String) = when (value) {
        "@direct" -> this("直连", "Direct")
        "@reject" -> this("阻断", "Reject")
        else -> value
    }
    fun channel(value: String) = when (value) {
        "always" -> this("默认场景", "Base")
        "auto" -> this("跟随系统", "System")
        "block" -> this("阻断", "Block")
        "dual" -> this("双 Wi-Fi 在线", "Dual Wi-Fi")
        "wifi" -> "Wi-Fi"
        "wifi2" -> this("副 Wi-Fi", "Secondary Wi-Fi")
        "ethernet" -> this("以太网", "Ethernet")
        "cell" -> this("移动数据", "Mobile")
        else -> value.removePrefix("if:").replace("sim:", "SIM #").replace("ssid:", "Wi-Fi · ")
    }
    fun target(value: String) = if (value.startsWith("host/")) this("热点  ", "Hotspot  ") + value.drop(5)
        else value.substringAfter('/') + (if (value.startsWith("0/")) "" else " · U" + value.substringBefore('/'))
}

@Composable
internal fun NetworkEntry(nav: NavController, enhanced: Boolean = false) {
    @Suppress("DEPRECATION") val t = Labels(LocalConfiguration.current.locale.language == "zh")
    val title = if (enhanced) t("强化分流", "Enhanced routing") else t("网络分流与诊断", "Network routing")
    val summary = if (enhanced) t("按黑白名单筛选应用，批量指定出口", "Batch routes within the active app list") else t("分应用出口、网络拓扑、流量与修复", "App routes, topology, usage and repair")
    val openRoutes: () -> Unit = { nav.navigate(if (enhanced) "tools/enhanced_routes" else "tools/network_routes") }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable(onClick = openRoutes),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(summary, style = MaterialTheme.typography.bodySmall)
            }
            Text("›", style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
internal fun Panel(title: String, body: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            body()
        }
    }
}

@Composable
internal fun Hint(message: String) {
    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Choices(values: List<String>, selection: String, title: (String) -> String, pick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value ->
            FilterChip(selected = selection == value, onClick = { pick(value) }, label = { Text(title(value)) })
        }
    }
}

@Composable
private fun Toggle(title: String, value: Boolean, enabled: Boolean, changed: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = changed, enabled = enabled)
    }
}

private data class Workspace(val name: String, val book: RouteBook, val other: RouteBook, val tags: List<String>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RouteScreen(nav: NavController, status: Status, enhanced: Boolean = false) {
    val capture = CaptureScope.current()
    val context = LocalContext.current
    @Suppress("DEPRECATION") val t = Labels(LocalConfiguration.current.locale.language == "zh")
    val root = ServiceMode.isRoot(Settings.rootMode)
    val profile = Settings.selectedProfile
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf("rules") }
    val tabs = linkedMapOf("rules" to t("分流", "Rules"), "map" to t("拓扑", "Paths"),
        "usage" to t("统计", "Usage"), "check" to t("诊断", "Diagnostics"))
    var workspace by remember(profile, root) { mutableStateOf<Workspace?>(null) }
    var book by remember(profile, root) { mutableStateOf(RouteBook()) }
    var problem by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var env by remember { mutableStateOf(Environment()) }
    val runningEnv by LinkMonitor.network.collectAsState()
    val current = runningEnv ?: env
    val remote by RemoteControlManager.remoteServer.collectAsState()
    val stopped = status == Status.Stopped && !RootDaemonService.managing && !BoxService.managing
    val editable = stopped && remote == null && !saving && workspace != null
    val title = if (enhanced) t("强化分流", "Enhanced routing") else t("网络分流与诊断", "Network routing")
    OverrideTopBar {
        TopAppBar(title = { Text(title) }, navigationIcon = {
            IconButton(onClick = { nav.navigateUp() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.content_description_back))
            }
        })
    }
    LaunchedEffect(profile, root) {
        problem = ""
        try {
            val value = withContext(Dispatchers.IO) {
                val selected = ProfileManager.get(profile) ?: return@withContext null
                val content = JSONObject(File(selected.typed.path).readText())
                Workspace(selected.name, RouteStore.raw(context, profile, root, enhanced), RouteStore.raw(context, profile, root, !enhanced), RouteCompiler(content).tags.sorted())
            }
            workspace = value
            if (value != null) book = value.book
            else problem = t("先选择一个配置。", "Select a profile first.")
        } catch (_: Exception) { problem = t("无法读取当前配置。", "Cannot read this profile.") }
    }
    LaunchedEffect(tab, book.entries) {
        while (true) {
            env = withContext(Dispatchers.IO) {
                runCatching { Channels.read(context, needSsid = book.entries.any { it.whenOn.startsWith("ssid:") }) }
                    .getOrDefault(Environment())
            }
            delay(4000)
        }
    }
    Column(Modifier.fillMaxSize().padding(LocalScaffoldPadding.current).padding(horizontal = 16.dp)) {
        if (!enhanced) Choices(tabs.keys.toList(), tab, { tabs.getValue(it) }) { tab = it }
        if (remote != null) {
            Text(t("请先返回本机服务。", "Switch back to the local service."))
            return@Column
        }
        when (tab) {
            "map" -> Topology(t, current, book, status)
            "usage" -> Statistics(t)
            "check" -> Diagnostics(t, current, stopped)
            else -> {
                val preview = workspace?.other?.let { other ->
                    if (enhanced) combineRoutes(other, book, capture) else combineRoutes(book, other, capture)
                }
                val active = if (root && preview != null) RoutePolicy.decide(preview, current) else emptyList()
                val dirty = workspace?.book?.let { it != book } == true
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)) {
                    item {
                        Panel((if (root) ServiceMode.daemonMode(Settings.rootMode).uppercase() else "VPN") +
                            "   ·   " + (workspace?.name ?: "—")) {
                            if (enhanced) {
                                Hint(when {
                                    !capture.enabled -> t("请先在设置中开启分应用代理。强化规则已暂停。", "Enable per-app proxy in Settings. Enhanced rules are paused.")
                                    capture.include -> t("白名单 · 仅已勾选应用可参与", "Allowlist · selected apps only")
                                    else -> t("黑名单 · 仅未勾选应用可参与", "Blocklist · unselected apps only")
                                })
                                Toggle(t("启用强化分流", "Enable enhanced routing"), book.enabled, editable && (capture.enabled || book.enabled)) {
                                    book = book.copy(enabled = it)
                                }
                                Hint(t("同一应用和场景优先使用强化规则。场景优先于默认规则。网络及订阅优先级沿用普通分流设置。",
                                    "Enhanced rules win for the same app and scene. Scenes precede defaults. Network and subscription preferences are shared."))
                            } else {
                            Toggle(t("启用当前配置的分流", "Enable rules for this profile"), book.enabled, editable) {
                                book = book.copy(enabled = it)
                            }
                            Hint(t("只修改运行时副本。先匹配场景，再匹配默认规则，同类自上而下。原分应用黑白名单仍决定接管范围。",
                                "Runtime only. Scenes first, then base rules, top to bottom. Existing include/exclude lists still control capture."))
                            Toggle(t("优先于普通订阅路由", "Prioritize over normal routes"), book.preferAssignments, editable) {
                                book = book.copy(preferAssignments = it)
                            }
                            Hint(t("默认放在兜底规则之前。开启后仍保留 DNS、嗅探、拒绝和局域网规则的优先级。",
                                "By default rules precede the catch-all. Priority keeps DNS, sniffing, rejection and private-IP rules first."))
                            if (root) {
                                Toggle(t("保持移动数据可用", "Keep mobile data available"), book.keepCell, editable) {
                                    book = book.copy(keepCell = it)
                                }
                                if (book.keepCell) {
                                    Hint(t("只在分流启用且服务存活时请求，可能消耗流量。副卡并发取决于设备。", "Requests a cellular network while enabled. Data charges and device limits apply."))
                                    if (Build.VERSION.SDK_INT >= 30) {
                                        var sim by remember(book.keepSim) { mutableStateOf(book.keepSim?.toString().orEmpty()) }
                                        OutlinedTextField(sim, { value ->
                                            if (value.length <= 9 && value.all { it in '0'..'9' }) {
                                                sim = value
                                                book = book.copy(keepSim = value.toIntOrNull())
                                            }
                                        }, Modifier.fillMaxWidth(), enabled = editable, singleLine = true,
                                            label = { Text(t("SIM 订阅 ID，留空为默认卡", "Subscription ID, blank for default")) })
                                    }
                                }
                                Toggle(t("记录网卡流量（30 天）", "Record interface usage (30 days)"), book.trackInterfaces, editable) {
                                    book = book.copy(trackInterfaces = it)
                                }
                                Hint(t("支持 Root TUN、TProxy、eBPF。网络切换时会重建受影响的会话，连接可能中断。阻断仅对核心已接管且命中规则的连接生效。",
                                    "Root TUN, TProxy and eBPF. Link changes may restart the session. Blocking only covers captured, matching traffic."))
                            }
                            }
                            if (!stopped) Hint(t("停止服务后可编辑。", "Stop the service to edit."))
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((if (enhanced) t("应用规则", "App rules") else t("应用与设备", "Apps and clients")) + "  ·  " + book.entries.size,
                                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(onClick = { editing = -1 }, enabled = editable && (!enhanced || capture.enabled)) { Text(t("添加", "Add")) }
                        }
                    }
                    if (book.entries.isEmpty()) item {
                        Hint(if (enhanced) t("可搜索、多选。保存时替换同应用、同场景的强化规则。", "Multi-select replaces enhanced rules for the same app and scene.") else if (root) t("可为每个应用、分身或热点 IP 选择出口和备用链路。",
                            "Choose an outbound and backup link per app, work profile or hotspot IP.")
                        else t("VPN 按包名匹配应用，支持 Wi-Fi、指定 SSID 和移动数据场景。", "VPN uses package names, Wi-Fi, SSID and mobile conditions."))
                    }
                    itemsIndexed(book.entries) { index, entry ->
                        val paused = !entry.hotspot && (enhanced || capture.enabled) && !capture.accepts(entry.target)
                        val hit = active.firstOrNull { it.rule == entry }
                        Panel(t.target(entry.target)) {
                            if (paused) Hint(t("名单范围外 · 已暂停", "Outside capture range · paused"))
                            Text(t.channel(entry.whenOn) + "   ·   " + t.via(entry.via))
                            if (root && entry.via != "@reject") Hint(t.channel(entry.primary) +
                                (if (entry.primary == "auto") "" else "  →  " + t.channel(entry.backup)))
                            if (!paused && hit != null) Text(t("预计匹配  ", "Preview  ") + when {
                                hit.blocked -> t.via("@reject")
                                else -> (hit.iface ?: t.channel("auto")) + if (hit.fallback) t("（备用）", " (backup)") else ""
                            }, color = MaterialTheme.colorScheme.primary)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = entry.enabled, enabled = editable, onCheckedChange = { enabled ->
                                    book = book.copy(entries = book.entries.toMutableList().apply { set(index, entry.copy(enabled = enabled)) })
                                })
                                TextButton(enabled = editable && !paused, onClick = { editing = index }) { Text(t("编辑", "Edit")) }
                                if (index > 0) TextButton(enabled = editable, onClick = {
                                    book = book.copy(entries = book.entries.toMutableList().apply { add(index - 1, removeAt(index)) })
                                }) { Text(t("上移", "Up")) }
                                TextButton(enabled = editable, onClick = {
                                    book = book.copy(entries = book.entries.filterIndexed { i, _ -> i != index })
                                }) { Text(t("删除", "Delete")) }
                            }
                        }
                    }
                }
                if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (dirty) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { workspace?.let { book = it.book }; problem = "" }, enabled = editable) {
                        Text(t("撤销", "Reset"))
                    }
                    Button(enabled = editable, modifier = Modifier.weight(1f), onClick = {
                        val snapshot = book
                        saving = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val effective = RouteStore.preview(context, profile, root, enhanced, snapshot)
                                    if (effective.enabled) {
                                        val selected = requireNotNull(ProfileManager.get(profile))
                                        val raw = File(selected.typed.path).readText()
                                        val config = JSONObject(raw)
                                        if (root) {
                                            RuntimeRules.root(context, config, Settings.rootMode, "preview",
                                                Settings.rootHotspotInterfaces.split(Regex("[,\\s]+")).filter { it.isNotBlank() },
                                                effective, current)
                                        } else RoutePolicy.validate(effective, false, RouteCompiler(config).tags)
                                    }
                                    check(!RootDaemonService.managing && !BoxService.managing)
                                    RouteStore.save(context, profile, root, snapshot, enhanced)
                                }
                                workspace = workspace?.copy(book = snapshot)
                                problem = ""
                            } catch (e: Exception) {
                                problem = t("未保存，请检查配置或应用接管范围。", "Not saved. Check capture policy and profile. ") +
                                    (e as? IllegalArgumentException)?.message.orEmpty().take(110)
                            } finally { saving = false }
                        }
                    }) { Text(t("保存，下次启动生效", "Save for next start")) }
                }
            }
        }
    }
    val index = editing
    if (index != null && editable) {
        RouteEditor(t, book.entries.getOrNull(index), root, workspace?.tags.orEmpty(), current, if (enhanced) workspace?.other?.keepSim else book.keepSim,
            capture = if (enhanced) capture else null, dismiss = { editing = null }) { items ->
            val next = book.entries.toMutableList()
            if (index < 0) {
                if (enhanced) {
                    val keys = items.map { it.target to it.whenOn }.toSet()
                    next.removeAll { (it.target to it.whenOn) in keys }
                }
                next.addAll(items)
            } else next[index] = items.single()
            book = book.copy(entries = next)
            editing = null
            problem = ""
        }
    }
}
