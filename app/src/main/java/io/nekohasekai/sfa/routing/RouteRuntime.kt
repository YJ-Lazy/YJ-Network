// SPDX-License-Identifier: GPL-3.0
@file:Suppress("DEPRECATION")
package io.nekohasekai.sfa.routing

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TelephonyNetworkSpecifier
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import com.topjohnwu.superuser.Shell
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.bg.RootAppUids
import io.nekohasekai.sfa.constant.ServiceMode
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

internal data class CaptureScope(val enabled: Boolean, val include: Boolean, val packages: Set<String>) {
    fun accepts(target: String): Boolean =
        enabled && !target.startsWith("host/") &&
            ((target.startsWith("0/") && target.substringAfter('/') in packages) == include)

    companion object {
        fun current() = CaptureScope(Settings.perAppProxyEnabled,
            Settings.getEffectivePerAppProxyMode() == Settings.PER_APP_PROXY_INCLUDE,
            Settings.getEffectivePerAppProxyList().toSet())
    }
}

internal fun combineRoutes(base: RouteBook, extra: RouteBook, scope: CaptureScope): RouteBook {
    val first = if (extra.enabled) extra.entries.filter { it.enabled && scope.accepts(it.target) } else emptyList()
    val overrides = first.map { it.target to it.whenOn }.toSet()
    val remaining = if (!base.enabled) emptyList() else base.entries.filter {
        it.enabled && (!scope.enabled || it.hotspot || scope.accepts(it.target)) &&
            (it.target to it.whenOn) !in overrides
    }
    return base.copy(enabled = first.isNotEmpty() || remaining.isNotEmpty(),
        keepCell = base.enabled && base.keepCell, entries = first + remaining)
}

internal object RouteStore {
    private fun file(context: Context, id: Long, root: Boolean, enhanced: Boolean = false) =
        AtomicFile(File(context.noBackupFilesDir, (if (enhanced) "enhanced-$id-" else "routes-$id-") + (if (root) "root" else "vpn") + ".json"))

    @Synchronized
    fun read(context: Context, id: Long, root: Boolean): RouteBook {
        return preview(context, id, root, false, raw(context, id, root, false))
    }

    @Synchronized
    fun preview(context: Context, id: Long, root: Boolean, enhanced: Boolean, draft: RouteBook): RouteBook {
        val base = if (enhanced) raw(context, id, root, false) else draft
        val extra = if (enhanced) draft else raw(context, id, root, true)
        return combineRoutes(base, extra, CaptureScope.current())
    }

    @Synchronized
    fun raw(context: Context, id: Long, root: Boolean, enhanced: Boolean): RouteBook {
        val f = file(context, id, root, enhanced)
        return try {
            RouteBook.decode(f.readFully().toString(Charsets.UTF_8))
        } catch (e: java.io.FileNotFoundException) {
            if (f.baseFile.exists()) throw e
            RouteBook()
        }
    }

    @Synchronized
    fun save(context: Context, id: Long, root: Boolean, book: RouteBook, enhanced: Boolean = false) {
        require(id > 0 && id == Settings.selectedProfile) { "Select the profile again" }
        write(file(context, id, root, enhanced), book.encode())
    }

