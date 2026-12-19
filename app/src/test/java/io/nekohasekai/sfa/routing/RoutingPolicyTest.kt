// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.routing

import io.nekohasekai.sfa.bg.RouteGuard
import io.nekohasekai.sfa.bg.RootDaemonConfig
import io.nekohasekai.sfa.database.RemoteServer
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoutingPolicyTest {
    private val app = "0/com.example.chat"
    private val clone = "999/com.example.chat"
    private val wifi = Link("wlan0", "wifi", true, true)
    private val cell = Link("rmnet2", "cell", true, sim = 5)
    private val home = Environment(listOf(wifi, cell), "Home")
    private val base = Assignment(app, "proxy", "wifi", "cell")
    private fun policy(vararg rows: Assignment) = RouteBook(true, rows.toList())
    private fun profile() = JSONObject("""{
        "outbounds":[{"type":"direct","tag":"a"},{"type":"direct","tag":"b"},
        {"type":"selector","tag":"proxy","outbounds":["a","b"],"default":"b"}],
        "route":{"rules":[{"action":"hijack-dns","port":53},{"action":"reject","domain":"blocked.invalid"},
        {"domain_suffix":"example.org","outbound":"a"},{"outbound":"b"}]}
    }""")
    private fun JSONObject.rules() = getJSONObject("route").getJSONArray("rules")
    private fun compile(book: RouteBook, env: Environment = home, root: Boolean = true,
        ids: Map<String, Int> = mapOf(app to 10134, clone to 99910134)): JSONObject = profile().also {
        RouteCompiler(it).install(book, env, root, "capture", ids)
    }

    @Test fun identityAndSerialization() {
        val rules = policy(base, base.copy(target = clone, primary = "sim:5")).copy(
            keepCell = true, keepSim = 5, preferAssignments = true, trackInterfaces = true)
        assertEquals(rules, RouteBook.decode(rules.encode()))
        assertFalse(rules.encode().contains("99910134"))
        val compiled = compile(rules).rules()
        assertEquals(10134, compiled.getJSONObject(2).getInt("user_id"))
        assertEquals(99910134, compiled.getJSONObject(3).getInt("user_id"))
    }

    @Test fun disabledIsNoOp() {
        assertEquals(profile().toString(),compile(policy(base).copy(enabled = false)).toString())
    }

    @Test fun scenesAndFailover() {
        val scene = base.copy(whenOn = "ssid:Home", primary = "cell", backup = "block")
        val plan = policy(base, scene)
        assertEquals(scene, RoutePolicy.decide(plan, home).single().rule)
        assertEquals(base, RoutePolicy.decide(plan, home.copy(ssid = null)).single().rule)
        val away = Environment(listOf(cell, wifi.copy(online = false)))
        assertTrue(away.matches("cell"))
        assertEquals("rmnet2", RoutePolicy.decide(plan, away).single().iface)
        assertTrue(RoutePolicy.decide(plan, away).single().fallback)
        assertTrue(RoutePolicy.decide(plan, Environment()).single().blocked)
        assertEquals("reject", compile(plan, Environment()).rules().getJSONObject(3).getString("action"))
        assertFalse(RoutePolicy.decide(policy(base.copy(backup = "auto")), Environment()).single().blocked)
        assertEquals("wlan0", RoutePolicy.decide(policy(base), home).single().iface)
    }

    @Test fun dualWifiAndSim() {
        val dual = Environment(listOf(wifi.copy(iface = "wlan1", main = false), cell, wifi))
        assertTrue(dual.matches("dual"))
        assertEquals("wlan1", dual.resolve("wifi2")?.iface)
        assertEquals("wlan0", dual.resolve("if:wlan0")?.iface)
        assertEquals("rmnet2", dual.resolve("sim:5")?.iface)
        assertNull(dual.resolve("sim:9"))
    }

    @Test fun copiedGroupDoesNotChangeStoredOutbounds() {
        val config = compile(policy(base))
        val list = config.getJSONArray("outbounds")
        val map = (0 until list.length()).map { list.getJSONObject(it) }.associateBy { it.getString("tag") }
        assertFalse(map.getValue("a").has("bind_interface"))
        assertEquals("b", map.getValue("proxy").getString("default"))
        val rule = config.rules().getJSONObject(3)
        val group = map.getValue(rule.getString("outbound"))
        assertEquals("capture", rule.getString("inbound"))
        assertEquals("wlan0", map.getValue(group.getString("default")).getString("bind_interface"))
        assertEquals(group.getString("default"),group.getJSONArray("outbounds").getString(1))
        assertEquals("hijack-dns",config.rules().getJSONObject(0).getString("action"))
        assertEquals("reject",config.rules().getJSONObject(1).getString("action"))
        assertEquals("b",config.rules().getJSONObject(4).getString("outbound"))
    }

    @Test fun vpnUsesPackageAndNativeConditions() {
        val rule = base.copy(primary = "auto", whenOn = "ssid:Coffee")
        val json = compile(policy(rule), root = false).rules().getJSONObject(3)
        assertEquals("com.example.chat", json.getString("package_name"))
        assertEquals("Coffee", json.getString("wifi_ssid"))
        assertFalse(json.has("user_id"))
        assertThrows(IllegalArgumentException::class.java) { compile(policy(base),root = false) }
    }

    @Test fun rejectsInvalidOrConflictingTargets() {
        assertThrows(IllegalArgumentException::class.java) { compile(policy(base, base)) }
        assertThrows(IllegalArgumentException::class.java) { compile(policy(base.copy(via = "gone"))) }
        assertThrows(IllegalArgumentException::class.java) { compile(policy(base.copy(backup = "wifi"))) }
        assertThrows(IllegalArgumentException::class.java) {
            compile(policy(base, base.copy(target = "0/com.example.two", via = "@reject")),
                ids = mapOf(app to 12345, "0/com.example.two" to 12345))
        }
        assertThrows(IllegalArgumentException::class.java) {
            val config = profile()
            config.getJSONArray("outbounds").getJSONObject(2).getJSONArray("outbounds").put("proxy")
            RouteCompiler(config).install(policy(base), home, true, "capture", mapOf(app to 10134))
        }
    }

    @Test fun hotspotUsesOneLocalSource() {
        val rule = compile(policy(base.copy(target = "host/192.168.44.10"))).rules().getJSONObject(3)
        assertEquals("192.168.44.10/32", rule.getString("source_ip_cidr"))
        for (bad in listOf("1.2.3.4", "::", "172.32.1.1", "10.1.2.3/8", "192.168.1.999", "10.0.1.01"))
            assertFalse(RoutePolicy.validHost(bad))
    }

    @Test fun discardingCandidateKeepsDiagnosticsAndUnrelatedFiles() {
        val root = Files.createTempDirectory("route-copy").toFile().canonicalFile
        try {
            val dir = root.resolve("syj-root/session-44faf765-4e67-4549-9e1a-507571bfc032")
            assertTrue(dir.mkdirs())
            val daemon = dir.resolve("asteriskd.json").apply { writeText("{}") }
            val runtime = dir.resolve("config.json").apply { writeText("{}") }
            val logs = dir.resolve("app-diagnostics.log").apply { writeText("prepared") }
            val stored = root.resolve("config.json").apply { writeText("original") }
            val prepared = RootDaemonConfig.Prepared(daemon, RemoteServer(), "tun", emptyMap())
            prepared.copy(daemonConfig = root.resolve("asteriskd.json")).discardRuntimeCopy()
            prepared.copy(daemonConfig = logs).discardRuntimeCopy()
            assertTrue(daemon.isFile && runtime.isFile)
            prepared.discardRuntimeCopy()
            assertFalse(daemon.exists() || runtime.exists())
            assertEquals("prepared", logs.readText())
            assertEquals("original", stored.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun priorityStillHonorsDnsAndProtectedRules() {
        val config = profile()
        val rules = config.rules()
        rules.put(2, JSONObject().put("protocol", "dns").put("outbound", "a"))
        RouteCompiler(config).install(policy(base).copy(preferAssignments = true), home, true, "capture", mapOf(app to 10134))
        assertEquals("dns", config.rules().getJSONObject(2).getString("protocol"))
        assertEquals(10134, config.rules().getJSONObject(3).getInt("user_id"))
        assertEquals("b", config.rules().getJSONObject(4).getString("outbound"))
    }

    @Test fun receiptRequiresUnambiguousIdleState() {
        val key = "e".repeat(64)
        assertEquals(key, RouteGuard.parse("residue 0 0 4 0 1 2 1 $key")?.receipt)
        assertNull(RouteGuard.parse("residue 1 0 4 0 1 2 1 $key"))
        assertNull(RouteGuard.parse("residue 0 1 4 0 1 2 1 $key"))
        assertNull(RouteGuard.parse("residue 0 0 4 0 1 2 1 none"))
        assertNull(RouteGuard.parse("unknown 0 0 4 0 1 2 1 $key"))
    }

    @Test fun countersIgnoreResetsAndLoopback() {
        val data = TrafficHistory.parse(listOf("lo: 10 0 0 0 0 0 0 0 5", "wlan0: 1000 0 0 0 0 0 0 0 500 0"))
        assertEquals(setOf("wlan0"),data.keys)
        assertEquals(Usage(40, 10),data.getValue("wlan0").since(Usage(960,490)))
        assertEquals(Usage(), Usage(1, 4).since(Usage(8, 12)))
        assertEquals(Usage(), Usage(200, 20).since(null))
    }
}
