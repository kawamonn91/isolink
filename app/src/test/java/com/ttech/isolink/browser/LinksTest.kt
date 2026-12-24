package com.ttech.isolink.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test
    fun extractsUrlFromSharedText() {
        assertEquals("https://example.com/a?b=1", Links.extractUrl("これ見て https://example.com/a?b=1 。"))
        assertEquals("http://x.jp/", Links.extractUrl("「http://x.jp/」"))
        assertNull(Links.extractUrl("URL はありません"))
        assertNull(Links.extractUrl(null))
    }

    @Test
    fun normalizesInput() {
        assertEquals("https://example.com", Links.normalize("example.com"))
        assertEquals("https://example.com:8080/x", Links.normalize("example.com:8080/x"))
        assertEquals("http://example.com", Links.normalize(" http://example.com "))
        assertNull(Links.normalize("javascript:alert(1)"))
        assertNull(Links.normalize("file:///etc/passwd"))
        assertNull(Links.normalize("intent://x#Intent;end"))
        assertNull(Links.normalize("two words"))
        assertNull(Links.normalize(""))
    }

    @Test
    fun normalizesServerUrl() {
        assertEquals("https://isolink.kawamonn.com", Links.normalizeServerUrl("https://isolink.kawamonn.com/"))
        assertEquals("https://isolink.kawamonn.com", Links.normalizeServerUrl(" isolink.kawamonn.com "))
        assertNull(Links.normalizeServerUrl("http://isolink.kawamonn.com"))
        assertNull(Links.normalizeServerUrl(""))
    }

    @Test
    fun warnsAboutRiskyUrls() {
        assertTrue(Links.warnings("https://example.com/").isEmpty())
        assertEquals(1, Links.warnings("http://example.com/").size)
        assertTrue(Links.warnings("https://192.168.0.1/").any { it.contains("IP") })
        assertTrue(Links.warnings("https://xn--n8j.example/").any { it.contains("国際化") })
        assertTrue(Links.warnings("https://bank.example@evil.example/").any { it.contains("@") })
    }

    @Test
    fun readableDecodesPercentEncoding() {
        assertEquals("https://ja.wikipedia.org/wiki/会津", Links.readable("https://ja.wikipedia.org/wiki/%E4%BC%9A%E6%B4%A5"))
        assertEquals("https://x.example/?q=a+b", Links.readable("https://x.example/?q=a+b"))
        assertEquals("https://x.example/%ZZ", Links.readable("https://x.example/%ZZ"))
    }

    @Test
    fun keepsRedirectRoute() {
        var history = emptyList<String>()
        history = Links.appendHistory(history, "about:blank")
        history = Links.appendHistory(history, "https://a.example/")
        history = Links.appendHistory(history, "https://a.example/")
        history = Links.appendHistory(history, "https://b.example/")
        assertEquals(listOf("https://a.example/", "https://b.example/"), history)
    }
}
