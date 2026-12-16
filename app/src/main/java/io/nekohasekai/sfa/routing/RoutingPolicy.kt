// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.routing

import org.json.JSONArray
import org.json.JSONObject

/** Stable app identity is Android user + package. Kernel UIDs are resolved afresh. */
internal data class Assignment(
    val target: String, // user/package, or host/<hotspot address>
    val via: String,    // @direct, @reject, or an existing outbound tag
    val primary: String = "auto",
    val backup: String = "block",
    val whenOn: String = "always",
    val enabled: Boolean = true,
) {
    val hotspot get() = target.startsWith("host/")
    val name get() = target.substringAfter('/')
    val user get() = target.substringBefore('/').toIntOrNull()
}

internal data class RouteBook(
    val enabled: Boolean = false,
    val entries: List<Assignment> = emptyList(),
    val preferAssignments: Boolean = false,
    val keepCell: Boolean = false,
    val keepSim: Int? = null,
    val trackInterfaces: Boolean = false,
) {
    fun encode(): String {
        val rules = JSONArray()
        for (rule in entries) {
            rules.put(JSONObject().put("target", rule.target).put("via", rule.via)
                .put("primary", rule.primary).put("backup", rule.backup)
                .put("scene", rule.whenOn).put("enabled", rule.enabled))
        }
        return JSONObject().put("schema", 1).put("enabled", enabled).put("rules", rules)
            .put("prefer", preferAssignments).put("cell", keepCell).put("sim", keepSim)
            .put("stats", trackInterfaces).toString()
    }

    companion object {
        fun decode(raw: String): RouteBook {
            val obj = JSONObject(raw)
            require(obj.getInt("schema") == 1)
            val rules = obj.getJSONArray("rules")
            require(rules.length() <= 512)
            return RouteBook(obj.getBoolean("enabled"), List(rules.length()) { i ->
                val r = rules.getJSONObject(i)
                Assignment(r.getString("target"), r.getString("via"), r.getString("primary"),
                    r.getString("backup"), r.getString("scene"), r.getBoolean("enabled"))
            }, obj.optBoolean("prefer"), obj.optBoolean("cell"),
                obj.optInt("sim", -1).takeIf { it >= 0 }, obj.optBoolean("stats"))
        }
    }
}

internal data class Link(
    val iface: String, val type: String, val online: Boolean,
    val main: Boolean = false, val sim: Int? = null, val dns: List<String> = emptyList(),
    val v6: Boolean = false, val privateDns: Boolean = false, val metered: Boolean = false,
)

internal data class Environment(val links: List<Link> = emptyList(), val ssid: String? = null) {
    fun resolve(key: String): Link? {
        val valid = links.filter { it.online }.sortedWith(compareByDescending<Link> { it.main }.thenBy { it.iface })
        return when {
            key.startsWith("if:") -> valid.find { it.iface == key.drop(3) }
            key.startsWith("sim:") -> valid.find { it.sim != null && it.sim.toString() == key.drop(4) }
            key == "wifi2" -> valid.filter { it.type == "wifi" }.getOrNull(1)
            else -> valid.find { it.type == key }
        }
    }

    fun matches(scene: String): Boolean = when (scene) {
        "always" -> true
        "wifi" -> resolve("wifi") != null
        "dual" -> resolve("wifi2") != null
        "cell" -> resolve("cell") != null && resolve("wifi") == null && resolve("ethernet") == null
        else -> scene.startsWith("ssid:") && scene.length > 5 && resolve("wifi") != null && ssid == scene.drop(5)
    }
}

internal data class Decision(
    val rule: Assignment, val iface: String? = null,
    val fallback: Boolean = false, val blocked: Boolean = false,
)

internal object RoutePolicy {
    private val channel = Regex("auto|wifi2?|cell|ethernet|if:[a-zA-Z0-9_.-]{1,15}|sim:[0-9]{1,9}")
    private val app = Regex("[0-9]{1,5}/[A-Za-z][a-zA-Z0-9_.]*")
    private val host = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")

