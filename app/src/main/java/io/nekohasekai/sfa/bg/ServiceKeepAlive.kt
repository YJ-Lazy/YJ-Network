// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.app.Service
import android.content.Context
import android.os.SystemClock
import io.nekohasekai.sfa.R

/**
 * Only Android can request recovery (a null start intent). Consume the last successful
 * session before starting any backend. A failed startup cannot authorize another one.
 */
internal class ServiceKeepAlive(private val service: Service) {
    companion object {
        private const val ENABLED = "enabled"
        private const val SESSION = "service"
        private const val ELIGIBLE_AT = "eligibleAt"
        private const val MONITOR = "monitor"

        // A sticky restart has to return its mode before Room has initialized. Keep
        // this small, device-local session outside the app's database backup.
        private fun prefs(context: Context) = context.getSharedPreferences("yj_service_recovery", Context.MODE_PRIVATE)

        fun enabled(context: Context) = context.packageName == KeepAlivePolicy.PACKAGE &&
            prefs(context).getBoolean(ENABLED, false)

        suspend fun setEnabled(context: Context, enabled: Boolean) {
            if (enabled) checkNotNull(RootExtraActions.keepAlivePolicy(context)) {
                context.getString(R.string.yj_keep_alive_missing)
            }
            prefs(context).edit().clear().putBoolean(ENABLED, enabled).apply()
        }
    }

    private val store by lazy { prefs(service) }
    private val component get() = service.javaClass.name
    private var recovering = false
    private var cooldown = 0L
    private var armed = false
    var restoreMonitor = false
        private set
    var startMode = Service.START_NOT_STICKY
        private set

    fun begin(restarting: Boolean): Boolean {
        val active = enabled(service)
        recovering = restarting
        restoreMonitor = restarting && store.getBoolean(MONITOR, false)
        val allowed = !restarting || KeepAlivePolicy.canResume(
            active, component, store.getString(SESSION, null),
            store.getLong(ELIGIBLE_AT, -1), SystemClock.elapsedRealtime(),
        )
        stop()
        if (!allowed) return false
        if (active) startMode = Service.START_STICKY
        return true
    }

    suspend fun verifyRecovery() {
        if (!recovering) return
        val policy = checkNotNull(RootExtraActions.keepAlivePolicy(service)) {
            service.getString(R.string.yj_keep_alive_missing)
        }
        cooldown = policy.cooldownMillis
    }

    fun running(monitor: Boolean = false) {
        if (startMode != Service.START_STICKY || !enabled(service)) return
        val edit = store.edit().putString(SESSION, component).putBoolean(MONITOR, monitor)
        if (!armed) {
            edit.putLong(ELIGIBLE_AT, SystemClock.elapsedRealtime() + if (recovering) cooldown else 0L)
            armed = true
        }
        edit.apply()
    }

    fun stop() {
        startMode = Service.START_NOT_STICKY
        armed = false
        if (store.getString(SESSION, null) == component) {
            store.edit().remove(SESSION).remove(ELIGIBLE_AT).remove(MONITOR).apply()
        }
    }
}
