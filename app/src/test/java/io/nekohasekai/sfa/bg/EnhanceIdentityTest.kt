package io.nekohasekai.sfa.bg

import org.junit.Assert.assertEquals
import org.junit.Test

class EnhanceIdentityTest {
    @Test
    fun separatesCurrentLegacyAndForeignModules() {
        fun parse(version: String) = EnhanceIdentity.parse("AE_INFO 1\nversionCode=3\nversion=$version\napi=2")
        assertEquals(EnhanceIdentity.Current, parse("yjn-1.2.0"))
        assertEquals(EnhanceIdentity.Legacy, parse("syj-1.0.0"))
        assertEquals(EnhanceIdentity.Other, parse("v1.0.10"))
        assertEquals(EnhanceIdentity.Other, parse("yjn-invalid"))
        assertEquals(EnhanceIdentity.Other, parse("yjn-1.2.0\nversion=syj-1.1.0"))
        assertEquals(EnhanceIdentity.Other, EnhanceIdentity.parse("AE_UNAVAILABLE"))
    }
}