    fun write(file: AtomicFile, json: String) {
        val stream = file.startWrite()
        try {
            stream.write(json.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }

    @Synchronized
    fun remove(context: Context, id: Long) {
        file(context, id, true).delete()
        file(context, id, false).delete()
        file(context, id, true, true).delete()
        file(context, id, false, true).delete()
    }
}

internal object Channels {
    const val USERS = "pm list users"
    private val userPattern = Regex("""UserInfo\{([0-9]{1,5}):""")
    private val packagePattern = Regex("""^package:([a-zA-Z0-9_.]+)\s+uid:([0-9]+)$""")

    fun devices(interfaces: Set<String>): List<String> {
        if (interfaces.isEmpty()) return emptyList()
        return Shell.cmd("ip -4 neigh show").exec().out.mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            parts.firstOrNull()?.takeIf {
                RoutePolicy.validHost(it) && parts.getOrNull(1) == "dev" && parts.getOrNull(2).orEmpty() in interfaces &&
                    parts.last() !in setOf("FAILED", "INCOMPLETE")
            }
        }.distinct().sorted()
    }

    fun secondaryIds(): List<Int> = Shell.cmd(USERS).exec().out.mapNotNull {
        userPattern.find(it)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { user -> user in 1..21473 }
    }.distinct()

    fun secondaryApps(user: Int): Map<String, Int> {
        require(user in 1..21473)
        return Shell.cmd("cmd package list packages -U --user $user").exec().out.mapNotNull {
            val match = packagePattern.matchEntire(it.trim()) ?: return@mapNotNull null
            val uid = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            if (uid / 100000 != user || uid % 100000 < 10000) return@mapNotNull null
            "$user/" + match.groupValues[1] to uid
        }.toMap()
    }

    fun read(context: Context, requested: Network? = null, requestedSim: Int? = null, needSsid: Boolean = false): Environment {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val main = if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else null
        val links = cm.allNetworks.mapNotNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
            val props = cm.getLinkProperties(network) ?: return@mapNotNull null
            val iface = props.interfaceName ?: return@mapNotNull null
            if (iface in setOf("syj0", "lo") || !iface.matches(Regex("[a-zA-Z0-9_.-]{1,15}"))) return@mapNotNull null
            val type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> return@mapNotNull null
            }
            val sim = if (type != "cell") null else if (network == requested && requestedSim != null) requestedSim
            else runCatching {
                (if (Build.VERSION.SDK_INT >= 30)
                        (caps.networkSpecifier as? TelephonyNetworkSpecifier)?.subscriptionId else null)
                    ?: (if (network == main && Build.VERSION.SDK_INT >= 24)
                        android.telephony.SubscriptionManager.getDefaultDataSubscriptionId() else null)
            }.getOrNull()?.takeIf { it >= 0 }
            Link(iface, type,
                props.routes.any { it.isDefaultRoute } &&
                    (Build.VERSION.SDK_INT < 23 || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)),
                network == main, sim, props.dnsServers.mapNotNull { it.hostAddress },
                props.routes.any { it.isDefaultRoute && it.destination.address is java.net.Inet6Address },
                Build.VERSION.SDK_INT >= 28 && props.isPrivateDnsActive,
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        }.distinctBy { it.iface }.sortedWith(compareByDescending<Link> { it.main }.thenBy { it.iface })
        val ssid = if (!needSsid) null else runCatching {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .connectionInfo?.ssid?.removeSurrounding("\"")?.takeUnless { it == "<unknown ssid>" || it.isBlank() }
        }.getOrNull()
        return Environment(links, ssid)
    }
}

internal object RuntimeRules {
    fun vpn(context: Context, profile: Long, content: String): String {
        val routed = applyVpnRoutes(context, profile, content)
        if (!Settings.awavenueEnabled) return routed
        return JSONObject(routed).also { Awavenue.install(context, it) }.toString()
    }

    private fun applyVpnRoutes(context: Context, profile: Long, content: String): String {
        if (Settings.serviceMode != ServiceMode.VPN) return content
        val book = RouteStore.read(context, profile, false)
        if (!book.enabled) return content
        val config = JSONObject(content)
        val inbounds = config.getJSONArray("inbounds")
        val tunnel = (0 until inbounds.length()).map { inbounds.getJSONObject(it) }
            .singleOrNull { it.optString("type") == "tun" } ?: error("Per-app routing requires one VPN TUN")
        val tag = tunnel.optString("tag").ifBlank {
            require((0 until inbounds.length()).none { inbounds.getJSONObject(it).optString("tag") == "yj-vpn-in" })
            tunnel.put("tag", "yj-vpn-in")
            "yj-vpn-in"
        }
        require(book.entries.none { it.enabled && it.name == context.packageName })
        checkAccess(book)
        RouteCompiler(config).install(book, Environment(), false, tag, emptyMap())
        return config.toString()
    }

    private fun checkAccess(book: RouteBook) {
        if (!Settings.perAppProxyEnabled) return
        val include = Settings.getEffectivePerAppProxyMode() == Settings.PER_APP_PROXY_INCLUDE
        val packages = Settings.getEffectivePerAppProxyList()
        book.entries.filter { it.enabled && !it.hotspot }.forEach {
            require((it.user == 0 && it.name in packages) == include) { "Outside capture policy: " + it.name }
        }
    }

