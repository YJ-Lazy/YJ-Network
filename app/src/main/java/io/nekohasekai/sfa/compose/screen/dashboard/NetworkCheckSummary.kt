// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.dashboard

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.LatencyBand
import io.nekohasekai.sfa.bg.NetworkCheckState
import io.nekohasekai.sfa.bg.Reading
import io.nekohasekai.sfa.bg.latencyBand
import io.nekohasekai.sfa.bg.valueOrNull
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun NetworkCheckSummary(
    state: NetworkCheckState,
    onRefresh: () -> Unit,
    onOpenNetworkQuality: (String) -> Unit,
    onOpenStun: (String) -> Unit,
) {
    var showDetails by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val palette = LocalStatusColors.current
    val latency = state.quality.valueOrNull
    val stun = state.stun.valueOrNull
    val (grade, tint) = when (latency?.let(::latencyBand)) {
        LatencyBand.Good -> R.string.yj_quality_good to palette.good
        LatencyBand.Fair -> R.string.yj_quality_fair to palette.medium
        LatencyBand.Poor -> R.string.yj_quality_poor to palette.bad
        null -> R.string.network_quality to colors.onSurfaceVariant
    }
    val dueAt = state.dueAt
    val idle = if (dueAt != null) {
        fun remaining() = (dueAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val left by produceState(remaining(), dueAt) {
            value = remaining()
            while (value > 0L) {
                delay(minOf(1_000L, value))
                value = remaining()
            }
        }
        if (left > 0L) stringResource(R.string.yj_check_countdown, (left + 999) / 1000)
        else stringResource(R.string.yj_check_running)
    } else {
        stringResource(R.string.yj_check_idle)
    }
    val qualityText = latency?.let { "$it ms" } ?: readingLabel(state.quality, idle)
    val stunText = stun?.let { "${it.latencyMs} ms" } ?: readingLabel(state.stun, idle)

    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.yj_check_details)) { showDetails = true }
                .heightIn(min = 48.dp).padding(start = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (dueAt != null) {
                    CheckChip(Icons.Outlined.NetworkCheck, stringResource(R.string.network_quality) + " · STUN", colors.primary)
                    CheckChip(null, idle, colors.onSurfaceVariant)
                } else {
                    CheckChip(Icons.Outlined.NetworkCheck, stringResource(grade) + "  " + qualityText, tint)
                    CheckChip(Icons.Outlined.SwapHoriz, "STUN  $stunText", colors.onSurfaceVariant)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
        IconButton(onClick = onRefresh, enabled = !state.running) {
            if (state.running) CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Refresh, stringResource(R.string.yj_check_again), tint = colors.primary)
        }
    }

    if (showDetails) {
        ModalBottomSheet(onDismissRequest = { showDetails = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.yj_check_details), style = MaterialTheme.typography.titleLarge)
                CheckField(R.string.tool_outbound, if (state.outbound.isBlank()) stringResource(R.string.tool_default_outbound) else state.outbound)
                CheckField(R.string.network_quality_idle_latency, qualityText)
                Text(
                    stringResource(R.string.yj_check_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                HorizontalDivider()
                CheckField(R.string.stun_external_address, stun?.address ?: stunText)
                if (stun != null) {
                    CheckField(R.string.stun_latency, stunText)
                    if (stun.natSupported) {
                        CheckField(R.string.stun_nat_mapping, if (stun.mapping > 0) Libbox.formatNATMapping(stun.mapping) else "—")
                        CheckField(R.string.stun_nat_filtering, if (stun.filtering > 0) Libbox.formatNATFiltering(stun.filtering) else "—")
                    } else {
                        CheckField(R.string.stun_nat_type_detection, stringResource(R.string.stun_nat_not_supported))
                    }
                }
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        showDetails = false
                        onOpenNetworkQuality(state.outbound)
                    }) { Text(stringResource(R.string.yj_full_quality)) }
                    TextButton(onClick = {
                        showDetails = false
                        onOpenStun(state.outbound)
                    }) { Text(stringResource(R.string.stun_test)) }
                    TextButton(onClick = onRefresh, enabled = !state.running) {
                        Text(stringResource(R.string.yj_check_again))
                    }
                }
            }
        }
    }
}

@Composable
private fun readingLabel(reading: Reading<*>, idle: String): String = when (reading) {
    Reading.Running -> stringResource(R.string.yj_check_running)
    Reading.Failed -> stringResource(R.string.yj_check_failed)
    Reading.TimedOut -> stringResource(R.string.yj_check_timeout)
    else -> idle
}

@Composable
private fun CheckChip(icon: ImageVector?, text: String, tint: Color) {
    Row(
        Modifier.background(tint.copy(alpha = 0.14f), CircleShape).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CheckField(label: Int, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
