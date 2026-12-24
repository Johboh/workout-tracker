package dev.johboh.workouttracker.domain

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test fun `private and link-local addresses are local`() {
        val local = listOf("192.168.1.10", "10.0.0.5", "172.16.3.4", "169.254.1.1", "fd12:3456::1", "fe80::1")
        val other = listOf("127.0.0.1", "::1", "93.184.216.34", "172.32.0.1", "2606:4700::1111")
        assertEquals(local, (local + other).filter { LocalNetwork.isLocal(InetAddress.getByName(it)) })
    }

    @Test fun `mDNS names are local`() {
        assertTrue(LocalNetwork.isLocalName("nas.local"))
        assertFalse(LocalNetwork.isLocalName("local.example"))
    }
}
