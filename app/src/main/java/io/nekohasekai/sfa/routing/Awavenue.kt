// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.routing

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal object Awavenue {
    private const val URL_RAW = "https://raw.githubusercontent.com/TG-Twilight/AWAvenue-Ads-Rule/main/Filters/AWAvenue-Ads-Rule-Singbox.json"
    private const val LIMIT = 2 * 1024 * 1024
    private val keys = setOf("domain", "domain_suffix", "domain_keyword", "domain_regex", "ip_cidr")
    private val host = Regex("[a-zA-Z0-9_.-]{1,253}")

    internal fun parse(text: String): JSONObject {
        val doc = JSONObject(text)
        val rules = doc.getJSONArray("rules")
        require(doc.getInt("version") == 3 && rules.length() == 1)
        val source = rules.getJSONObject(0)
        require(source.keys().asSequence().toSet() == keys)
        require(source.getJSONArray("domain").length() > 0)
        for (key in keys) {
            val values = source.getJSONArray(key)
            for (i in 0 until values.length()) {
                val value = values.get(i) as String
                when (key) {
                    "ip_cidr" -> {
                        val parts = value.removeSuffix("/32").split('.')
                        require(value.endsWith("/32") && parts.size == 4 &&
                            parts.all { (it.toIntOrNull() ?: -1) in 0..255 && it.all { c -> c in '0'..'9' } })
                    }
                    "domain_regex" -> error("Unsupported regex in upstream rules")
                    else -> require(host.matches(value) && value.contains('.') && !value.endsWith('.'))
                }
            }
        }
        return source
    }

    private fun cache(context: Context) = AtomicFile(File(context.noBackupFilesDir, "awavenue.json"))

    @Synchronized
    private fun cached(context: Context): Pair<JSONObject, Long>? = try {
        val file = cache(context)
        parse(file.readFully().toString(Charsets.UTF_8)) to file.baseFile.lastModified()
    } catch (_: Exception) { null }

    suspend fun lastUpdate(context: Context) = withContext(Dispatchers.IO) { cached(context)?.second }

    @Synchronized
    private fun save(context: Context, bytes: ByteArray): Long {
        val file = cache(context)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Throwable) {
            file.failWrite(stream)
            throw e
        }
        check(file.readFully().contentEquals(bytes))
        return file.baseFile.lastModified()
    }

    suspend fun update(context: Context) = withContext(Dispatchers.IO) {
        val http = URL(URL_RAW).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 10000
            http.readTimeout = 15000
            http.useCaches = false
            http.instanceFollowRedirects = false
            http.setRequestProperty("Cache-Control", "no-cache")
            check(http.responseCode == 200)
            val output = ByteArrayOutputStream()
            http.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(output.size() + n <= LIMIT)
                    output.write(buffer, 0, n)
                }
            }
            val bytes = output.toByteArray()
            parse(bytes.toString(Charsets.UTF_8))
            save(context, bytes)
        } finally { http.disconnect() }
    }

    fun install(context: Context, config: JSONObject) {
        val source = cached(context)?.first ?: context.assets.open("awavenue.json").bufferedReader().use { parse(it.readText()) }
        applyRules(config, source)
    }

    // Only the runtime copy is changed. Keep DNS requests independent of response IP matching.
    fun applyRules(config: JSONObject, source: JSONObject) {
        val domains = JSONObject().put("action", "reject")
        for (key in listOf("domain", "domain_suffix", "domain_keyword", "domain_regex")) {
            val values = source.getJSONArray(key)
            if (values.length() > 0) domains.put(key, values)
        }
        require(domains.length() > 1)
        val route = config.optJSONObject("route") ?: JSONObject().also { config.put("route", it) }
        val old = route.optJSONArray("rules") ?: JSONArray()
        val rules = JSONArray()
        var index = 0
        // Let the existing protocol sniffers expose hostnames before domain matching.
        while (index < old.length() && old.getJSONObject(index).optString("action") in
            setOf("sniff", "hijack-dns", "route-options")) {
            rules.put(old.get(index++))
        }
        rules.put(domains)
        val ips = source.getJSONArray("ip_cidr")
        if (ips.length() > 0) rules.put(JSONObject().put("ip_cidr", ips).put("action", "reject"))
        while (index < old.length()) rules.put(old.get(index++))
        route.put("rules", rules)

        config.optJSONObject("dns")?.let { dns ->
            val original = dns.optJSONArray("rules") ?: JSONArray()
            val updated = JSONArray().put(domains)
            for (i in 0 until original.length()) updated.put(original.get(i))
            dns.put("rules", updated)
        }
    }
}
