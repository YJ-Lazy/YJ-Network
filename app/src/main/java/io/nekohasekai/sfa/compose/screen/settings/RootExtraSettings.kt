// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.RootDaemonService
import io.nekohasekai.sfa.bg.RootExtraActions
import io.nekohasekai.sfa.bg.ServiceKeepAlive
import io.nekohasekai.sfa.bg.parseRootHotspotInterfaces
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RootExtraSettings(mode: String, status: Status) {
    if (!ServiceMode.isRoot(mode)) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var sleepSupport by remember { mutableStateOf(Settings.rootSleepSupport) }
    var schedule by remember { mutableStateOf(Settings.rootScheduleEnabled) }
    var start by remember { mutableStateOf(Settings.rootStartCron) }
    var stop by remember { mutableStateOf(Settings.rootStopCron) }
    var interfaces by remember { mutableStateOf(Settings.rootHotspotInterfaces) }
    var boot by remember { mutableStateOf(Settings.rootBootEnabled) }
    var enhance by remember { mutableStateOf(Settings.rootDnsEnhancement) }
    val stopped = status == Status.Stopped && !busy
    val dnsSupported = mode == ServiceMode.ROOT_TPROXY || mode == ServiceMode.ROOT_TUN2SOCKS ||
        (mode == ServiceMode.ROOT_BPF2SOCKS && Build.VERSION.SDK_INT >= 30)
    val saved = stringResource(R.string.yj_root_saved)
    val scheduleValid = !schedule || (listOf(start, stop).all {
        it.trim().split(Regex("\\s+")).size == 5 && it.matches(Regex("[0-9*/,\\-\\s]+"))
    } && start.trim() != stop.trim())
    val hotspotValid = parseRootHotspotInterfaces(interfaces) != null
    val dirty = sleepSupport != Settings.rootSleepSupport ||
        schedule != Settings.rootScheduleEnabled || start.trim() != Settings.rootStartCron ||
        stop.trim() != Settings.rootStopCron || interfaces.trim() != Settings.rootHotspotInterfaces ||
        enhance != Settings.rootDnsEnhancement

    fun runAction(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { info = e.message ?: e.javaClass.simpleName }
            finally { busy = false }
        }
    }

    Text(
        stringResource(R.string.yj_root_extra),
        modifier = Modifier.padding(start = 32.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        val inset = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        if (status != Status.Stopped) {
            Text(
                stringResource(R.string.yj_service_locked),
                modifier = inset.padding(top = 14.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (Build.VERSION.SDK_INT >= 33) {
            RootSwitchRow(R.string.yj_sleep_support, sleepSupport, stopped, R.string.yj_sleep_help) {
                sleepSupport = it
            }
        }
        RootSwitchRow(R.string.yj_schedule, schedule, stopped) { schedule = it }
        if (schedule) {
            OutlinedTextField(
                start, { start = it }, inset.padding(top = 4.dp),
                label = { Text(stringResource(R.string.yj_start_cron)) },
                enabled = stopped, singleLine = true, shape = RoundedCornerShape(12.dp),
                isError = !scheduleValid,
            )
            OutlinedTextField(
                stop, { stop = it }, inset.padding(top = 10.dp),
                label = { Text(stringResource(R.string.yj_stop_cron)) },
                enabled = stopped, singleLine = true, shape = RoundedCornerShape(12.dp),
                isError = !scheduleValid,
            )
            Text(
                stringResource(R.string.yj_schedule_help),
                modifier = inset.padding(top = 6.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (scheduleValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
        HorizontalDivider(inset)
        if (status == Status.Stopped) {
            OutlinedTextField(
                interfaces, { interfaces = it }, inset.padding(top = 16.dp, bottom = 12.dp),
                label = { Text(stringResource(R.string.yj_hotspot)) },
                enabled = stopped, singleLine = true, shape = RoundedCornerShape(12.dp),
                supportingText = { Text(stringResource(R.string.yj_hotspot_help)) },
                isError = !hotspotValid,
            )
        } else {
            ListItem(
                headlineContent = { Text(stringResource(R.string.yj_hotspot)) },
                supportingContent = { Text(if (interfaces.isBlank()) stringResource(R.string.yj_hotspot_off) else interfaces) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        HorizontalDivider(inset)
        RootSwitchRow(
            R.string.yj_dns_enhance, enhance && dnsSupported, stopped && dnsSupported,
            if (dnsSupported) R.string.yj_dns_help else R.string.yj_dns_unsupported,
        ) { enhance = it }
        if (status == Status.Stopped) {
            Button(modifier = inset.padding(vertical = 8.dp), enabled = stopped && scheduleValid && hotspotValid && dirty, onClick = {
                runAction {
                    withContext(Dispatchers.IO) {
                        Settings.rootSleepSupport = sleepSupport
                        Settings.rootScheduleEnabled = schedule
                        Settings.rootStartCron = start.trim()
                        Settings.rootStopCron = stop.trim()
                        Settings.rootHotspotInterfaces = interfaces.trim()
                        Settings.rootDnsEnhancement = enhance
                        Settings.dataStore.flush()
                    }
                    info = saved
                }
            }) { Text(stringResource(R.string.yj_root_save)) }
            if (schedule) {
                TextButton(modifier = inset, enabled = stopped && !dirty && scheduleValid && hotspotValid, onClick = {
                    try {
                        ContextCompat.startForegroundService(context, Intent(context, RootDaemonService::class.java)
                            .putExtra(RootDaemonService.EXTRA_MONITOR, true))
                    } catch (e: Exception) { info = e.message ?: e.javaClass.simpleName }
                }) { Text(stringResource(R.string.yj_schedule_monitor)) }
            }
        }
        HorizontalDivider(inset)
        RootSwitchRow(R.string.yj_root_boot, boot, stopped, R.string.yj_boot_help) { value ->
            runAction {
                RootExtraActions.setBoot(context, value)
                boot = value
                info = saved
            }
        }
    }
    info?.let { message ->
        AlertDialog(onDismissRequest = { info = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { info = null }) { Text(stringResource(android.R.string.ok)) } })
    }
}

@Composable
private fun RootSwitchRow(
    label: Int,
    checked: Boolean,
    enabled: Boolean,
    help: Int? = null,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        headlineContent = { Text(stringResource(label)) },
        supportingContent = if (help == null) null else {
            { Text(stringResource(help), style = MaterialTheme.typography.bodySmall) }
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
internal fun EnhanceSettings(status: Status) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(ServiceKeepAlive.enabled(context)) }
    var confirm by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val stopped = status == Status.Stopped && !busy
    val reboot = stringResource(R.string.yj_root_module_reboot)

    fun runAction(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { info = e.message ?: e.javaClass.simpleName }
            finally { busy = false }
        }
    }

    Text("YJ-Network Enhance", modifier = Modifier.padding(start = 32.dp, top = 8.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.yj_keep_alive)) },
            supportingContent = {
                Text(stringResource(if (status == Status.Stopped) R.string.yj_keep_alive_help else R.string.yj_keep_alive_stop))
            },
            trailingContent = { Switch(checked = enabled, enabled = stopped, onCheckedChange = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.toggleable(value = enabled, enabled = stopped, role = Role.Switch) { checked ->
                runAction {
                    ServiceKeepAlive.setEnabled(context, checked)
                    enabled = checked
                }
            },
        )
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            TextButton(enabled = !busy, onClick = { runAction {
                val policy = RootExtraActions.keepAlivePolicy(context)
                val recovery = context.getString(
                    if (policy == null) R.string.yj_keep_alive_missing else R.string.yj_keep_alive_available,
                )
                info = recovery + "\n\n" + RootExtraActions.inspectEnhancement(context)
            } }) {
                Text(stringResource(R.string.yj_module_status))
            }
            TextButton(enabled = stopped, onClick = { confirm = true }) {
                Text(stringResource(R.string.yj_module_install))
            }
        }
    }
    if (confirm) {
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.yj_module_install)) },
            text = { Text(stringResource(R.string.yj_module_confirm)) },
            confirmButton = { TextButton(onClick = {
                confirm = false
                runAction { RootExtraActions.installEnhancement(context); info = reboot }
            }) { Text(stringResource(R.string.yj_module_install)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
    info?.let { message ->
        AlertDialog(onDismissRequest = { info = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { info = null }) { Text(stringResource(android.R.string.ok)) } })
    }
}
