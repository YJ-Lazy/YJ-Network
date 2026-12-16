// SPDX-License-Identifier: GPL-3.0
@file:Suppress("DEPRECATION")
package io.nekohasekai.sfa.routing

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import com.topjohnwu.superuser.Shell
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

internal data class Usage(val down: Long = 0, val up: Long = 0) {
    val total get() = down + up
    operator fun plus(other: Usage) = Usage(down + other.down, up + other.up)
    fun since(old: Usage?) = if (old == null || down < old.down || up < old.up) Usage()
        else Usage(down - old.down, up - old.up)
}

internal data class UsageReport(
    val links: Map<String, Usage>, val apps: Map<Int, Usage>?, val partial: Boolean,
    val daily: List<Long>,
)

/** Daily physical/interface deltas and system app accounting have different scopes. Never add them. */
internal object TrafficHistory {
    private var baseline = emptyMap<String, Usage>()
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "link-days.json"))
    private fun days(context: Context) = runCatching {
        JSONObject(file(context).readFully().toString(Charsets.UTF_8))
    }.getOrElse { JSONObject() }

    fun parse(lines: List<String>): Map<String, Usage> = lines.mapNotNull { line ->
        val name = line.substringBefore(':').trim()
        val parts = line.substringAfter(':', "").trim().split(Regex("\\s+"))
        if (name == "lo" || !name.matches(Regex("[a-zA-Z0-9_.-]{1,15}"))) return@mapNotNull null
        val down = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val up = parts.getOrNull(8)?.toLongOrNull() ?: return@mapNotNull null
        if (up < 0 || down < 0) return@mapNotNull null
        name to Usage(down, up)
    }.toMap()

    fun counters(): Map<String, Usage> {
        val result = Shell.cmd("cat /proc/net/dev").exec()
        return if (result.isSuccess) parse(result.out) else emptyMap()
    }

    private fun day(row: JSONObject?): Map<String, Usage> {
        if (row == null) return emptyMap()
        return row.keys().asSequence().associateWith { key ->
            val value = row.getJSONObject(key)
            Usage(value.getLong("down"), value.getLong("up"))
        }
    }

    @Synchronized
    fun sample(context: Context, end: Boolean = false) {
        val old = baseline
        if (end) baseline = emptyMap()
        val current = counters()
        if (current.isEmpty()) return
        if (!end) baseline = current
        if (old.isEmpty()) return
        val today = LocalDate.now().toEpochDay()
        val history = days(context)
        for (key in history.keys().asSequence().toList()) {
            if ((key.toLongOrNull() ?: -1L) !in (today - 29)..today) history.remove(key)
        }
        val row = history.optJSONObject(today.toString()) ?: JSONObject()
        val totals = day(row)
        for ((iface, counter) in current) {
            val delta = counter.since(old[iface])
            if (delta.total <= 0) continue
            val sum = (totals[iface] ?: Usage()) + delta
            row.put(iface, JSONObject().put("down", sum.down).put("up", sum.up))
        }
        history.put(today.toString(), row)
        RouteStore.write(file(context), history.toString())
    }

    @Synchronized
    fun clear(context: Context) {
        baseline = emptyMap()
        file(context).delete()
    }

    fun report(context: Context, period: Int): UsageReport {
        require(period in listOf(1, 7, 30))
        val start = LocalDate.now().minusDays((period - 1).toLong())
        val history = synchronized(this) { days(context) }
        val links = mutableMapOf<String, Usage>()
        val daily = List(period) { i ->
            val row = day(history.optJSONObject((start.toEpochDay() + i).toString()))
            row.forEach { (iface, bytes) -> links[iface] = (links[iface] ?: Usage()) + bytes }
            row.filterKeys { it.startsWith("wlan") || it.startsWith("eth") ||
                it.startsWith("rmnet") || it.startsWith("ccmni") }.values.sumOf { it.total }
        }
        val from = start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        val apps = mutableMapOf<Int, Usage>()
        var sources = 0
        if (Build.VERSION.SDK_INT >= 23 && runCatching {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)) {
            val stats = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            for (type in listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                runCatching {
                    val rows = stats.querySummary(type, null, from, now) ?: return@runCatching
                    try {
                        val bucket = NetworkStats.Bucket()
                        while (rows.hasNextBucket() && rows.getNextBucket(bucket)) {
                            if (bucket.uid < 0) continue
                            val usage = Usage(bucket.rxBytes, bucket.txBytes)
                            apps[bucket.uid] = (apps[bucket.uid] ?: Usage()) + usage
                        }
                        sources++
                    } finally { rows.close() }
                }
            }
        }
        return UsageReport(links, apps.takeIf { sources > 0 }, sources < 2, daily)
    }
}
