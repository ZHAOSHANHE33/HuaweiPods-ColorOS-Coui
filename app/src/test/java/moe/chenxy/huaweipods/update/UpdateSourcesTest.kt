package moe.chenxy.huaweipods.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSourcesTest {
    private val apkUrl =
        "https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases/download/35-1.9.5-coui/HuaweiPods-ColorOS-COUI-edge.apk"

    @Test
    fun `builds mirror sources in front of the official direct link`() {
        val sources = UpdateSources.forApkUrl(apkUrl)

        assertEquals(5, sources.size)
        assertEquals(
            listOf("ghfast.top", "ghproxy.net", "gh-proxy.com", "github.moeyy.xyz"),
            sources.dropLast(1).map { it.label },
        )
        assertTrue(sources.dropLast(1).all { it.isMirror })
        assertEquals(apkUrl, sources.last().url)
        assertEquals(UpdateSources.DIRECT_LABEL, sources.last().label)
        assertFalse(sources.last().isMirror)
        assertEquals("https://ghfast.top/$apkUrl", sources.first().url)
    }

    @Test
    fun `blank apk url yields no download sources`() {
        assertTrue(UpdateSources.forApkUrl("").isEmpty())
        assertTrue(UpdateSources.forApkUrl("   ").isEmpty())
    }

    @Test
    fun `trusts mirror hosts and their subdomains over https only`() {
        assertTrue(UpdateSources.isMirrorHost("ghfast.top"))
        assertTrue(UpdateSources.isMirrorHost("cdn.ghproxy.net"))
        assertFalse(UpdateSources.isMirrorHost("evil.example"))
        assertFalse(UpdateSources.isMirrorHost("ghfast.top.evil.example"))
        assertFalse(UpdateSources.isMirrorHost(null))

        assertTrue(UpdateSources.isTrustedMirrorRedirectUrl("https://ghfast.top/foo.apk"))
        assertTrue(UpdateSources.isTrustedMirrorRedirectUrl("https://edge.gh-proxy.com/foo.apk"))
        assertFalse(UpdateSources.isTrustedMirrorRedirectUrl("http://ghfast.top/foo.apk"))
        assertFalse(UpdateSources.isTrustedMirrorRedirectUrl("https://ghfast.top.evil.example/foo.apk"))
        assertFalse(UpdateSources.isTrustedMirrorRedirectUrl("https://user@ghfast.top/foo.apk"))
        assertFalse(UpdateSources.isTrustedMirrorRedirectUrl("https://ghfast.top:444/foo.apk"))
    }
}
