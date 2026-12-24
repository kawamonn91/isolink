package com.ttech.isolink.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicBoolean

/**
 * リモート隔離サーバー上の使い捨て Chromium と WebSocket で接続する 1 回分の閲覧セッション。
 * 画面（生 JPEG バイナリフレーム）と URL・タイトル情報だけを受け取り、操作だけを送信する。
 */
class BrowserSession(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    enum class Phase { STARTING, READY, CLOSED }

    data class State(
        val phase: Phase = Phase.STARTING,
        val status: String = "接続しています",
        val frame: Bitmap? = null,
        val viewportWidth: Int = 0,
        val viewportHeight: Int = 0,
        val url: String = "",
        val requestedUrl: String = "",
        val title: String = "",
        val loading: Boolean = false,
        val history: List<String> = emptyList(),
        val error: String? = null,
        val startMillis: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val closing = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private val frameChannel = Channel<ByteArray>(Channel.CONFLATED)
    private var decodeJob: Job? = null
    private var scrollJob: Job? = null

    private val scrollLock = Any()
    private var pendingDx = 0.0
    private var pendingDy = 0.0
    private var lastScrollX = 0.0
    private var lastScrollY = 0.0

    /** リモートサーバーの WebSocket エンドポイントへ接続し、[targetUrl] を開く */
    fun start(wsUrl: String, authToken: String, targetUrl: String, width: Int, height: Int) {
        val started = System.currentTimeMillis()
        _state.update {
            it.copy(
                phase = Phase.STARTING,
                status = "リモートサーバーに接続しています",
                viewportWidth = width,
                viewportHeight = height,
                requestedUrl = targetUrl,
                startMillis = started,
                error = null,
            )
        }

        decodeJob = scope.launch(Dispatchers.Default) {
            for (bytes in frameChannel) {
                if (closing.get()) break
                val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                if (bitmap != null && !closing.get()) {
                    _state.update { it.copy(frame = bitmap) }
                }
                sendJson(buildJsonObject { put("type", "ack") })
            }
        }

        val request = Request.Builder()
            .url(wsUrl)
            .apply {
                if (authToken.isNotBlank()) header("Authorization", "Bearer $authToken")
            }
            .build()

        socket = http.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _state.update { it.copy(status = "ブラウザを起動しています") }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleTextMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (!closing.get()) {
                        frameChannel.trySend(bytes.toByteArray())
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    if (!closing.get() && _state.value.error == null) {
                        val msg = if (reason.isNotBlank()) "接続が終了しました（$reason）" else "接続が終了しました"
                        fail(msg)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (closing.get()) return
                    val msg = when (response?.code) {
                        401, 403 -> "認証に失敗しました。サーバー設定のアクセストークンを確認してください"
                        429, 503 -> "サーバーが混み合っています。少し待ってからやり直してください"
                        400 -> "開けない URL です"
                        else -> "サーバーに接続できませんでした（${t.message ?: response?.message ?: "通信エラー"}）"
                    }
                    fail(msg)
                }
            },
        )
    }

    // ---------------------------------------------------------------- 操作

    fun navigate(url: String) = sendJson(
        buildJsonObject {
            put("type", "navigate")
            put("url", url)
        },
    )

    fun reload() = sendJson(buildJsonObject { put("type", "reload") })

    fun back() = sendJson(buildJsonObject { put("type", "back") })

    fun tap(x: Double, y: Double) = sendJson(
        buildJsonObject {
            put("type", "tap")
            put("x", x)
            put("y", y)
        },
    )

    /** 60ms 間隔でスクロール量を合算して送り、過剰な通信を防ぐ */
    fun scroll(x: Double, y: Double, dx: Double, dy: Double) {
        synchronized(scrollLock) {
            lastScrollX = x
            lastScrollY = y
            pendingDx += dx
            pendingDy += dy
            if (scrollJob?.isActive != true) {
                scrollJob = scope.launch(Dispatchers.Default) {
                    delay(SCROLL_THROTTLE_MS)
                    val sx: Double
                    val sy: Double
                    val sdx: Double
                    val sdy: Double
                    synchronized(scrollLock) {
                        sx = lastScrollX
                        sy = lastScrollY
                        sdx = pendingDx
                        sdy = pendingDy
                        pendingDx = 0.0
                        pendingDy = 0.0
                    }
                    if (!closing.get() && (sdx != 0.0 || sdy != 0.0)) {
                        sendJson(
                            buildJsonObject {
                                put("type", "scroll")
                                put("x", sx)
                                put("y", sy)
                                put("dx", sdx)
                                put("dy", sdy)
                            },
                        )
                    }
                }
            }
        }
    }

    fun typeText(text: String) {
        if (text.isEmpty()) return
        sendJson(
            buildJsonObject {
                put("type", "text")
                put("text", text)
            },
        )
    }

    fun pressKey(key: Key) = sendJson(
        buildJsonObject {
            put("type", "key")
            put("key", key.wireName)
        },
    )

    fun resize(width: Int, height: Int) {
        val current = _state.value
        if (current.viewportWidth == width && current.viewportHeight == height) return
        _state.update { it.copy(viewportWidth = width, viewportHeight = height) }
        sendJson(
            buildJsonObject {
                put("type", "resize")
                put("width", width)
                put("height", height)
            },
        )
    }

    enum class Key(val wireName: String) {
        ENTER("Enter"),
        BACKSPACE("Backspace"),
        TAB("Tab"),
    }

    fun close() {
        if (!closing.compareAndSet(false, true)) return
        _state.update { it.copy(phase = Phase.CLOSED, frame = null, status = "閉じました") }
        scrollJob?.cancel()
        decodeJob?.cancel()
        frameChannel.close()
        runCatching { socket?.close(1000, "closed") }
        socket = null
    }

    // ---------------------------------------------------------------- 内部

    private fun handleTextMessage(text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        when (obj["type"]?.jsonPrimitive?.content) {
            "ready" -> {
                _state.update { it.copy(phase = Phase.READY, status = "表示中", loading = true) }
            }
            "state" -> {
                val url = obj["url"]?.jsonPrimitive?.content.orEmpty()
                val title = obj["title"]?.jsonPrimitive?.content.orEmpty()
                val loading = obj["loading"]?.jsonPrimitive?.booleanOrNull ?: false
                val history = obj["history"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content }.orEmpty()
                _state.update {
                    it.copy(
                        url = url,
                        title = title,
                        loading = loading,
                        history = history,
                    )
                }
            }
            "error" -> {
                val msg = obj["message"]?.jsonPrimitive?.content ?: "エラーが発生しました"
                fail(msg)
            }
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(error = message, status = "エラー", loading = false) }
    }

    private fun sendJson(payload: JsonObject) {
        if (closing.get()) return
        socket?.send(payload.toString())
    }

    companion object {
        private const val SCROLL_THROTTLE_MS = 60L
        private val json = Json { ignoreUnknownKeys = true }
    }
}
