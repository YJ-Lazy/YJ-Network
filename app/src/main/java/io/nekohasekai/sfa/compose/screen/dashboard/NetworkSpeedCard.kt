package io.nekohasekai.sfa.compose.screen.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compose.LineChart

@Composable
internal fun NetworkSpeedCard(state: DashboardUiState, directions: List<CardGroup>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Speed, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.yj_network_speed), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                if (directions.size == 2 && maxWidth >= 284.dp * scale) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        directions.forEach { TrafficTile(state, it, Modifier.weight(1f)) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        directions.forEach { TrafficTile(state, it, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrafficTile(state: DashboardUiState, direction: CardGroup, modifier: Modifier) {
    val upload = direction == CardGroup.UploadTraffic
    val colors = MaterialTheme.colorScheme
    val tint = if (upload) colors.secondary else colors.primary
    val rate = if (upload) state.uplink else state.downlink
    val total = if (upload) state.uplinkTotal else state.downlinkTotal
    val samples = if (upload) state.uplinkHistory else state.downlinkHistory
    val unitStart = rate.indexOfFirst { it.isLetter() }.takeIf { it > 0 } ?: rate.length
    Surface(
        color = colors.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier,
    ) {
        Column {
            Column(Modifier.padding(start = 12.dp, end = 10.dp, top = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(if (upload) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                        null, Modifier.size(16.dp), tint = tint)
                    Text(
                        stringResource(if (upload) R.string.upload else R.string.download),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildAnnotatedString {
                        append(rate.take(unitStart).trimEnd())
                        if (unitStart < rate.length) {
                            withStyle(SpanStyle(fontSize = 12.sp, color = colors.onSurfaceVariant)) {
                                append(" " + rate.substring(unitStart))
                            }
                        }
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(stringResource(R.string.yj_traffic_total, total),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            LineChart(
                data = samples,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                lineColor = tint,
                gridColor = Color.Transparent,
                animate = false,
                smooth = true,
            )
        }
    }
}
