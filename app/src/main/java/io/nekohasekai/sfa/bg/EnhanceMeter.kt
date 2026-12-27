// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.net.LocalServerSocket
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable

/** A read-only, local socket. No command input, network listener or on-disk samples. */
internal class EnhanceMeter private constructor(private val mode: String, private val id: String) :
    Closeable, CommandClient.Handler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = CommandClient(scope, CommandClient.ConnectionType.Status, this, localOnly = true)
    private val started = SystemClock.elapsedRealtime()
    private val server = LocalServerSocket("com.yjlazy.singbox.enhance.v1")
    @Volatile private var sample: MeterSample? = null
    private var lastReader = 0L
    private var stream: Job? = null
    private var closed = false

    companion object {
        fun open(mode: String, id: String): EnhanceMeter? {
            if (Process.myUid() / 100000 != 0) return null
            return try {
                EnhanceMeter(mode, id).also { it.listen() }
            } catch (_: Exception) {
                Log.w("EnhanceMeter", "Live statistics unavailable")
                null
            }
        }
    }

    private fun listen() {
        scope.launch {
            try {
                while (isActive) {
                    val connection = server.accept()
                    // A reader that times out or closes early must not stop the listener.
                    runCatching {
                        connection.use { peer ->
                            if (peer.peerCredentials.uid != 0) return@use
                            val awake = Application.powerManager.isInteractive
                            if (awake) requestStream(SystemClock.elapsedRealtime())
                            val current = if (awake) sample else null
                            val line = MeterSample.frame(mode, id, started,
                                SystemClock.elapsedRealtime(), awake, current)
                            peer.outputStream.write(line.toByteArray(Charsets.US_ASCII))
                        }
                    }
                }
            } catch (_: Exception) {
                if (isActive) Log.w("EnhanceMeter", "Live reader stopped")
            } finally {
                close()
            }
        }
    }

    // Subscribe only when the module is present. A missing or disconnected
    // module never requests su, and the notification preference is independent.
    @Synchronized
    private fun requestStream(now: Long) {
        if (closed) return
        lastReader = now
        if (stream?.isActive == true) return
        stream = scope.launch {
            while (isActive) {
                synchronized(this@EnhanceMeter) {
                    if (closed) return@launch
                    val time = SystemClock.elapsedRealtime()
                    if (time - lastReader >= 18_000L || !Application.powerManager.isInteractive) {
                        stream = null
                        client.disconnect()
                        sample = null
                        return@launch
                    }
                    if (sample?.fresh(time) != true) client.connect()
                }
                delay(6_000L)
            }
        }
    }

    override fun updateStatus(status: StatusMessage) {
        sample = MeterSample(SystemClock.elapsedRealtime(), status.trafficAvailable,
            status.uplink.toLong(), status.downlink.toLong(), status.uplinkTotal.toLong(),
            status.downlinkTotal.toLong(), status.connectionsIn.toLong(), status.connectionsOut.toLong(),
            status.memory.toLong())
    }

    override fun onDisconnected() {
        sample = null
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
        scope.cancel()
        client.disconnect()
        sample = null
    }
}
