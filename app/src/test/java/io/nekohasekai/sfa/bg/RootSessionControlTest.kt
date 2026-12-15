package io.nekohasekai.sfa.bg

import io.nekohasekai.sfa.bg.RootSessionControl.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class RootSessionControlTest {
    private val token = "238.44faf765-4e67-4549-9e1a-507571bfc032"

    @Test
    fun recognizesFiveModesAndStandby() {
        for (mode in listOf("tun", "tproxy", "ebpf", "tun2socks", "bpf2socks")) {
            for (phase in listOf("stopped", "paused", "running")) {
                assertEquals(Result.Active(mode, phase, token),
                    RootSessionControl.parse("active $mode $phase $token", true, false))
            }
        }
    }

    @Test
    fun rejectsChangedSessionsAndUnexpectedOutput() {
        assertEquals(Result.Unverified, RootSessionControl.parse("changed", false, true))
        assertEquals(Result.Unverified, RootSessionControl.parse("unverified", false, false))
        for (text in listOf("active vpn running $token", "active tun invalid $token",
            "active tun running 238", "active tun running $token extra", "closed", "", "idle\nidle")) {
            assertEquals(Result.Unknown, RootSessionControl.parse(text, true, false))
        }
    }

    @Test
    fun onlyConfirmedShutdownCountsAsSuccess() {
        assertEquals(Result.Unknown, RootSessionControl.parse("idle", true, true))
        assertEquals(Result.Unknown, RootSessionControl.parse("closed", false, true))
        assertEquals(Result.Closed, RootSessionControl.parse("closed", true, true))
        assertEquals(Result.Idle, RootSessionControl.parse("idle", true, false))
    }
}
