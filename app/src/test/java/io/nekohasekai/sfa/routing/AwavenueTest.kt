// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.routing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AwavenueTest {
    private val sample = """{"version":3,"rules":[{"domain":["ads.example"],"domain_suffix":[],"domain_regex":[],"domain_keyword":[],"ip_cidr":["192.0.2.1/32"]}]}"""

    @Test fun preserveExistingRules() {
        val config = JSONObject("""{"dns":{"rules":[{"server":"default"}]},"route":{"rules":[{"action":"sniff"},{"outbound":"proxy"}]}}""")
        Awavenue.applyRules(config, Awavenue.parse(sample))
        val routes = config.getJSONObject("route").getJSONArray("rules")
        assertEquals("sniff", routes.getJSONObject(0).getString("action"))
        assertEquals("reject", routes.getJSONObject(1).getString("action"))
        assertTrue(routes.getJSONObject(2).has("ip_cidr"))
        assertEquals("proxy", routes.getJSONObject(3).getString("outbound"))
        val dns = config.getJSONObject("dns").getJSONArray("rules")
        assertFalse(dns.getJSONObject(0).has("ip_cidr"))
        assertEquals("default", dns.getJSONObject(1).getString("server"))
    }

    @Test fun rejectUnexpectedDownloads() {
        for (bad in listOf("<html>", "{}", sample.replace("ads.example", "."), sample.replace("/32", "/0"),
            sample.replace("domain_regex", "outbound"))) {
            assertTrue(runCatching { Awavenue.parse(bad) }.isFailure)
        }
    }

    @Test fun fallbackAfterBlockedHostAndInvalidContent() {
        var attempts = 0
        val result = Awavenue.fetchFirst {
            when (++attempts) {
                1 -> throw java.net.UnknownHostException()
                2 -> "<html>blocked</html>".toByteArray()
                else -> sample.toByteArray()
            }
        }
        assertEquals(3, attempts)
        assertArrayEquals(sample.toByteArray(), result)
    }

    @Test fun allFailedSourcesAreReported() {
        val failure = assertThrows(Awavenue.UpdateFailure::class.java) {
            Awavenue.fetchFirst { throw java.net.SocketTimeoutException() }
        }
        assertTrue(failure.details.contains("GitHub TIMEOUT"))
        assertTrue(failure.details.contains("jsDelivr TIMEOUT"))
        assertFalse(failure.storage)
    }
}