    fun validHost(ip: String): Boolean {
        if (!host.matches(ip)) return false
        val parts = ip.split('.').map { if (it != it.toInt().toString()) return false else it.toInt() }
        return parts.all { it in 0..255 } && (parts[0] == 10 ||
            (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168))
    }

    fun validate(book: RouteBook, root: Boolean, tags: Set<String>) {
        require(book.entries.size <= 512)
        val seen = mutableSetOf<Pair<String, String>>()
        for (entry in book.entries.filter { it.enabled }) {
            require(seen.add(entry.target to entry.whenOn)) { "Duplicate target in this scene: " + entry.target }
            require(if (entry.hotspot) validHost(entry.name) else app.matches(entry.target)) { "Invalid target" }
            require(entry.via in listOf("@direct", "@reject") || entry.via in tags) { "Missing outbound: " + entry.via }
            require(channel.matches(entry.primary) && (entry.backup == "block" || channel.matches(entry.backup)))
            require(entry.primary == "auto" || entry.primary != entry.backup) { "Backup equals primary" }
            require(entry.whenOn in setOf("always", "wifi", "dual", "cell") ||
                entry.whenOn.startsWith("ssid:") && entry.whenOn.length in 6..37) { "Invalid scene" }
            if (!root) require(entry.user == 0 && entry.primary == "auto" && entry.whenOn != "dual") {
                "User profiles, hotspot and physical links require Root"
            }
        }
    }

    // Explicit scenes take priority over the base rule. Within a tier the first match wins.
    fun decide(book: RouteBook, env: Environment): List<Decision> {
        if (!book.enabled) return emptyList()
        return book.entries.filter { it.enabled && env.matches(it.whenOn) }
            .sortedBy { it.whenOn == "always" }.distinctBy { it.target }.map { rule ->
                val primary = env.resolve(rule.primary)
                when {
                    rule.via == "@reject" -> Decision(rule, blocked = true)
                    rule.primary == "auto" -> Decision(rule)
                    primary != null -> Decision(rule, primary.iface)
                    rule.backup == "auto" -> Decision(rule, fallback = true)
                    else -> {
                        val other = env.resolve(rule.backup)
                        Decision(rule, other?.iface, fallback = true, blocked = other == null)
                    }
                }
            }
    }
}

/** Only mutates the caller's private runtime JSON. No subscriptions or user outbounds are edited. */
internal class RouteCompiler(private val config: JSONObject) {
    private val outbounds = config.optJSONArray("outbounds") ?: JSONArray()
    private val byTag = (0 until outbounds.length()).map { outbounds.getJSONObject(it) }
        .filter { it.optString("tag").isNotBlank() }.associateBy { it.getString("tag") }
    private val generated = mutableMapOf<Pair<String, String?>, String>()
    private val reserved = byTag.keys.toMutableSet()
    val tags get() = byTag.keys
    val outputs = mutableMapOf<String, String>()

    private fun newTag(): String {
        var tag = "yj-route-" + reserved.size
        while (!reserved.add(tag)) tag += "_"
        return tag
    }

