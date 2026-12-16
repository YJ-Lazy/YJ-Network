// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import android.os.Process
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** One implementation is shipped in both the APK and the independent module. */
internal object RouteGuard {
    data class Audit(
        val state: String, val tunPresent: Boolean, val core: Int, val tun: Int,
        val tproxy: Int, val dns: Int, val v4: Int, val v6: Int, val receipt: String?,
    ) {
        fun summary() = "network=$state syj0=$tunPresent core=$core tunChains=$tun " +
            "tproxyChains=$tproxy dnsIndicators=$dns ip4Rules=$v4 ip6Rules=$v6"
    }

    fun parse(line: String): Audit? {
        val fields = line.trim().split(' ')
        if (fields.size != 9 || fields[0] !in setOf("empty", "residue", "matched", "unknown")) return null
        val numbers = fields.subList(1, 8).map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
        if (numbers[0] > 1 || numbers[1] > 2) return null
        val receipt = fields[8].takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        if (fields[0] == "residue") {
            if (receipt == null || numbers[0] != 0 || numbers[1] != 0) return null
        } else if (fields[8] != "none") return null
        return Audit(fields[0], numbers[0] == 1, numbers[1], numbers[2], numbers[3],
            numbers[4], numbers[5], numbers[6], receipt)
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    // The script is read from the signed APK. No files from shared storage are executed.
    private fun run(context: Context, action: String, id: String = "", port: String = ""): String? {
        if (Process.myUid() / 100000 != 0 || android.os.Build.VERSION.SDK_INT < 26) return null
        val ctl = File(context.applicationInfo.nativeLibraryDir, "libyjcontrol.so")
        if (!ctl.canExecute()) return null
        val script = context.assets.open("yj-route-guard.sh").bufferedReader().use { it.readText() }
        val command = listOf("/system/bin/sh", "-c", script, "yj-guard", action, ctl.absolutePath, id, port)
            .joinToString(" ", transform = ::quote)
        val result = Shell.cmd(command).exec()
        return result.out.singleOrNull()?.takeIf { result.isSuccess || it == "busy" }
    }

    fun begin(context: Context, config: File) {
        val session = config.parentFile?.name?.removePrefix("session-") ?: return
        // Missing read facilities disable the receipt, not the ordinary Root backend.
        val result = runCatching { run(context, "begin", session) }.getOrNull()
        check(result != "busy") { "Network repair or inspection in progress. Retry shortly." }
    }

    fun record(context: Context, config: File) {
        runCatching {
            val session = config.parentFile?.name?.removePrefix("session-") ?: return
            val port = JSONObject(config.readText()).getJSONObject("modeOptions").optInt("transparentPort", 0)
            run(context, "record", session, port.toString())
        }
    }

    suspend fun audit(context: Context): Audit? = withContext(Dispatchers.IO) {
        runCatching { run(context, "audit")?.let(::parse) }.getOrNull()
    }

    suspend fun repair(context: Context, receipt: String): Boolean = withContext(Dispatchers.IO) {
        if (!receipt.matches(Regex("[0-9a-f]{64}")) || RootDaemonService.managing || BoxService.managing) {
            return@withContext false
        }
        runCatching { run(context, "clean", receipt) == "cleaned" }.getOrDefault(false)
    }
}
