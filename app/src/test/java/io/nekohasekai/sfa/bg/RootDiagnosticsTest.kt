package io.nekohasekai.sfa.bg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootDiagnosticsTest {
    @Test
    fun categorizesRoutingFailureWithoutEchoingPrivateContent() {
        val report = RootDiagnostics.classify("iptables failed: Permission denied errno=13 https://private.example/token password=secret")
        assertTrue(report.contains("iptables"))
        assertTrue(report.contains("permission_denied"))
        assertTrue(report.contains("errno=13"))
        assertFalse(report.contains("private.example"))
        assertFalse(report.contains("secret"))
    }

    @Test
    fun preservesDnsStartupStageAndKnownReasonsWithoutNetworkIdentifiers() {
        val report = RootDiagnostics.classify(
            "DNS enhancement startup failed: stage=prepare phase=7 op=3 result=5 " +
                "reason=CACHE_ERROR stage=read reason=private-dns error=-1 network=98765 hostname=private.example",
        )
        assertTrue(report.contains("dns_enhancement dns_stage=prepare dns_cache=read dns_reason=private-dns"))
        assertFalse(report.contains("98765"))
        assertFalse(report.contains("private.example"))
        val unknown = RootDiagnostics.classify("DNS enhancement startup failed: stage=connect reason=secret")
        assertTrue(unknown.contains("dns_stage=connect"))
        assertFalse(unknown.contains("secret"))
    }

    @Test
    fun onlyOffersRetryForPrivateDnsResolverConflicts() {
        val reason = RootDiagnostics.classify(
            "DNS enhancement startup failed: stage=prepare reason=CACHE_ERROR stage=read reason=private-dns",
        )
        val summary = "phase=stopped component=rules code=start_failed / error network diagnostic $reason / error rules diagnostic"
        assertTrue(RootDiagnostics.isPrivateDnsConflict(summary))
        assertTrue(RootDiagnostics.isPrivateDnsConflict("error network diagnostic $reason"))
        assertFalse(RootDiagnostics.isPrivateDnsConflict(summary.replace("private-dns", "nat64")))
        assertFalse(RootDiagnostics.isPrivateDnsConflict(summary.replace("private-dns", "private-dns-other")))
        assertFalse(RootDiagnostics.isPrivateDnsConflict(summary.replace("error network", "warning network")))
        assertFalse(RootDiagnostics.isPrivateDnsConflict("dns_reason=private-dns"))
        assertFalse(RootDiagnostics.isPrivateDnsConflict("error rules diagnostic iptables permission_denied"))
    }

    @Test
    fun doesNotEchoUnknownCoreLog() {
        assertTrue(RootDiagnostics.classify("connected to confidential.example with private token").isEmpty())
    }

    @Test
    fun detectsOwnedResourceAndStartupStage() {
        val report = RootDiagnostics.classify("owned resource cleanup incomplete; core start failed: stage=spawn setupErrno=2")
        assertTrue(report.contains("owned_resource_reconcile"))
        assertTrue(report.contains("cleanup_incomplete"))
        assertTrue(report.contains("stage=spawn"))
        assertTrue(report.contains("setuperrno=2"))
    }
}
