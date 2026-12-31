// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.routing

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import io.nekohasekai.sfa.compose.shared.AppIconCache
import io.nekohasekai.sfa.compose.shared.rememberAppIconCache
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.routing.*
import io.nekohasekai.sfa.vendor.PackageQueryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private suspend fun targets(context: Context, extras: Boolean): List<Pair<String, String>> {
    val labels = mutableMapOf<String, String>()
    val apps = mutableListOf<Pair<String, String>>()
    for (pkg in PackageQueryManager.getInstalledPackages(0)) {
        val info = pkg.applicationInfo ?: continue
        if (info.uid !in 10000..99999 || pkg.packageName == context.packageName) continue
        val name = runCatching { info.loadLabel(context.packageManager).toString() }.getOrDefault(pkg.packageName)
        labels[pkg.packageName] = name
        apps.add("0/" + pkg.packageName to name)
    }
    if (extras) {
        val extra = mutableListOf<Pair<String, String>>()
        for (user in Channels.secondaryIds()) {
            for (target in Channels.secondaryApps(user).keys) {
                val name = target.substringAfter('/')
                if (name != context.packageName) extra.add(target to ((labels[name] ?: name) + " · U$user"))
            }
        }
        val shared = Settings.rootHotspotInterfaces.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.toSet()
        val clients = Channels.devices(shared).map { "host/$it" to it }
        return clients + extra.sortedBy { it.second } + apps.sortedBy { it.second }
    }
    return apps.sortedBy { it.second }
}

