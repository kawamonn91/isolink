package com.ttech.isolink.browser

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserCommandsTest {
    @Test
    fun launchListensOnlyInsideTheVm() {
        val argv = BrowserCommands.launch(41234, 400, 800)
        assertEquals("/bin/sh", argv[0])
        val script = argv[2]
        assertTrue(script.contains("--remote-debugging-address=127.0.0.1"))
        assertTrue(script.contains("--remote-debugging-port=41234"))
        assertTrue(script.contains("--window-size=400,800"))
        // 起動のたびに前のプロフィールを消す
        assertTrue(script.startsWith("rm -rf ${BrowserCommands.PROFILE_PREFIX}-*;"))
        assertTrue(script.contains("--user-data-dir=\"\$D\""))
    }

    @Test
    fun userAgentHidesHeadless() {
        val ua = BrowserCommands.mobileUserAgent("HeadlessChrome/138.0.7204.49")
        assertTrue(ua.contains("Chrome/138.0.0.0 Mobile"))
        assertFalse(ua.contains("Headless"))
        assertTrue(BrowserCommands.mobileUserAgent(null).contains("Chrome/"))
    }

    @Test
    fun cdpMessageShape() {
        val text = Cdp.message(7, "Page.navigate", buildJsonObject { put("url", "https://example.com") })
        assertEquals("""{"id":7,"method":"Page.navigate","params":{"url":"https://example.com"}}""", text)
    }
}
