// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.os.Build
import com.topjohnwu.superuser.Shell
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The daemon may outlive the APK and its Binder. Never guess ownership from a mode or a PID. */
internal object RootSessionControl {
    sealed interface Result {
        data class Active(val mode: String, val phase: String, val token: String) : Result
        data object Idle : Result
        data object Closed : Result
        data object Unverified : Result
        data object Unknown : Result
    }

    private val lock = Mutex()
    private val token = Regex("""[1-9][0-9]{0,9}\.[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}""")
    private val phases = setOf("validating", "acquiring", "starting", "applying-rules", "running",
        "stopping", "stopped", "failed", "paused")

    internal fun parse(line: String, success: Boolean, stopping: Boolean): Result {
        if (line == "unverified" || line == "changed") return Result.Unverified
        if (!success) return Result.Unknown
        if (stopping) return if (line == "closed") Result.Closed else Result.Unknown
        if (line == "idle") return Result.Idle
        val parts = line.split(' ')
        if (parts.size != 4 || parts[0] != "active" || !ServiceMode.isRoot("root_" + parts[1]) ||
            parts[2] !in phases || !token.matches(parts[3])) return Result.Unknown
        return Result.Active(parts[1], parts[2], parts[3])
    }

    suspend fun inspect(): Result = execute(null)

    suspend fun close(session: Result.Active): Result = execute(session)

    private suspend fun execute(session: Result.Active?): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            if (Build.VERSION.SDK_INT < 26 || android.os.Process.myUid() / 100000 != 0) return@withLock Result.Unknown
            if (session != null && (!token.matches(session.token) || RootDaemonService.managing)) {
                return@withLock Result.Unverified
            }
            val binary = File(Application.application.applicationInfo.nativeLibraryDir, "libyjcontrol.so")
            if (!binary.canExecute() || '\'' in binary.path) return@withLock Result.Unknown
            val action = if (session == null) "status" else "stop " + session.token
            try {
                val response = Shell.cmd("'" + binary.absolutePath + "' " + action).exec()
                parse(response.out.singleOrNull().orEmpty(), response.isSuccess, session != null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Result.Unknown
            }
        }
    }

    /** Only invoked after the installer has verified the update. */
    suspend fun prepareForUpdate() = withContext(Dispatchers.IO) {
        val app = Application.application
        val reason = app.getString(R.string.yj_update_stop_failed)
        val managed = RootDaemonService.managing
        val root = managed || ServiceMode.isRoot(Settings.serviceMode) || ServiceMode.isRoot(Settings.rootMode)
        val local = BoxService.managing
        if (managed || local) {
            BoxService.stop()
            check(withTimeoutOrNull(50_000L) {
                while (RootDaemonService.managing || BoxService.managing) delay(150L)
                true
            } == true) { reason }
            if (managed) check(!RootDaemonService.cleanupFailed) { reason }
        }
        if (Build.VERSION.SDK_INT >= 26 && (root || RootClient.rootGranted)) {
            // Never request a new Root grant from a background update worker.
            check(RootClient.rootGranted) { reason }
            when (val state = inspect()) {
                Result.Idle -> Unit
                is Result.Active -> check(close(state) == Result.Closed) { reason }
                Result.Unverified -> check(!root) { reason }
                else -> error(reason)
            }
        }
        check(!RootDaemonService.managing && !BoxService.managing) { reason }
    }
}
