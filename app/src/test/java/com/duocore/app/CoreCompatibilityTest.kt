package com.duocore.app

import com.duocore.app.model.CoreType
import com.duocore.app.model.Protocol
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.SourceFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreCompatibilityTest {

    private fun node(
        protocol: Protocol,
        network: String = "tcp",
        plugin: String = "",
        source: SourceFormat = SourceFormat.MANUAL,
        preferred: CoreType? = null,
    ) = ProxyNode(
        name = "test", protocol = protocol, server = "example.com", port = 443,
        network = network, plugin = plugin, sourceFormat = source,
        preferredCore = preferred,
    )

    @Test
    fun `tuic anytls shadowtls naive lock to sing-box`() {
        for (protocol in listOf(
            Protocol.TUIC, Protocol.ANYTLS, Protocol.SHADOWTLS,
            Protocol.NAIVE, Protocol.HYSTERIA,
        )) {
            val n = node(protocol, preferred = CoreType.XRAY)
            assertTrue(n.isCoreLocked)
            assertEquals(CoreType.SING_BOX, n.effectiveCore)
            assertFalse(CoreType.XRAY in n.allowedCores)
        }
    }

    @Test
    fun `xhttp and mkcp lock to xray`() {
        for (network in listOf("xhttp", "splithttp", "mkcp")) {
            val n = node(Protocol.VLESS, network = network, preferred = CoreType.SING_BOX)
            assertTrue(n.isCoreLocked)
            assertEquals(CoreType.XRAY, n.effectiveCore)
        }
    }

    @Test
    fun `common protocols switch freely`() {
        for (protocol in listOf(
            Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN,
            Protocol.SHADOWSOCKS, Protocol.HYSTERIA2, Protocol.WIREGUARD,
        )) {
            val n = node(protocol)
            assertFalse(n.isCoreLocked)
            assertEquals(
                CoreType.XRAY,
                n.copy(preferredCore = CoreType.XRAY).effectiveCore,
            )
            assertEquals(
                CoreType.SING_BOX,
                n.copy(preferredCore = CoreType.SING_BOX).effectiveCore,
            )
        }
    }

    @Test
    fun `default core follows subscription source`() {
        assertEquals(
            CoreType.XRAY,
            node(Protocol.VLESS, source = SourceFormat.XRAY_JSON).effectiveCore,
        )
        assertEquals(
            CoreType.SING_BOX,
            node(Protocol.VLESS, source = SourceFormat.SING_BOX_JSON).effectiveCore,
        )
    }

    @Test
    fun `shadowsocks plugin locks to sing-box`() {
        val n = node(Protocol.SHADOWSOCKS, plugin = "obfs-local")
        assertTrue(n.isCoreLocked)
        assertEquals(CoreType.SING_BOX, n.effectiveCore)
    }
}
