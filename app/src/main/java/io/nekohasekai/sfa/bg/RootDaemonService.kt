// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.constant.Action
import io.nekohasekai.sfa.constant.Alert
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.database.ProfileManager
import io.nekohasekai.sfa.database.Settings
import io.nekohasekai.sfa.utils.CommandTarget
import io.nekohasekai.sfa.routing.Environment
import io.nekohasekai.sfa.routing.LinkMonitor
import io.nekohasekai.sfa.routing.RouteStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Local foreground service controlling the upstream privileged supervisor.
 * Root modes keep the normal SFA service/status and command client UI.
 */
class RootDaemonService : Service() {
    companion object {
        const val EXTRA_MONITOR = "syj_monitor"
        const val EXTRA_BOOT = "syj_boot"
        internal const val EXTRA_DNS_RETRY = "yj_dns_retry"
        internal fun dnsRetryTarget(mode: String, profileId: Long) = "$mode/$profileId"
        @Volatile internal var managing = false
            private set
        @Volatile internal var cleanupFailed = false
            private set
        private val phaseState = MutableStateFlow("")
        val phase = phaseState.asStateFlow()
        private val reapply = AtomicBoolean(false)
        fun requestRuleRefresh(): Boolean = managing && phaseState.value == "running" &&
            reapply.compareAndSet(false, true)
    }
    private val tileOwner = Any()
    private val status = MutableLiveData(Status.Stopped)
    private val keepAlive = ServiceKeepAlive(this)
    private lateinit var binder: ServiceBinder
    private lateinit var notification: ServiceNotification
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private val stopRequested = AtomicBoolean(false)
    private val owner = Binder()
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Action.SERVICE_CLOSE) requestStop()
        }
    }

    override fun onCreate() {
        super.onCreate()
        status.observeForever { state ->
            quickTileState.publish(tileOwner, state, phaseState.value)
        }
        binder = ServiceBinder(status)
        notification = ServiceNotification(status, this)
        ContextCompat.registerReceiver(this, receiver, IntentFilter(Action.SERVICE_CLOSE), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (worker?.isActive == true || status.value != Status.Stopped) return keepAlive.startMode
        if (!keepAlive.begin(restarting = intent == null)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        managing = true
        cleanupFailed = false
        reapply.set(false)
        stopRequested.set(false)
        status.value = Status.Starting
        notification.show(getString(R.string.app_name), R.string.status_starting)
        val boot = intent?.getBooleanExtra(EXTRA_BOOT, false) == true
        val monitor = keepAlive.restoreMonitor || intent?.getBooleanExtra(EXTRA_MONITOR, false) == true
        val retry = intent?.getStringExtra(EXTRA_DNS_RETRY)
        worker = scope.launch { runBackend(boot, monitor, retry) }
        return keepAlive.startMode
    }


    /**
     * The supervisor can report its child as running before the core has
     * finished post-start inbound setup (notably TUN auto-redirect/iptables).
     * Treat connection-refused during that window as transient; immediately
     * closing the supervisor here would kill the in-flight iptables command.
     */
    private suspend fun awaitRootCoreApi(target: io.nekohasekai.sfa.database.RemoteServer, session: IRootDaemonSession): Boolean {
        var lastError: Exception? = null
        var lastStatusCheck = 0L
        val ready = withTimeoutOrNull(60_000) {
            while (true) {
                if (stopRequested.get()) return@withTimeoutOrNull false
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastStatusCheck == 0L || now - lastStatusCheck >= 1000L) {
                    val phase = withContext(Dispatchers.IO) { session.status.orEmpty() }
                    if (phase.startsWith("failed") || phase == "stopped") {
                        throw IOException("Root supervisor ended while waiting for core API: " + phase)
                    }
                    lastStatusCheck = now
                }
                val connected = try {
                    withContext(Dispatchers.IO) {
                        val client = Libbox.newStandaloneRemoteCommandClient(CommandTarget.libboxOptions(target))
                        try {
                            client.startedAt > 0
                        } finally {
                            runCatching { client.disconnect() }
                        }
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastError = error
                    false
                }
                if (connected) return@withTimeoutOrNull true
                delay(250)
            }
            false
        } ?: false
        if (stopRequested.get()) return false
        if (!ready) {
            val detail = lastError?.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            throw IOException("Root core API did not become ready within 60 seconds$detail", lastError)
        }
        return true
    }

    private fun requestStop() {
        if (status.value == Status.Stopped || status.value == Status.Stopping) return
        keepAlive.stop()
        notification.closeMeter()
        stopRequested.set(true)
        localNetworkChecks.disconnected(this)
        status.value = Status.Stopping
        // Do not cancel an in-flight Binder start: keep the returned session
        // and perform the supervisor's normal owned-resource cleanup.
    }

    private fun notifySkippedApps(prepared: RootDaemonConfig.Prepared, boot: Boolean) {
        // Only a successfully activated configuration can acknowledge or clear the notice.
        // An unattended boot must not consume the next interactive notification.
        runCatching {
            val fingerprint = RootAppUids.noticeUpdate(
                Settings.lastSkippedAppsFingerprint, prepared.skippedAppsFingerprint, boot,
            ) ?: return
            if (fingerprint.isNotEmpty()) {
                Toast.makeText(
                    this,
                    getString(R.string.yj_root_stale_apps, prepared.skippedApps),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            Settings.lastSkippedAppsFingerprint = fingerprint
        }
    }

    private suspend fun runBackend(boot: Boolean, requestedMonitor: Boolean, dnsRetry: String?) {
        // A retry is scoped to this foreground service start, including route handovers.
        val skipDns = dnsRetry != null
        var enhancementRequested = false
        var observedResident = false
        var session: IRootDaemonSession? = null
        var diagnosticsDir: File? = null
        var targetSet = false
        var failure: String? = null
        var links: LinkMonitor? = null
        var environment = Environment()
        var original = ""
        var mode = ""
        var profileId = -1L
        var rejectedEnvironment: Environment? = null
        var stage = "prepare configuration"
        try {
            var prepared = withContext(Dispatchers.IO) {
                Settings.dataStore.initialize()
                keepAlive.verifyRecovery()
                if (boot) {
                    check(Settings.rootBootEnabled && ServiceMode.isRoot(Settings.rootMode)) { "Root boot disabled" }
                    Settings.rebuildServiceMode()
                }
                check(Build.VERSION.SDK_INT >= 26) { "Root modes require Android 8 or newer" }
                check(ServiceMode.isRoot(Settings.serviceMode)) { "Select a Root mode first" }
                check(Application.connectivity.allNetworks.none {
                    Application.connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }) { "Stop other VPN services before starting Root mode" }
                check(RootClient.checkRootAvailable()) { "Root permission not available" }
                val profile = ProfileManager.get(Settings.selectedProfile) ?: error("No profile selected")
                val content = File(profile.typed.path).readText()
                check(content.isNotBlank()) { "Empty profile" }
                original = content
                mode = Settings.serviceMode
                profileId = profile.id
                if (skipDns) {
                    check(!boot && !requestedMonitor && !Settings.rootScheduleEnabled &&
                        dnsRetry == dnsRetryTarget(mode, profileId) &&
                        Settings.rootMode == mode) { getString(R.string.yj_dns_target_changed) }
                }
                val book = RouteStore.read(this@RootDaemonService, profile.id, true)
                val watcher = LinkMonitor(this@RootDaemonService, book)
                links = watcher
                environment = watcher.start()
                RootDaemonConfig.prepare(
                    this@RootDaemonService, mode, content, book, environment, skipDnsEnhancement = skipDns,
                ).also { prepared ->
                    val request = org.json.JSONObject(prepared.daemonConfig.readText()).optJSONObject("dnsEnhancement")
                    if (request != null) {
                        RootExtraActions.requireOwnEnhancement(this@RootDaemonService)
                        enhancementRequested = true
                    }
                }
            }
            diagnosticsDir = prepared.daemonConfig.parentFile
            withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "prepared") }
            if (stopRequested.get()) return
            val scheduled = Settings.rootScheduleEnabled
            val monitor = requestedMonitor || (boot && scheduled)
            check(!monitor || scheduled) { "Enable scheduled control before entering standby" }
            stage = "start Root supervisor"
            withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "supervisor_start") }
            session = withContext(Dispatchers.IO) {
                RouteGuard.begin(this@RootDaemonService, prepared.daemonConfig)
                RootClient.bindService().startRootBackend(prepared.daemonConfig.absolutePath, owner, monitor)
            }
            val watcher = checkNotNull(links)
            var active = checkNotNull(session) { "Root backend returned no session" }
            stage = "read Root supervisor status"
            var last = ""
            var transitionSince = android.os.SystemClock.elapsedRealtime()
            while (!stopRequested.get()) {
                val current = withContext(Dispatchers.IO) {
                    active.status?.takeIf { it.isNotBlank() && it != "null" }
                        ?: throw IOException("Root supervisor returned an empty Binder status")
                }
                check(!current.isNullOrBlank() && current != "null") { "Root supervisor returned an empty status" }
                // A verified module shutdown may have completed outside the app.
                if (current == "exited" || stopRequested.get()) break
                if (current != last) {
                    if (observedResident && current !in listOf("running", "paused", "stopped")) {
                        // A scheduled supervisor remains bound between active periods.
                        quickTileState.publish(tileOwner, if (current == "stopping") Status.Stopping else Status.Starting)
                    }
                    if (current != "running") {
                        notification.closeMeter()
                        reapply.set(false)
                        localNetworkChecks.disconnected(this)
                    }
                    withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "phase_" + current) }
                    if (current == "running" || current == "paused" || (current == "stopped" && scheduled)) {
                        if (current == "running") {
                            if (!targetSet) {
                                stage = "connect Root core API"
                                withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "core_api_wait") }
                                if (!awaitRootCoreApi(prepared.target, active) || stopRequested.get()) break
                                // The core is usable. Do not hold the tile behind the
                                // rule snapshot, which may take seconds on some devices.
                                quickTileState.publish(tileOwner, Status.Started, current)
                                withContext(Dispatchers.IO) { RootDiagnostics.record(diagnosticsDir, "core_api_ready") }
                                withContext(Dispatchers.IO) {
                                    RouteGuard.record(this@RootDaemonService, prepared.daemonConfig)
                                }
                                if (stopRequested.get()) break
                                watcher.activated(environment, prepared.outputs)
                                notifySkippedApps(prepared, boot)
                                CommandTarget.setRootServer(prepared.target)
                                targetSet = true
                                stage = "read Root supervisor status"
                            }
                        } else if (targetSet) {
                            withContext(Dispatchers.IO) { CommandTarget.setRootServer(null) }
                            targetSet = false
                        }
                        if (stopRequested.get()) break
                        phaseState.value = current
                        status.value = Status.Started // Resident supervisor stays stoppable.
                        Settings.startedByUser = true
                        keepAlive.running(monitor = scheduled && current != "running")
                        runCatching { notification.close() }
                        notification.show(getString(R.string.app_name) + " · " + prepared.mode.uppercase(),
                            if (current == "running") R.string.status_started else R.string.yj_schedule_standby)
                        if (current == "running" && !stopRequested.get()) {
                            localNetworkChecks.connected(this, LibboxNetworkProbes(prepared.target), Settings.dashboardAutoCheck)
                            notification.start(prepared.mode, prepared.daemonConfig.parentFile!!.name.removePrefix("session-"))
                        }
                        observedResident = true
                        transitionSince = android.os.SystemClock.elapsedRealtime()
                    } else {
                        check(current in listOf("validating", "acquiring", "starting", "applying-rules", "stopping")) {
                            "Root backend: $current"
                        }
                        if (last in listOf("running", "paused", "stopped")) transitionSince = android.os.SystemClock.elapsedRealtime()
                        phaseState.value = current
                        if (!observedResident) status.value = Status.Starting
                    }
                    last = current
                }
                if (current !in listOf("running", "paused", "stopped")) {
                    check(android.os.SystemClock.elapsedRealtime() - transitionSince < 65_000) { "Root transition timed out: $current" }
                }
                if (current == "running" && targetSet && !stopRequested.get()) {
                    val refresh = reapply.getAndSet(false)
                    val next = withContext(Dispatchers.IO) { watcher.next(refresh) }
                    if (next != null && (refresh || next != rejectedEnvironment) &&
                        profileId == Settings.selectedProfile && mode == Settings.serviceMode) {
                        // Build a fresh private copy before touching the live session. Never
                        // run two supervisors or turn scheduled standby into a manual start.
                        stage = "re-evaluate network routes"
                        val candidate = try {
                            withContext(Dispatchers.IO) {
                                RootDaemonConfig.prepare(
                                    this@RootDaemonService, mode, original, watcher.book, next, skipDnsEnhancement = skipDns,
                                )
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Invalid candidates (e.g. a removed app) must not tear down
                            // a working session. Retry on a new link or manual request.
                            rejectedEnvironment = next
                            LinkMonitor.refreshError.value = true
                            stage = "read Root supervisor status"
                            delay(750)
                            continue
                        }
                        rejectedEnvironment = null
                        if (stopRequested.get() || withContext(Dispatchers.IO) { active.status } != "running" ||
                            stopRequested.get() || profileId != Settings.selectedProfile || mode != Settings.serviceMode) {
                            withContext(Dispatchers.IO) { candidate.discardRuntimeCopy() }
                            if (stopRequested.get()) break
                            continue
                        }
                        localNetworkChecks.disconnected(this)
                        phaseState.value = "starting"
                        reapply.set(false)
                        status.value = Status.Starting
                        runCatching { notification.close() }
                        notification.show(getString(R.string.app_name), R.string.status_starting)
                        withContext(Dispatchers.IO) {
                            CommandTarget.setRootServer(null)
                            try {
                                active.close()
                                prepared.discardRuntimeCopy()
                                check(RouteGuard.audit(this@RootDaemonService)?.state != "residue") {
                                    "Previous session left verified rules. See Network routing > Diagnostics."
                                }
                            } catch (error: Exception) {
                                candidate.discardRuntimeCopy()
                                cleanupFailed = true
                                throw error
                            }
                        }
                        session = null
                        targetSet = false
                        if (stopRequested.get()) {
                            withContext(Dispatchers.IO) { candidate.discardRuntimeCopy() }
                            break
                        }
                        environment = next
                        prepared = candidate
                        diagnosticsDir = candidate.daemonConfig.parentFile
                        session = withContext(Dispatchers.IO) {
                            check(Application.connectivity.allNetworks.none {
                                Application.connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                            }) { "Stop other VPN services before starting Root mode" }
                            RouteGuard.begin(this@RootDaemonService, candidate.daemonConfig)
                            if (stopRequested.get()) {
                                candidate.discardRuntimeCopy()
                                return@withContext null
                            }
                            RootClient.bindService().startRootBackend(candidate.daemonConfig.absolutePath, owner, false)
                        }
                        if (stopRequested.get()) break
                        active = checkNotNull(session)
                        last = ""
                        transitionSince = android.os.SystemClock.elapsedRealtime()
                        observedResident = false
                        stage = "read Root supervisor status"
                        continue
                    }
                }
                delay(750)
            }
        } catch (e: Exception) {
            if (!stopRequested.get()) {
                failure = stage + ": " + (e.message?.takeIf { it.isNotBlank() && it != "null" } ?: e.javaClass.simpleName)
                Log.e("RootBackend", "Root service error", e)
            }
        } finally {
            localNetworkChecks.disconnected(this)
            withContext(NonCancellable) {
                keepAlive.stop()
                status.value = Status.Stopping
                withContext(Dispatchers.IO) {
                    if (failure != null) RootDiagnostics.record(diagnosticsDir, "service_failed")
                    if (stopRequested.get()) RootDiagnostics.record(diagnosticsDir, "stop_requested")
                    RootDiagnostics.record(diagnosticsDir, "shutdown_begin")
                }
                runCatching { notification.close() }
                if (targetSet) withContext(Dispatchers.IO) { runCatching { CommandTarget.setRootServer(null) } }
                val owned = session
                if (owned != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { owned.close() }
                            .onSuccess { RootDiagnostics.record(diagnosticsDir, "supervisor_exited") }
                            .onFailure {
                                cleanupFailed = true
                                RootDiagnostics.record(diagnosticsDir, "shutdown_incomplete")
                                Log.e("RootBackend", "Root cleanup failed", it)
                                val cleanupError = "Root shutdown incomplete; see Settings > Service > Root diagnostics"
                                failure = failure?.let { message -> "$message / $cleanupError" } ?: cleanupError
                            }
                    }
                }
                withContext(Dispatchers.IO) {
                    links?.close()
                    if (owned != null && !cleanupFailed) {
                        // Retire the receipt only once the kernel is clean.
                        if (RouteGuard.audit(this@RootDaemonService)?.state == "residue") {
                            cleanupFailed = true
                            RootDiagnostics.record(diagnosticsDir, "shutdown_incomplete")
                            failure = "Root rules remain. See Network routing > Diagnostics."
                        }
                    }
                }
                Settings.startedByUser = false
                withContext(Dispatchers.IO) { runCatching { Settings.dataStore.flush() } }
                failure?.let { message ->
                    // The child can report phase=failed before its log has been flushed.
                    // Read only this session after close. Never obscure cleanup failures.
                    val conflict = enhancementRequested && !cleanupFailed && !skipDns && !observedResident &&
                        (RootDiagnostics.isPrivateDnsConflict(message) || withContext(Dispatchers.IO) {
                            runCatching { RootDiagnostics.isPrivateDnsConflict(RootDiagnostics.failureHint(diagnosticsDir)) }
                                .getOrDefault(false)
                        })
                    if (conflict) {
                        val target = if (boot || requestedMonitor || Settings.rootScheduleEnabled) {
                            null
                        } else {
                            dnsRetryTarget(mode, profileId)
                        }
                        binder.broadcast { it.onServiceAlert(Alert.RootPrivateDnsConflict.ordinal, target) }
                    } else {
                        binder.broadcast { it.onServiceAlert(Alert.StartService.ordinal, message) }
                    }
                }
                phaseState.value = ""
                managing = false
                status.value = Status.Stopped
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        notification.closeMeter()
        localNetworkChecks.disconnected(this)
        stopRequested.set(true)
        if (registered) runCatching { unregisterReceiver(receiver) }
        // The worker's non-cancellable finally owns shutdown; leave it alive
        // until it has released its supervisor, then dispose of the scope.
        val current = worker
        if (current?.isActive == true) current.invokeOnCompletion { scope.cancel() }
        else scope.cancel()
        binder.close()
        super.onDestroy()
    }
}
