package io.nekohasekai.sfa.compose.screen.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.localNetworkChecks
import io.nekohasekai.sfa.bg.valueOrNull
import io.nekohasekai.sfa.compose.component.UptimeText
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.Settings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val ControlShape = GenericShape { size, _ ->
    for (i in 0 until 180) {
        val angle = i * PI / 90
        val radius = size.minDimension * (0.475 + 0.023 * cos(angle * 10))
        val x = size.width / 2 + (radius * cos(angle)).toFloat()
        val y = size.height / 2 + (radius * sin(angle)).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

@Composable
internal fun ServiceOverviewCard(
    status: Status,
    standby: Boolean,
    state: DashboardUiState,
    onToggle: () -> Unit,
    onChooseProfile: () -> Unit,
    onGroups: () -> Unit,
    onConnections: () -> Unit,
    onOpenNetworkQuality: (String) -> Unit,
    onOpenStun: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val active = status == Status.Started && !standby
    val snapshot by localNetworkChecks.state.collectAsState()
    val checks = snapshot?.takeIf { active }
    val host = checks?.stun?.valueOrNull?.host
    val busy = status == Status.Starting || status == Status.Stopping
    val needsProfile = status == Status.Stopped && state.selectedProfileId == -1L
    val accent by animateColorAsState(if (active) colors.primary else colors.secondary, label = "Service tint")
    val badge = when {
        active -> LocalStatusColors.current.good
        busy || standby -> LocalStatusColors.current.medium
        else -> colors.onSurfaceVariant
    }
    val statusLabel = when (status) {
        Status.Starting -> R.string.status_starting
        Status.Started -> if (standby) R.string.yj_schedule_standby else R.string.status_started
        Status.Stopping -> R.string.status_stopping
        Status.Stopped -> R.string.status_default
    }
    val mode = when (if (status == Status.Stopped) Settings.rootMode else Settings.serviceMode) {
        ServiceMode.ROOT_TUN -> stringResource(R.string.yj_root_tun)
        ServiceMode.ROOT_EBPF -> stringResource(R.string.yj_root_ebpf)
        ServiceMode.ROOT_TPROXY -> stringResource(R.string.yj_root_tproxy)
        ServiceMode.ROOT_BPF2SOCKS -> stringResource(R.string.yj_root_bpf2socks)
        ServiceMode.ROOT_TUN2SOCKS -> stringResource(R.string.yj_root_tun2socks)
        ServiceMode.VPN -> "VPN"
        else -> stringResource(if (status == Status.Stopped) R.string.yj_auto_mode else R.string.yj_proxy_mode)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = colors.surfaceContainer,
        shadowElevation = 1.dp,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 146.dp).drawWithCache {
                    val w = size.width
                    val h = size.height
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    fun x(inset: Float) = if (rtl) inset else w - inset
                    val reach = minOf(w * 0.35f, 130.dp.toPx())
                    val wash = Path().apply {
                        moveTo(x(0f), 0f)
                        lineTo(x(reach), 0f)
                        cubicTo(x(reach * 0.80f), h * 0.33f, x(reach * 1.17f), h * 0.37f, x(reach), h * 0.66f)
                        cubicTo(x(reach * 0.80f), h * 0.98f, x(reach * 0.51f), h * 0.82f, x(0f), h)
                        close()
                    }
                    onDrawBehind { drawPath(wash, accent.copy(alpha = 0.11f)) }
                }.padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.Timeline, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        Row(
                            modifier = Modifier.background(badge.copy(alpha = 0.16f), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(7.dp).background(badge, CircleShape))
                            Text(stringResource(statusLabel), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (host != null) {
                        Text(
                            host,
                            style = if (':' in host) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                    }
                    Text(
                        state.selectedProfileName ?: stringResource(if (state.profiles.isEmpty()) R.string.no_profiles else R.string.not_selected),
                        style = if (host == null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall,
                        fontWeight = if (host == null) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(mode, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                        if (active && state.serviceStartTime != null) {
                            UptimeText(state.serviceStartTime, color = colors.onSurface)
                        }
                    }
                }
                Surface(
                    modifier = Modifier.size(74.dp),
                    shape = ControlShape,
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    shadowElevation = 4.dp,
                ) {
                    Box(
                        modifier = Modifier.clickable(
                            enabled = status != Status.Stopping && (status != Status.Stopped || !state.isLoading),
                            role = Role.Button,
                            onClick = if (needsProfile) onChooseProfile else onToggle,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(48.dp), color = colors.onPrimary, strokeWidth = 2.dp)
                        val (icon, description) = when {
                            needsProfile && state.profiles.isEmpty() -> Icons.Default.Add to R.string.add_profile
                            needsProfile -> Icons.Outlined.Folder to R.string.title_configuration
                            status == Status.Stopped -> Icons.Default.PlayArrow to R.string.action_start
                            else -> Icons.Default.Stop to R.string.stop
                        }
                        Icon(icon, stringResource(description), Modifier.size(36.dp))
                    }
                }
            }
            if (checks != null) {
                NetworkCheckSummary(checks, localNetworkChecks::refresh, onOpenNetworkQuality, onOpenStun)
            }
            if (active) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ServiceShortcut(Icons.Outlined.Cable, stringResource(R.string.title_connections),
                        state.connectionsCount, onConnections, Modifier.weight(1f))
                    if (state.hasGroups) {
                        ServiceShortcut(Icons.Outlined.Folder, stringResource(R.string.title_groups),
                            state.groupsCount, onGroups, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceShortcut(icon: ImageVector, label: String, count: Int, onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
