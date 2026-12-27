// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.RootClient
import io.nekohasekai.sfa.bg.RootDaemonService
import io.nekohasekai.sfa.bg.RootSessionControl
import io.nekohasekai.sfa.bg.RootSessionControl.Result
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.launch

/** Recovery is separate from the normal service toggle: an old Binder cannot be reattached. */
@Composable
internal fun RootSessionPanel(
    status: Status,
    dashboard: Boolean = false,
    overview: @Composable () -> Unit = {},
) {
    if (Build.VERSION.SDK_INT < 26 || status != Status.Stopped || android.os.Process.myUid() / 100000 != 0) {
        overview()
        return
    }
    var result by remember { mutableStateOf<Result?>(null) }
    var confirming by remember { mutableStateOf<Result.Active?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun query(stop: Result.Active? = null) {
        if (busy || RootDaemonService.managing) return
        busy = true
        confirming = null
        scope.launch {
            try {
                result = if (stop == null) RootSessionControl.inspect() else RootSessionControl.close(stop)
            } finally {
                busy = false
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // Do not prompt ordinary VPN users for Root. Manual inspection is always available in Settings.
        if (RootClient.rootGranted && confirming == null) query()
    }
    val session = result as? Result.Active
    if (dashboard && session == null) {
        overview()
        return
    }
    val message = when {
        busy -> stringResource(R.string.yj_session_wait)
        session != null -> {
            val phase = when (session.phase) {
                "running" -> R.string.status_started
                "stopped", "paused" -> R.string.yj_schedule_standby
                "stopping" -> R.string.status_stopping
                "failed" -> R.string.error_title
                else -> R.string.status_starting
            }
            stringResource(R.string.yj_session_found, session.mode.uppercase(), stringResource(phase))
        }
        result == Result.Idle -> stringResource(R.string.yj_session_idle)
        result == Result.Closed -> stringResource(R.string.yj_session_closed)
        result == Result.Unverified -> stringResource(R.string.yj_session_changed)
        result == Result.Unknown -> stringResource(R.string.yj_session_error)
        else -> stringResource(R.string.yj_session_hint)
    }
    val inset = if (dashboard) Modifier else Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)
    Card(modifier = Modifier.fillMaxWidth().then(inset)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.yj_session_title), style = MaterialTheme.typography.titleMedium)
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session != null && session.phase != "stopping") {
                    Button(enabled = !busy, onClick = { confirming = session }) {
                        Text(stringResource(R.string.yj_session_stop))
                    }
                }
                TextButton(enabled = !busy, onClick = { query() }) { Text(stringResource(R.string.yj_session_check)) }
            }
        }
    }
    confirming?.let { selected ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.yj_session_stop)) },
            text = { Text(stringResource(R.string.yj_session_confirm, selected.mode.uppercase())) },
            confirmButton = { TextButton(onClick = { query(selected) }) { Text(stringResource(R.string.stop)) } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
