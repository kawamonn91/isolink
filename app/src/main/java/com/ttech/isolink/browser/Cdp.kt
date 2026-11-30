package com.ttech.isolink.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Chrome DevTools Protocol の失敗 */
class CdpException(message: String) : IOException(message)

/**
 * VM の中の Chromium のページ 1 枚と、DevTools Protocol（WebSocket）で話す。
 * ページの中身（HTML・JavaScript）は端末に来ない。来るのは画面の画像（JPEG）と URL などの情報だけ。
 */
class Cdp(
    http: OkHttpClient,
    webSocketUrl: String,
    private val onEvent: (method: String, params: JsonObject) -> Unit,
    private val onClosed: (Throwable?) -> Unit,
) {
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()

    @Volatile
    var closed = false
        private set

    private val socket: WebSocket = http.newWebSocket(
        Request.Builder().url(webSocketUrl).build(),
        object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) = dispatch(text)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(null)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish(t)
        },
    )

    /** コマンドを送って結果を待つ */
    suspend fun call(method: String, params: JsonObject = EMPTY, timeoutMs: Long = 60_000): JsonObject {
        val id = nextId.getAndIncrement()
        val result = CompletableDeferred<JsonObject>()
        pending[id] = result
        if (closed || !socket.send(message(id, method, params))) {
            pending.remove(id)
            throw CdpException("ブラウザとの接続が切れています")
        }
        return try {
            withTimeout(timeoutMs) { result.await() }
        } finally {
            pending.remove(id)
        }
    }

    /** 結果を待たずに送る（画面の受け取りの返事・入力など） */
    fun send(method: String, params: JsonObject = EMPTY) {
        if (closed) return
        socket.send(message(nextId.getAndIncrement(), method, params))
    }

    fun close() {
        socket.close(1000, null)
        finish(null)
    }

    private fun dispatch(text: String) {
        val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val id = body["id"]?.jsonPrimitive?.int
        if (id != null) {
            val waiter = pending.remove(id) ?: return
            val error = body["error"]
            if (error != null) {
                waiter.completeExceptionally(CdpException(errorMessage(error)))
            } else {
                waiter.complete(body["result"] as? JsonObject ?: EMPTY)
            }
            return
        }
        val method = body["method"]?.jsonPrimitive?.content ?: return
        onEvent(method, body["params"] as? JsonObject ?: EMPTY)
    }

    private fun finish(cause: Throwable?) {
        if (closed) return
        closed = true
        val error = CdpException("ブラウザとの接続が切れました" + (cause?.message?.let { "（$it）" } ?: ""))
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
        onClosed(cause)
    }

    companion object {
        val EMPTY = JsonObject(emptyMap())
        private val json = Json { ignoreUnknownKeys = true }

        fun message(id: Int, method: String, params: JsonObject): String = buildJsonObject {
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString()

        fun errorMessage(error: JsonElement): String =
            (error as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: error.toString()
    }
}
