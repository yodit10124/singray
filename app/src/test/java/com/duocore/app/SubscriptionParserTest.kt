package com.duocore.app

import com.duocore.app.data.SubscriptionParser
import com.duocore.app.model.CoreType
import com.duocore.app.model.Protocol
import com.duocore.app.model.SourceFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SubscriptionParserTest {

    @Test
    fun `parses sing-box json and locks tuic`() {
        val json = """
            {"outbounds":[
              {"type":"tuic","tag":"tuic-node","server":"a.example.com","server_port":443,
               "uuid":"uuid-1","password":"pw","congestion_control":"bbr",
               "tls":{"enabled":true,"server_name":"a.example.com"}},
              {"type":"vless","tag":"vless-node","server":"b.example.com","server_port":443,
               "uuid":"uuid-2","flow":"xtls-rprx-vision",
               "tls":{"enabled":true,"server_name":"www.microsoft.com",
                      "utls":{"enabled":true,"fingerprint":"chrome"},
                      "reality":{"enabled":true,"public_key":"pk","short_id":"ab"}}},
              {"type":"direct","tag":"direct"}
            ]}
        """.trimIndent()
        val result = SubscriptionParser.parse(json)
        assertEquals(SourceFormat.SING_BOX_JSON, result.format)
        assertEquals(2, result.nodes.size)
        val tuic = result.nodes.first { it.protocol == Protocol.TUIC }
        assertTrue(tuic.isCoreLocked)
        assertEquals(CoreType.SING_BOX, tuic.effectiveCore)
        val vless = result.nodes.first { it.protocol == Protocol.VLESS }
        assertEquals("reality", vless.security)
        assertEquals("pk", vless.publicKey)
    }

    @Test
    fun `parses xray json and locks xhttp`() {
        val json = """
            {"outbounds":[
              {"tag":"xhttp-node","protocol":"vless",
               "settings":{"vnext":[{"address":"a.example.com","port":443,
                 "users":[{"id":"uuid-1","encryption":"none"}]}]},
               "streamSettings":{"network":"xhttp","security":"tls",
                 "tlsSettings":{"serverName":"a.example.com"},
                 "xhttpSettings":{"path":"/xh","host":"a.example.com"}}},
              {"tag":"direct","protocol":"freedom"}
            ]}
        """.trimIndent()
        val result = SubscriptionParser.parse(json)
        assertEquals(SourceFormat.XRAY_JSON, result.format)
        assertEquals(1, result.nodes.size)
        val node = result.nodes.single()
        assertTrue(node.isCoreLocked)
        assertEquals(CoreType.XRAY, node.effectiveCore)
    }

    @Test
    fun `parses share links and base64 bundle`() {
        val links = listOf(
            "vless://uuid-1@a.example.com:443?security=reality&sni=www.microsoft.com" +
                "&fp=chrome&pbk=pk&sid=ab&type=tcp&flow=xtls-rprx-vision#VLESS",
            "trojan://pw@b.example.com:443?security=tls&sni=b.example.com&type=ws&path=%2Fws#Trojan",
            "hysteria2://pw@c.example.com:443?sni=c.example.com#HY2",
            "tuic://uuid-2:pw@d.example.com:443?sni=d.example.com&congestion_control=bbr#TUIC",
            "anytls://pw@e.example.com:443?sni=e.example.com#AnyTLS",
        ).joinToString("\n")

        val plain = SubscriptionParser.parse(links)
        assertEquals(5, plain.nodes.size)

        val encoded = Base64.getEncoder().encodeToString(links.toByteArray())
        val bundled = SubscriptionParser.parse(encoded)
        assertEquals(5, bundled.nodes.size)
        assertEquals(
            CoreType.SING_BOX,
            bundled.nodes.first { it.protocol == Protocol.TUIC }.effectiveCore,
        )
        assertTrue(bundled.nodes.first { it.protocol == Protocol.ANYTLS }.isCoreLocked)
    }

    @Test
    fun `extracts sing-box import remote profile`() {
        val encoded = java.net.URLEncoder.encode(
            "https://example.com/sub?token=abc", "UTF-8"
        )
        val official = SubscriptionParser.extractRemoteProfile(
            "sing-box://import-remote-profile?url=$encoded#MySub"
        )
        assertEquals("MySub", official?.first)
        assertEquals("https://example.com/sub?token=abc", official?.second)

        // singbox:// 非官方别名同样认
        val alias = SubscriptionParser.extractRemoteProfile(
            "singbox://import-remote-profile?url=$encoded"
        )
        assertEquals("https://example.com/sub?token=abc", alias?.second)

        // 裸订阅 URL
        val bare = SubscriptionParser.extractRemoteProfile("https://example.com/sub")
        assertEquals("https://example.com/sub", bare?.second)

        // 普通节点链接不是远程配置
        assertEquals(
            null,
            SubscriptionParser.extractRemoteProfile(
                "vless://uuid@a.example.com:443#node"
            ),
        )
    }

    @Test
    fun `x and s prefix links pick core`() {
        val xray = SubscriptionParser.parse(
            "xvless://uuid@a.example.com:443?security=tls&sni=a.example.com#X"
        ).nodes.single()
        assertEquals(CoreType.XRAY, xray.effectiveCore)

        val sing = SubscriptionParser.parse(
            "svless://uuid@a.example.com:443?security=tls&sni=a.example.com#S"
        ).nodes.single()
        assertEquals(CoreType.SING_BOX, sing.effectiveCore)

        // 前缀不能突破锁定：xtuic 仍锁 sing-box
        val tuic = SubscriptionParser.parse(
            "xtuic://uuid:pw@a.example.com:443?sni=a.example.com#T"
        ).nodes.single()
        assertEquals(CoreType.SING_BOX, tuic.effectiveCore)
    }

    @Test
    fun `parses xray flat settings and generates flat config`() {
        val json = """
        {"outbounds":[{"tag":"flat","protocol":"vless",
          "settings":{"address":"a.example.com","port":443,
            "id":"uuid-1","encryption":"none","flow":"xtls-rprx-vision"},
          "streamSettings":{"network":"raw","security":"reality",
            "realitySettings":{"serverName":"a.example.com",
              "publicKey":"pk","shortId":"ab","fingerprint":"chrome"}}}]}
        """.trimIndent()
        val node = SubscriptionParser.parse(json).nodes.single()
        assertEquals("a.example.com", node.server)
        assertEquals("uuid-1", node.credential)
        assertEquals("xtls-rprx-vision", node.flow)

        val config = com.duocore.app.core.ConfigBuilders.build(
            node, CoreType.XRAY,
            com.duocore.app.model.RoutingMode.RULE,
        )
        // Xray 26.12.22+ 不再接受嵌套 vnext/servers
        assertEquals(false, config.contains("\"vnext\""))
        assertEquals(true, config.contains("\"address\": \"a.example.com\""))
    }

    @Test
    fun `parses shadowsocks sip002`() {
        val userInfo = Base64.getEncoder()
            .encodeToString("aes-256-gcm:secret".toByteArray())
        val result = SubscriptionParser.parse("ss://$userInfo@a.example.com:8388#SS")
        val node = result.nodes.single()
        assertEquals(Protocol.SHADOWSOCKS, node.protocol)
        assertEquals("aes-256-gcm", node.method)
        assertEquals("secret", node.credential)
        assertEquals(8388, node.port)
    }
}