    suspend fun root(
        context: Context, config: JSONObject, mode: String, inbound: String,
        shared: List<String>, book: RouteBook, env: Environment,
        apps: RootAppUids = RootAppUids.forContext(context),
    ): Map<String, String> {
        if (!book.enabled || book.entries.none { it.enabled }) return emptyMap()
        require(mode in setOf(ServiceMode.ROOT_TUN, ServiceMode.ROOT_TPROXY, ServiceMode.ROOT_EBPF)) {
            "Per-source rules require TUN, TProxy or eBPF. SOCKS bridges lose the original application."
        }
        val compiler = RouteCompiler(config)
        RoutePolicy.validate(book, true, compiler.tags)
        checkAccess(book)
        val secondary = mutableMapOf<Int, Map<String, Int>>()
        val uids = mutableMapOf<String, Int>()
        book.entries.filter { it.enabled }.forEach { rule ->
            if (rule.hotspot) {
                require(shared.isNotEmpty()) { "Select hotspot interfaces before configuring clients" }
            } else {
                val user = requireNotNull(rule.user)
                // Explicit rules can be deny rules. Never silently remove them.
                val uid = if (user == 0) apps.resolve(rule.name)
                else secondary.getOrPut(user) { Channels.secondaryApps(user) }[rule.target]
                require(uid != null && uid / 100000 == user && uid % 100000 >= 10000 &&
                    uid != Process.myUid() && rule.name != context.packageName) {
                    context.getString(R.string.yj_root_route_app_unavailable, rule.target)
                }
                uids[rule.target] = uid
            }
        }
        compiler.install(book, env, true, inbound, uids)
        return compiler.outputs
    }
}

/** Bound to the lifetime of the foreground Root service. No polling while it is stopped. */
internal class LinkMonitor(private val context: Context, val book: RouteBook) : AutoCloseable {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()
    private val changedAt = AtomicLong(-1L)
    private var lastCheck = 0L
    private var lastApply = 0L
    private var lastSample = 0L
    @Volatile private var requested: Network? = null
    private val useSsid = book.enabled && book.entries.any { it.enabled && it.whenOn.startsWith("ssid:") }
    private val dynamic = book.enabled && book.entries.any { it.enabled && (it.primary != "auto" || it.whenOn != "always") }

    companion object {
        val outputs = MutableStateFlow<Map<String, String>>(emptyMap())
        val applied = MutableStateFlow<List<Decision>>(emptyList())
        val requestError = MutableStateFlow(false)
        val refreshError = MutableStateFlow(false)
        val network = MutableStateFlow<Environment?>(null)
    }

    private fun changed() { changedAt.set(SystemClock.elapsedRealtime()) }

    fun start(): Environment {
        requestError.value = false
        if (dynamic || book.trackInterfaces || book.enabled && book.keepCell) {
            val observer = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = changed()
                override fun onLost(network: Network) = changed()
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = changed()
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = changed()
            }
            cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), observer)
            callbacks.add(observer)
        }
        if (book.enabled && book.keepCell) {
            runCatching {
                val builder = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val sim = book.keepSim
                if (sim != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        builder.setNetworkSpecifier(TelephonyNetworkSpecifier.Builder().setSubscriptionId(sim).build())
                    } else {
                        // Never substitute the default SIM for an explicit subscription.
                        requestError.value = true
                        return@runCatching
                    }
                }
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { requested = network; changed() }
                    override fun onLost(network: Network) { if (requested == network) requested = null; changed() }
                    override fun onUnavailable() { requestError.value = true; changed() }
                }
                cm.requestNetwork(builder.build(), callback)
                callbacks.add(callback)
            }.onFailure { requestError.value = true }
        }
        return if (callbacks.isEmpty()) Environment() else snapshot()
    }

    private fun snapshot(): Environment = Channels.read(context, requested, book.keepSim, useSsid)
        .also { network.value = it }

    fun activated(env: Environment, tags: Map<String, String>) {
        refreshError.value = false
        outputs.value = tags
        applied.value = RoutePolicy.decide(book, env)
        lastApply = SystemClock.elapsedRealtime()
        changed()
    }

    /** Ignore duplicate Android events. Give a route handover time to settle before restarting. */
    fun next(force: Boolean = false): Environment? {
        if (force) return if (callbacks.isEmpty()) Environment() else runCatching { snapshot() }
            .onFailure { refreshError.value = true }.getOrNull()
        if (callbacks.isEmpty()) return null
        val now = SystemClock.elapsedRealtime()
        if (book.trackInterfaces && now - lastSample >= 60_000L) {
            lastSample = now
            runCatching { TrafficHistory.sample(context) }
        }
        val changed = changedAt.get()
        if (changed >= 0 && now - changed < 2200 && now - lastCheck < 15000) return null
        if ((changed < 0 && now - lastCheck < 15000) || now - lastApply < 5000) return null
        lastCheck = now
        changedAt.compareAndSet(changed, -1L)
        val current = runCatching { snapshot() }.getOrNull() ?: return null
        if (!dynamic || RoutePolicy.decide(book, current) == applied.value) return null
        return current
    }

    override fun close() {
        callbacks.forEach { runCatching { cm.unregisterNetworkCallback(it) } }
        callbacks.clear()
        if (book.trackInterfaces) runCatching { TrafficHistory.sample(context, end = true) }
        network.value = null
        refreshError.value = false
        requestError.value = false
        applied.value = emptyList()
        outputs.value = emptyMap()
    }
}
