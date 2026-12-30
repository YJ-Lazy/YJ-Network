// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.routing

import org.junit.Assert.*
import org.junit.Test

class CaptureScopeTest {
    private val allow = CaptureScope(true, true, setOf("app.one"))
    private val deny = allow.copy(include = false)
    private val one = Assignment("0/app.one", "@direct", "auto", "block", "always", true)
    private val two = one.copy(target = "0/app.two")
    private val extra = RouteBook(enabled = true, entries = listOf(one, two))

    @Test fun switchesWithoutDeleting() {
        assertEquals(listOf(one), combineRoutes(RouteBook(), extra, allow).entries)
        assertEquals(listOf(two), combineRoutes(RouteBook(), extra, deny).entries)
        assertFalse(combineRoutes(RouteBook(), extra, allow.copy(enabled = false)).enabled)
        assertEquals(listOf(one), combineRoutes(RouteBook(), extra, allow).entries)
        assertFalse(allow.accepts("10/app.one"))
        assertFalse(deny.accepts("host/192.168.1.2"))
    }

    @Test fun shadowsOnlyMatchingScene() {
        val old = one.copy(via = "@reject")
        val wifi = old.copy(whenOn = "wifi")
        val base = RouteBook(enabled = true, entries = listOf(old, wifi, two))
        assertEquals(listOf(one, wifi), combineRoutes(base, extra, allow).entries)
        assertEquals(listOf(old, wifi), combineRoutes(base, extra.copy(enabled = false), allow).entries)
        assertEquals(base.entries, combineRoutes(base, extra, allow.copy(enabled = false)).entries)
    }
}
