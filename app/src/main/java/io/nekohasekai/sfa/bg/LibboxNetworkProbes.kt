// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.os.SystemClock
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkQualityProgress
import io.nekohasekai.libbox.NetworkQualityResult
import io.nekohasekai.libbox.NetworkQualityTestHandler
import io.nekohasekai.libbox.STUNTestHandler
import io.nekohasekai.libbox.STUNTestProgress
import io.nekohasekai.libbox.STUNTestResult
import io.nekohasekai.sfa.database.RemoteServer
import io.nekohasekai.sfa.utils.CommandTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal val localNetworkChecks = NetworkChecks(
    CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    SystemClock::elapsedRealtime,
)

internal class LibboxNetworkProbes(private val root: RemoteServer? = null) : NetworkProbes {
    // Bind each stream to the service that scheduled it. A remote dashboard
    // switch must never redirect these probes or disconnect a shared client.
    private suspend fun <T> withClient(block: suspend (CommandClient) -> T): T = withContext(Dispatchers.IO) {
        val client = if (root == null) Libbox.newStandaloneCommandClient()
        else Libbox.newStandaloneRemoteCommandClient(CommandTarget.libboxOptions(root))
        try {
            ensureActive()
            block(client)
        } finally {
            runCatching { client.disconnect() }
        }
    }

    override suspend fun idleLatency(outbound: String): Int? = withClient { client ->
        val result = CompletableDeferred<Int?>()
        val handler = object : NetworkQualityTestHandler {
            override fun onProgress(progress: NetworkQualityProgress?) {
                val latency = progress?.idleLatencyMs?.toInt() ?: return
                if (latency > 0) result.complete(latency)
            }

            override fun onResult(value: NetworkQualityResult?) {
                result.complete(value?.idleLatencyMs?.toInt()?.takeIf { it > 0 })
            }

            override fun onError(message: String?) {
                result.complete(null)
            }
        }
        // Stop at idle latency. Serial mode and a one-second load budget
        // bound the race with the next phase if cancellation is delayed.
        val session = client.startNetworkQualityTest(
            Libbox.NetworkQualityDefaultConfigURL, outbound, true, 1, false, handler,
        )
        try {
            result.await()
        } finally {
            // close waits for the receive loop, so never call it inside a callback.
            runCatching { session.close() }
        }
    }

    override suspend fun stun(outbound: String): StunReading? = withClient { client ->
        val result = CompletableDeferred<StunReading?>()
        val handler = object : STUNTestHandler {
            override fun onProgress(progress: STUNTestProgress?) = Unit

            override fun onResult(value: STUNTestResult?) {
                result.complete(value?.takeIf { it.externalAddr.isNotBlank() }?.let {
                    StunReading(
                        it.externalAddr,
                        it.latencyMs.toInt(),
                        it.natMapping.toInt(),
                        it.natFiltering.toInt(),
                        it.natTypeSupported,
                    )
                })
            }

            override fun onError(message: String?) {
                result.complete(null)
            }
        }
        val session = client.startSTUNTest(Libbox.STUNDefaultServer, outbound, handler)
        try {
            result.await()
        } finally {
            runCatching { session.close() }
        }
    }
}
