package com.ttech.isolink.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class BrowserSessionTest {
    @Test
    fun receivesStateAndSendsCommandsWithBearerToken() = runBlocking {
        val server = MockWebServer()
        val receivedTexts = LinkedBlockingQueue<String>()
        var authHeader: String? = null

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        authHeader = response.request.header("Authorization")
                        webSocket.send("""{"type":"ready","width":390,"height":800}""")
                        webSocket.send("""{"type":"state","url":"https://example.com/","title":"Example Domain","loading":false,"history":["https://example.com/"]}""")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedTexts.offer(text)
                    }
                })
                .build(),
        )
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = OkHttpClient()
        val session = BrowserSession(client, scope)

        try {
            val wsUrl = server.url("/ws?url=https%3A%2F%2Fexample.com&width=390&height=800")
                .toString()
                .replaceFirst("http://", "ws://")

            session.start(wsUrl, "test-token-abc", "https://example.com", 390, 800)

            var ready = false
            repeat(50) {
                val s = session.state.value
                if (s.phase == BrowserSession.Phase.READY && s.url == "https://example.com/" && s.title == "Example Domain") {
                    ready = true
                    return@repeat
                }
                delay(50)
            }
            assertTrue("Session should become READY with state", ready)
            assertEquals("Bearer test-token-abc", authHeader)

            session.tap(100.0, 200.0)
            session.navigate("https://example.org/")
            session.back()
            session.reload()
            session.typeText("hello")
            session.pressKey(BrowserSession.Key.ENTER)

            val types = mutableListOf<String>()
            repeat(6) {
                val msg = receivedTexts.poll(2, TimeUnit.SECONDS)
                assertNotNull(msg)
                types += Json.parseToJsonElement(msg!!).jsonObject["type"]!!.jsonPrimitive.content
            }
            assertEquals(listOf("tap", "navigate", "back", "reload", "text", "key"), types)

            session.close()
            assertEquals(BrowserSession.Phase.CLOSED, session.state.value.phase)
        } finally {
            session.close()
            scope.cancel()
            client.dispatcher.executorService.shutdown()
            server.close()
        }
    }

    @Test
    fun reportsUnauthorizedErrorOn401() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"unauthorized"}""").build())
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = OkHttpClient()
        val session = BrowserSession(client, scope)

        try {
            val wsUrl = server.url("/ws?url=https%3A%2F%2Fexample.com&width=390&height=800")
                .toString()
                .replaceFirst("http://", "ws://")
            session.start(wsUrl, "bad-token", "https://example.com", 390, 800)

            var err: String? = null
            repeat(50) {
                err = session.state.value.error
                if (err != null) return@repeat
                delay(50)
            }
            assertNotNull(err)
            assertTrue(err!!.contains("認証に失敗"))
        } finally {
            session.close()
            scope.cancel()
            client.dispatcher.executorService.shutdown()
            server.close()
        }
    }
}