    private fun bind(original: String, iface: String?, path: Set<String> = emptySet()): String {
        if (iface == null && original != "@direct") return original
        val key = original to iface
        generated[key]?.let { return it }
        require(original !in path && path.size < 24 && generated.size < 2048) { "Invalid or oversized outbound graph" }
        val copy = if (original == "@direct") JSONObject().put("type", "direct")
            else JSONObject(requireNotNull(byTag[original]) { "Missing member: $original" }.toString())
        val tag = newTag()
        copy.put("tag", tag)
        if (copy.optString("type") in setOf("selector", "urltest")) {
            val members = copy.getJSONArray("outbounds")
            val mapped = JSONArray()
            for (i in 0 until members.length()) mapped.put(bind(members.getString(i), iface, path + original))
            copy.put("outbounds", mapped)
            val default = copy.optString("default")
            if (default.isNotEmpty()) copy.put("default", bind(default, iface, path + original))
        } else if (copy.optString("detour").isNotBlank()) {
            copy.put("detour", bind(copy.getString("detour"), iface, path + original))
        } else if (iface != null) {
            require(iface.matches(Regex("[a-zA-Z0-9_.-]{1,15}")) && iface != "lo" && iface != "syj0")
            require(listOf("inet4_bind_address", "inet6_bind_address", "network_strategy", "network_type",
                "fallback_network_type", "netns").none { copy.has(it) }) { "Conflicting link options: $original" }
            require(!copy.has("bind_interface") || copy.optString("bind_interface") == iface) {
                "Outbound already bound: $original"
            }
            copy.put("bind_interface", iface)
        }
        generated[key] = tag
        outbounds.put(copy)
        return tag
    }

    fun install(book: RouteBook, env: Environment, root: Boolean, inbound: String?, uids: Map<String, Int>) {
        if (!book.enabled) return
        RoutePolicy.validate(book, root, tags)
        val assignments = if (root) RoutePolicy.decide(book, env) else book.entries.filter { it.enabled }
            .sortedBy { it.whenOn == "always" }.map { Decision(it, blocked = it.via == "@reject") }
        if (assignments.isEmpty()) return
        require(outbounds.length() > 0) { "Profile has no outbounds" }
        val route = config.optJSONObject("route") ?: JSONObject()
        val existing = route.optJSONArray("rules") ?: JSONArray()
        val emitted = mutableListOf<JSONObject>()
        val seen = mutableMapOf<Int, Pair<String, String?>>()
        for (decision in assignments) {
            val assignment = decision.rule
            val item = JSONObject()
            if (inbound != null) item.put("inbound", inbound)
            when {
                assignment.hotspot -> item.put("source_ip_cidr", assignment.name + "/32")
                root -> {
                    val uid = requireNotNull(uids[assignment.target]) { "App unavailable: " + assignment.target }
                    require(uid >= 10000)
                    val pair = (if (decision.blocked) "@reject" else assignment.via) to decision.iface
                    val other = seen.put(uid, pair)
                    require(other == null || other == pair) { "Conflicting policies for shared UID $uid" }
                    if (other != null) continue
                    item.put("user_id", uid)
                }
                else -> {
                    item.put("package_name", assignment.name)
                    when (assignment.whenOn) {
                        "wifi" -> item.put("network_type", "wifi")
                        "cell" -> item.put("network_type", "cellular")
                        "always" -> Unit
                        else -> item.put("wifi_ssid", assignment.whenOn.removePrefix("ssid:"))
                    }
                }
            }
            if (decision.blocked) item.put("action", "reject")
            else item.put("action", "route").put("outbound", bind(assignment.via, decision.iface))
            outputs[assignment.target] = item.optString("outbound", "@reject")
            emitted.add(item)
        }
        // Default: preserve all classified routes. Opt-in precedence can supersede
        // ordinary routing, but never jumps ahead of DNS, sniff or deny rules.
        val old = (0 until existing.length()).map { existing.getJSONObject(it) }
        val fallback = old.indexOfFirst { rule ->
            rule.has("outbound") && rule.keys().asSequence().all { it == "action" || it == "outbound" }
        }.let { if (it < 0) old.size else it }
        val insert = if (book.preferAssignments) {
            val prefix = old.take(fallback)
            prefix.indexOfLast { it.optString("action") !in setOf("", "route") ||
                it.has("ip_is_private") || it.has("protocol") && it.opt("protocol").toString().contains("dns") } + 1
        } else fallback
        val combined = JSONArray()
        (old.take(insert) + emitted + old.drop(insert)).forEach { combined.put(it) }
        route.put("rules", combined)
        config.put("route", route).put("outbounds", outbounds)
    }
}
