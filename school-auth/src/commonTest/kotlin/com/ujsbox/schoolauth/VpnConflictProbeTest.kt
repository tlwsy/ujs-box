package com.ujsbox.schoolauth

import com.ujsbox.core.network.NetworkSignal
import kotlin.test.*

class VpnConflictProbeTest {
    private val probe = VpnConflictProbe()

    @Test
    fun assessesAllReachabilityAndNetworkSignalBranches() {
        val vpnAndProxy = NetworkSignal(hasActiveVpnTransport = true, hasSystemProxy = true, isMetered = false)
        val vpnOnly = NetworkSignal(hasActiveVpnTransport = true, hasSystemProxy = false, isMetered = false)
        val proxyOnly = NetworkSignal(hasActiveVpnTransport = false, hasSystemProxy = true, isMetered = false)
        val clean = NetworkSignal(hasActiveVpnTransport = false, hasSystemProxy = false, isMetered = false)

        // REACHABLE + VPN/Proxy -> CLEAR
        assertEquals(
            VpnConflictVerdict.CLEAR,
            probe.assess(CampusReachabilityResult.REACHABLE, vpnAndProxy, ignoreConflict = false)
        )

        // INCONCLUSIVE + VPN/Proxy -> INCONCLUSIVE
        assertEquals(
            VpnConflictVerdict.INCONCLUSIVE,
            probe.assess(CampusReachabilityResult.INCONCLUSIVE, vpnAndProxy, ignoreConflict = false)
        )

        // UNREACHABLE + no VPN & no Proxy -> UNREACHABLE
        assertEquals(
            VpnConflictVerdict.UNREACHABLE,
            probe.assess(CampusReachabilityResult.UNREACHABLE, clean, ignoreConflict = false)
        )

        // UNREACHABLE + VPN + ignoreConflict = true -> IGNORED
        assertEquals(
            VpnConflictVerdict.IGNORED,
            probe.assess(CampusReachabilityResult.UNREACHABLE, vpnOnly, ignoreConflict = true)
        )

        // UNREACHABLE + VPN + ignoreConflict = false -> POSSIBLE_CONFLICT
        assertEquals(
            VpnConflictVerdict.POSSIBLE_CONFLICT,
            probe.assess(CampusReachabilityResult.UNREACHABLE, vpnOnly, ignoreConflict = false)
        )

        // UNREACHABLE + Proxy only + ignoreConflict = false -> POSSIBLE_CONFLICT
        assertEquals(
            VpnConflictVerdict.POSSIBLE_CONFLICT,
            probe.assess(CampusReachabilityResult.UNREACHABLE, proxyOnly, ignoreConflict = false)
        )
    }
}
