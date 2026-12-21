// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RootAppUidsTest {
    private val self = "example.client"
    private val ownUid = 10100
    private val base = mapOf(self to ownUid)

    private fun resolver(
        visible: Map<String, Int> = emptyMap(),
        installed: suspend () -> Map<String, Int> = { base },
    ) = RootAppUids(self, ownUid, visible::get, installed, "query failed", "empty whitelist")

    @Test
    fun visibleAppsNeedNoRootQueryAndSharedUidsAreDeduplicated() = runTest {
        val visible = mapOf("chat" to 10200, "alias" to 10200, "maps" to 10101)
        val apps = resolver(visible) { error("Unexpected package query") }
        assertEquals(listOf(10101, 10200), apps.capture(visible.keys, whitelist = true))
        assertFalse(apps.recovered)
        assertEquals(0, apps.missingCount)
    }

    @Test
    fun oneFreshLookupHandlesHiddenAndRemovedAppsAcrossCaptureAndRouting() = runTest {
        var calls = 0
        val apps = resolver(mapOf("visible" to 10101)) {
            calls++
            base + mapOf("hidden" to 10102, "route" to 10103)
        }
        val saved = setOf("gone", "hidden", "visible", "also.gone")
        assertEquals(listOf(10101, 10102), apps.capture(saved, whitelist = false))
        assertEquals(10102, apps.resolve("hidden"))
        assertEquals(10103, apps.resolve("route"))
        assertNull(apps.resolve("gone"))
        assertEquals(1, calls)
        assertTrue(apps.recovered)
        assertEquals(2, apps.missingCount)
        assertEquals(4, saved.size)
    }

    @Test
    fun onlyNewMissingSetsShouldNotifyAndRecoveryResetsTheNotice() {
        assertNull(RootAppUids.noticeUpdate("", "a", boot = true))
        assertEquals("a", RootAppUids.noticeUpdate("", "a", boot = false))
        assertNull(RootAppUids.noticeUpdate("a", "a", boot = false))
        assertNull(RootAppUids.noticeUpdate("a", "b", boot = true))
        assertEquals("b", RootAppUids.noticeUpdate("a", "b", boot = false))
        assertEquals("", RootAppUids.noticeUpdate("b", "", boot = false))
        assertEquals("", RootAppUids.noticeUpdate("b", "", boot = true))
        assertNull(RootAppUids.noticeUpdate("", "", boot = false))
    }

    @Test
    fun missingFingerprintSurvivesRestartsAndDistinguishesEqualCounts() = runTest {
        suspend fun fingerprint(vararg names: String): String {
            val apps = resolver(mapOf("visible" to 10101))
            apps.capture(names.toSet(), whitelist = false)
            return apps.missingFingerprint()
        }

        val original = fingerprint("gone.a", "visible", "gone.b")
        assertTrue(original.matches(Regex("[0-9a-f]{64}")))
        assertEquals(original, fingerprint("gone.b", "gone.a"))
        assertFalse(original == fingerprint("gone.a", "gone.c"))
        assertEquals("", fingerprint("visible"))
        assertEquals("", fingerprint())
    }

    @Test
    fun missingAppsDoNotBroadenWhitelistOrEraseValidEntries() = runTest {
        val apps = resolver(mapOf("chat" to 10200, "root" to 0))
        assertEquals(listOf(10200), apps.capture(setOf("chat", "gone", self, "root"), true))
        assertEquals(emptyList<Int>(), apps.capture(setOf("gone"), false))
        for (names in listOf(emptySet(), setOf("gone"), setOf("gone", self, "root"))) {
            val failure = runCatching { apps.capture(names, true) }.exceptionOrNull()
            assertEquals("empty whitelist", failure?.message)
        }
    }

    @Test
    fun failedOrPartialInventoryCannotDiscardAnExclusion() = runTest {
        for (apps in listOf(
            resolver { throw SecurityException("denied") },
            resolver { emptyMap() },
            resolver { mapOf(self to 10001) },
            resolver { base + ("chat" to 1010101) },
        )) {
            val failure = runCatching { apps.capture(setOf("chat"), false) }.exceptionOrNull()
            assertEquals("query failed", failure?.message)
            assertEquals(0, apps.missingCount)
        }
    }

    @Test
    fun ignoresOtherUsersAndRefreshesOnReinstall() = runTest {
        val first = resolver(mapOf("chat" to 1010101)) { base + ("chat" to 10101) }
        assertEquals(10101, first.resolve("chat"))
        val next = resolver { base + ("chat" to 10102) }
        assertEquals(10102, next.resolve("chat"))
        val secondary = RootAppUids(self, 1010100, { 10101 },
            { mapOf(self to 1010100, "chat" to 1010101) }, "query failed", "empty whitelist")
        assertEquals(1010101, secondary.resolve("chat"))
    }

    @Test
    fun cancellationIsNotMistakenForAnUninstall() = runTest {
        val stop = CancellationException("cancel")
        val apps = resolver { throw stop }
        assertSame(stop, runCatching { apps.resolve("chat") }.exceptionOrNull())
    }
}
