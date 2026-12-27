package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAlivePolicyTest {
    private val policy = listOf("protocol=1", "package=com.yjlazy.singbox", "rearmSeconds=60")

    @Test
    fun onlyAcceptsOurPackageAndBoundedPolicy() {
        assertEquals(60_000L, KeepAlivePolicy.parse(policy)?.cooldownMillis)
        assertNull(KeepAlivePolicy.parse(policy + "package=com.other"))
        assertNull(KeepAlivePolicy.parse(policy.map { it.replace("com.yjlazy.singbox", "com.other") }))
        assertNull(KeepAlivePolicy.parse(policy.drop(1)))
        assertNull(KeepAlivePolicy.parse(policy.dropLast(1) + "rearmSeconds=0"))
        assertNull(KeepAlivePolicy.parse(policy.dropLast(1) + "rearmSeconds=999999999"))
    }

    @Test
    fun rejectsDisabledManualStopAndServiceSwitch() {
        assertFalse(KeepAlivePolicy.canResume(false, "vpn", "vpn", 1, 2))
        assertFalse(KeepAlivePolicy.canResume(true, "vpn", null, 1, 2))
        assertFalse(KeepAlivePolicy.canResume(true, "vpn", "proxy", 1, 2))
        assertFalse(KeepAlivePolicy.canResume(true, "root", "root", -1, 2))
    }

    @Test
    fun protectsAgainstRepeatedRecovery() {
        assertFalse(KeepAlivePolicy.canResume(true, "root", "root", 60_000, 59_999))
        assertTrue(KeepAlivePolicy.canResume(true, "root", "root", 60_000, 60_000))
    }
}