@Composable
private fun RowScope.AppIdentity(t: Labels, target: String, name: String, cache: AppIconCache) {
    val packageName = target.substringAfter('/')
    val icon by produceState(cache[packageName], cache, packageName) {
        value = cache[packageName] ?: cache.load(packageName)
    }
    Box(Modifier.size(34.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
    Column(Modifier.weight(1f).padding(start = 10.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(t.target(target), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Picker(t: Labels, label: String, values: List<Pair<String, String>>, close: () -> Unit, appIcons: AppIconCache? = null, choose: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    val filtered = remember(values, search) {
        values.filter { it.first.contains(search.trim(), true) || it.second.contains(search.trim(), true) }
    }
    AlertDialog(onDismissRequest = close, title = { Text(label) }, text = {
        Column {
            OutlinedTextField(search, { search = it }, label = { Text(t("搜索", "Search")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            LazyColumn(Modifier.heightIn(max = 350.dp)) {
                if (filtered.isEmpty()) item { Text(t("无匹配结果", "No matches"), Modifier.padding(12.dp)) }
                items(filtered) { (key, title) ->
                    if (appIcons != null) {
                        Row(Modifier.fillMaxWidth().clickable { choose(key) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.runtime.key(key) { AppIdentity(t, key, title, appIcons) }
                        }
                    } else Column(Modifier.fillMaxWidth().clickable { choose(key) }.padding(vertical = 12.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        if (key.contains('/') && key != title) Hint(t.target(key))
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text(t("取消", "Cancel")) } })
}

@Composable
internal fun RouteEditor(
    t: Labels, existing: Assignment?, root: Boolean, tags: List<String>, env: Environment, requestedSim: Int?,
    capture: CaptureScope?, dismiss: () -> Unit, save: (List<Assignment>) -> Unit,
) {
    val context = LocalContext.current
    val appIcons = rememberAppIconCache()
    var target by remember { mutableStateOf(existing?.target.orEmpty()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val batch = capture != null && existing == null
    var via by remember { mutableStateOf(existing?.via ?: "@direct") }
    var primary by remember { mutableStateOf(existing?.primary ?: "auto") }
    var backup by remember { mutableStateOf(existing?.backup ?: "block") }
    var scene by remember { mutableStateOf(existing?.whenOn?.substringBefore(':') ?: "always") }
    var ssid by remember { mutableStateOf(existing?.whenOn?.substringAfter(':', "").orEmpty()) }
    var host by remember { mutableStateOf(existing?.hotspot == true) }
    var ip by remember { mutableStateOf(if (existing?.hotspot == true) existing.name else "") }
    var picker by remember { mutableStateOf("") }
    var extras by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val links = buildList {
        addAll(listOf("auto", "wifi", "wifi2", "cell", "ethernet"))
        env.links.forEach { add("if:" + it.iface); it.sim?.let { id -> add("sim:$id") } }
        if (requestedSim != null) add("sim:$requestedSim")
        if (primary != "block") add(primary)
        if (backup != "block") add(backup)
    }.distinct()
    LaunchedEffect(extras) {
        apps = null
        failed = false
        try { apps = withContext(Dispatchers.IO) { targets(context, extras).filter { capture == null || capture.accepts(it.first) } } }
        catch (_: Exception) { failed = true }
    }
    val routeTarget = if (host) "host/$ip" else target
    val valid = (capture == null || capture.accepts(target)) && (if (host) RoutePolicy.validHost(ip) else target.isNotEmpty() && !target.startsWith("host/")) &&
        (scene != "ssid" || ssid.isNotBlank()) && (via == "@reject" || primary == "auto" || primary != backup) &&
        (via in tags || via in setOf("@reject", "@direct"))
    AlertDialog(onDismissRequest = dismiss, title = { Text(t("编辑出口", "Edit route")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (root) {
                if (capture == null) Choices(listOf("app", "host"), if (host) "host" else "app",
                    { if (it == "app") t("应用", "App") else t("热点设备", "Hotspot") }) { host = it == "host" }
                TextButton(onClick = { extras = !extras }) {
                    Text(if (capture != null && !extras) t("读取分身（Root）", "Scan profiles (Root)") else if (extras) t("仅显示主用户", "Owner only") else t("读取分身与热点设备（Root）", "Scan profiles and clients (Root)"))
                }
            }
            if (batch && selected.isNotEmpty()) Hint(t("已选择 ", "Selected ") + selected.size)
            if (host) {
                OutlinedTextField(ip, { ip = it.trim() }, Modifier.fillMaxWidth(), label = { Text(t("设备内网 IPv4", "Client LAN IPv4")) },
                    singleLine = true, isError = ip.isNotBlank() && !RoutePolicy.validHost(ip))
                Hint(t("请先在服务设置指定热点接口。规则只匹配这个 IPv4，地址变化后请更新。",
                    "Set the hotspot interface in Service first. Update this IPv4 rule if the address changes."))
            }
            if (!host || extras) OutlinedButton(onClick = { picker = "apps" }, enabled = apps != null,
                modifier = Modifier.fillMaxWidth()) {
                Text(when {
                    failed -> t("无法读取应用", "Cannot read apps")
                    apps == null -> t("正在读取…", "Loading…")
                    host -> t("从在线客户端选择", "Choose connected client")
                    target.isBlank() || target.startsWith("host/") -> t("选择应用", "Select app")
                    else -> t.target(target)
                })
            }
            Text(t("匹配条件", "When"))
            Choices(listOf("always", "wifi", "cell", "ssid") + (if (root) listOf("dual") else emptyList()),
                scene, { if (it == "ssid") "SSID" else t.channel(it) }) { scene = it }
            if (scene == "ssid") {
                OutlinedTextField(ssid, { if (it.length <= 32) ssid = it }, Modifier.fillMaxWidth(),
                    label = { Text(t("Wi-Fi 名称", "Wi-Fi name")) }, singleLine = true)
                Hint(t("需要定位权限和系统定位服务，读取失败时使用默认场景。", "Location access and location services are required. The base rule applies if SSID is unavailable."))
            }
            Text(t("代理出口", "Outbound"))
            OutlinedButton(onClick = { picker = "via" }, modifier = Modifier.fillMaxWidth()) { Text(t.via(via)) }
            if (root && via != "@reject") {
                Text(t("首选网络", "Primary link"))
                Choices(links, primary, t::channel) { primary = it; if (it == backup) backup = "block" }
                if (primary != "auto") {
                    Text(t("不可用时", "If unavailable"))
                    Choices(listOf("block") + links.filterNot { it == primary }, backup, t::channel) { backup = it }
                    Hint(t("指定备用网络也离线时阻断。绑定代理组会创建独立副本。", "If a specific backup is also offline the rule rejects traffic. Bound groups get independent copies."))
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = valid, onClick = {
            save((if (batch) selected else setOf(routeTarget)).map { key -> Assignment(key, via, if (via == "@reject") "auto" else primary, backup,
                if (scene == "ssid") "ssid:$ssid" else scene, existing?.enabled ?: true) })
        }) { Text(t("确定", "Done")) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(t("取消", "Cancel")) } })
    if (picker == "apps" && batch) {
        var query by remember { mutableStateOf("") }
        var draft by remember { mutableStateOf(selected) }
        val results = apps.orEmpty().filter { it.first.contains(query.trim(), true) || it.second.contains(query.trim(), true) }
        AlertDialog(onDismissRequest = { picker = "" }, title = { Text(t("选择应用", "Choose apps") + " · " + draft.size) },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text(t("搜索名称或包名", "Name or package")) })
                    LazyColumn(Modifier.heightIn(max = 350.dp)) {
                        if (results.isEmpty()) item { Hint(t("当前名单下无匹配应用", "No eligible apps match")) }
                        items(results.distinctBy { it.first }, key = { it.first }) { (key, name) ->
                            Row(Modifier.fillMaxWidth().clickable {
                                draft = if (key in draft) draft - key else draft + key
                            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIdentity(t, key, name, appIcons)
                                Checkbox(key in draft, null, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }, confirmButton = {
                TextButton(enabled = draft.isNotEmpty(), onClick = {
                    selected = draft
                    target = draft.first()
                    picker = ""
                }) { Text(t("确定", "Done")) }
            }, dismissButton = { TextButton(onClick = { picker = "" }) { Text(t("取消", "Cancel")) } })
    } else if (picker == "apps") {
        Picker(t, if (host) t("设备", "Clients") else t("应用", "Apps"),
            apps.orEmpty().filter { it.first.startsWith("host/") == host }, { picker = "" }, appIcons = if (host) null else appIcons) {
            if (host) ip = it.substringAfter('/') else target = it
            picker = ""
        }
    } else if (picker == "via") {
        Picker(t, t("代理出口", "Outbound"), (listOf("@direct", "@reject") + tags).map { it to t.via(it) },
            { picker = "" }) { via = it; picker = "" }
    }
}
