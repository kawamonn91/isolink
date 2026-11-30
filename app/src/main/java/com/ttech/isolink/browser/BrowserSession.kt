package com.ttech.isolink.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.ttech.isolink.vm.AgentChannel
import com.ttech.isolink.vm.GuestExit
import com.ttech.isolink.vm.GuestListener
import com.ttech.isolink.vm.OpenRequest
import com.ttech.isolink.vm.QemuLauncher
import com.ttech.isolink.vm.VmManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * 1 回分の閲覧。VM の中で Chromium を起動し、画面の画像だけを受け取って表示する。
 * 閉じると Chromium を止め、プロフィール（Cookie・履歴・キャッシュ・ダウンロード）を捨てる。
 */
class BrowserSession(
    private val vm: VmManager,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    enum class Phase { STARTING, READY, CLOSED }

    data class State(
        val phase: Phase = Phase.STARTING,
        val status: String = "準備しています",
        val frame: Bitmap? = null,
        /** 画像の大きさ（CSS ピクセル。入力の座標の換算に使う） */
        val viewportWidth: Int = 0,
        val viewportHeight: Int = 0,
        val url: String = "",
        /** 開くように頼まれた URL（ページが開くまで上に出す） */
        val requestedUrl: String = "",
        val title: String = "",
        val loading: Boolean = false,
        /** 開いた URL の移動の記録（リダイレクトの経路） */
        val history: List<String> = emptyList(),
        val error: String? = null,
        val startMillis: Long = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val closing = AtomicBoolean(false)
    private val port = Random.nextInt(20_000, 60_000)
    private var browser: AgentChannel.GuestSession? = null
    private var proxy: AgentChannel.GuestSession? = null
    private var cdp: Cdp? = null
    private var mainFrameId: String? = null
    private var startJob: Job? = null
    private val stderrTail = ArrayDeque<String>()

    /** [width]×[height]（CSS ピクセル）の画面で [url] を開く */
    fun start(url: String, width: Int, height: Int) {
        startJob = scope.launch(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            _state.update { it.copy(startMillis = started, viewportWidth = width, viewportHeight = height, requestedUrl = url) }
            try {
                status("隔離用の Linux を起動しています")
                val channel = vm.channel()
                status("ブラウザを起動しています（初回は 1〜2 分かかることがあります）")
                browser = channel.open(
                    OpenRequest(
                        op = "exec",
                        container = BrowserCommands.CONTAINER,
                        hostname = BrowserCommands.HOSTNAME,
                        argv = BrowserCommands.launch(port, width, height),
                        env = BrowserCommands.ENV,
                        cwd = "/root",
                    ),
                    object : GuestListener {
                        override fun onStderr(data: ByteArray, length: Int) = keepStderr(String(data, 0, length))
                        override fun onStdout(data: ByteArray, length: Int) = keepStderr(String(data, 0, length))
                        override fun onExit(exit: GuestExit) {
                            if (!closing.get()) {
                                fail("ブラウザが止まりました（終了コード ${exit.code}${exit.error?.let { "、$it" } ?: ""}）\n${stderrText()}")
                            }
                        }
                    },
                ).also { it.closeStdin() }
                proxy = channel.open(
                    OpenRequest(op = "proxy", listen = "${QemuLauncher.GUEST_ADDRESS}:$port", target = "127.0.0.1:$port"),
                    object : GuestListener {},
                )
                runCatching { vm.qmp.removeForward(LOCALHOST, port) }
                vm.qmp.addForward(LOCALHOST, port)

                val version = waitForDevTools()
                val pageUrl = findPage()
                status("ページを開いています")
                connect(pageUrl, version, width, height, url)
                Log.i(TAG, "ブラウザの準備ができました（${System.currentTimeMillis() - started} ms）")
            } catch (e: Throwable) {
                if (!closing.get()) fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    // ---------------------------------------------------------------- 操作

    fun navigate(url: String) = command("Page.navigate", buildJsonObject { put("url", url) })

    fun reload() = command("Page.reload")

    fun back() {
        val c = cdp ?: return
        scope.launch {
            runCatching {
                val history = c.call("Page.getNavigationHistory")
                val index = history["currentIndex"]?.jsonPrimitive?.int ?: return@runCatching
                if (index <= 0) return@runCatching
                val entry = history["entries"]!!.jsonArray[index - 1].jsonObject
                c.call("Page.navigateToHistoryEntry", buildJsonObject { put("entryId", entry["id"]!!.jsonPrimitive.int) })
            }
        }
    }

    /** 画面の [x],[y]（CSS ピクセル）を押す */
    fun tap(x: Double, y: Double) {
        val c = cdp ?: return
        for (type in listOf("mousePressed", "mouseReleased")) {
            c.send(
                "Input.dispatchMouseEvent",
                buildJsonObject {
                    put("type", type)
                    put("x", x)
                    put("y", y)
                    put("button", "left")
                    put("clickCount", 1)
                },
            )
        }
    }

    /** 画面を [dx],[dy]（CSS ピクセル。指を動かした向き）だけ動かす */
    fun scroll(x: Double, y: Double, dx: Double, dy: Double) {
        cdp?.send(
            "Input.dispatchMouseEvent",
            buildJsonObject {
                put("type", "mouseWheel")
                put("x", x)
                put("y", y)
                put("deltaX", -dx)
                put("deltaY", -dy)
            },
        )
    }

    /** 文字を入力する（今選ばれている入力欄へ） */
    fun typeText(text: String) {
        if (text.isEmpty()) return
        cdp?.send("Input.insertText", buildJsonObject { put("text", text) })
    }

    fun pressKey(key: Key) {
        val c = cdp ?: return
        for (type in listOf("keyDown", "keyUp")) {
            c.send(
                "Input.dispatchKeyEvent",
                buildJsonObject {
                    put("type", type)
                    put("key", key.key)
                    put("code", key.key)
                    put("windowsVirtualKeyCode", key.keyCode)
                    if (type == "keyDown" && key.text != null) put("text", key.text)
                },
            )
        }
    }

    enum class Key(val key: String, val keyCode: Int, val text: String?) {
        ENTER("Enter", 13, "\r"),
        BACKSPACE("Backspace", 8, null),
        TAB("Tab", 9, null),
    }

    /** 閉じる。Chromium を止め、プロフィールを消す */
    fun close() {
        if (!closing.compareAndSet(false, true)) return
        _state.update { it.copy(phase = Phase.CLOSED, frame = null, status = "閉じました") }
        startJob?.cancel()
        scope.launch(Dispatchers.IO + NonCancellable) {
            runCatching { cdp?.close() }
            runCatching { browser?.close() }
            runCatching { proxy?.close() }
            runCatching { vm.qmp.removeForward(LOCALHOST, port) }
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun command(method: String, params: JsonObject = Cdp.EMPTY) {
        val c = cdp ?: return
        scope.launch { runCatching { c.call(method, params) }.onFailure { Log.w(TAG, "$method: ${it.message}") } }
    }

    private fun status(text: String) = _state.update { it.copy(status = text) }

    private fun fail(message: String) {
        Log.w(TAG, message)
        _state.update { it.copy(error = message, status = "エラー") }
    }

    private fun keepStderr(text: String) = synchronized(stderrTail) {
        text.lineSequence().filter { it.isNotBlank() }.forEach {
            stderrTail.addLast(it.take(300))
            while (stderrTail.size > 20) stderrTail.removeFirst()
        }
    }

    private fun stderrText(): String = synchronized(stderrTail) { stderrTail.takeLast(8).joinToString("\n") }

    /** DevTools が応答するまで待つ。TCG の上では Chromium の起動に時間がかかる */
    private suspend fun waitForDevTools(): String? {
        val deadline = System.currentTimeMillis() + DEVTOOLS_TIMEOUT_MS
        var lastError: String? = null
        while (System.currentTimeMillis() < deadline) {
            if (closing.get()) throw IOException("閉じました")
            if (_state.value.error != null) throw IOException(_state.value.error)
            val body = runCatching { get("/json/version") }.onFailure { lastError = it.message }.getOrNull()
            if (body != null) {
                return runCatching { json.parseToJsonElement(body).jsonObject["Browser"]?.jsonPrimitive?.content }.getOrNull()
            }
            delay(1000)
        }
        throw IOException("ブラウザが起動しませんでした（${lastError ?: "応答がありません"}）\n${stderrText()}")
    }

    private suspend fun findPage(): String {
        repeat(30) {
            val list = runCatching { json.parseToJsonElement(get("/json/list")) as? JsonArray }.getOrNull()
            val page = list?.map { it.jsonObject }?.firstOrNull { it["type"]?.jsonPrimitive?.content == "page" }
            val ws = page?.get("webSocketDebuggerUrl")?.jsonPrimitive?.content
            if (ws != null) return ws
            delay(500)
        }
        throw IOException("ブラウザのページが見つかりません")
    }

    private fun get(path: String): String {
        val request = Request.Builder().url("http://$LOCALHOST:$port$path").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body.string()
        }
    }

    private suspend fun connect(webSocketUrl: String, browserVersion: String?, width: Int, height: Int, url: String) {
        val c = Cdp(
            http,
            webSocketUrl,
            onEvent = ::onEvent,
            onClosed = { cause -> if (!closing.get()) fail("ブラウザとの接続が切れました${cause?.message?.let { "（$it）" } ?: ""}") },
        )
        cdp = c
        withContext(Dispatchers.IO) {
            c.call("Page.enable")
            runCatching {
                c.call(
                    "Emulation.setDeviceMetricsOverride",
                    buildJsonObject {
                        put("width", width)
                        put("height", height)
                        put("deviceScaleFactor", 1)
                        put("mobile", true)
                    },
                )
            }
            runCatching {
                c.call(
                    "Emulation.setUserAgentOverride",
                    buildJsonObject {
                        put("userAgent", BrowserCommands.mobileUserAgent(browserVersion))
                        put("acceptLanguage", "ja,en;q=0.8")
                        put("platform", "Android")
                    },
                )
            }
            // ダウンロードは VM の中にも保存しない
            runCatching { c.call("Page.setDownloadBehavior", buildJsonObject { put("behavior", "deny") }) }
            runCatching { c.call("Page.addScriptToEvaluateOnNewDocument", buildJsonObject { put("source", BrowserCommands.SAME_TAB_SCRIPT) }) }
            c.call(
                "Page.startScreencast",
                buildJsonObject {
                    put("format", "jpeg")
                    put("quality", 60)
                    put("maxWidth", width)
                    put("maxHeight", height)
                    put("everyNthFrame", 1)
                },
            )
            _state.update { it.copy(phase = Phase.READY, status = "表示中", loading = true) }
            c.call("Page.navigate", buildJsonObject { put("url", url) })
        }
    }

    private fun onEvent(method: String, params: JsonObject) {
        when (method) {
            "Page.screencastFrame" -> {
                val sessionId = params["sessionId"]?.jsonPrimitive?.intOrNull
                val bytes = runCatching { Base64.decode(params["data"]!!.jsonPrimitive.content, Base64.DEFAULT) }.getOrNull()
                val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (bitmap != null && !closing.get()) _state.update { it.copy(frame = bitmap) }
                if (sessionId != null) cdp?.send("Page.screencastFrameAck", buildJsonObject { put("sessionId", sessionId) })
            }
            "Page.frameNavigated" -> {
                val frame = params["frame"]?.jsonObject ?: return
                if (frame["parentId"] != null) return
                mainFrameId = frame["id"]?.jsonPrimitive?.content
                val url = frame["url"]?.jsonPrimitive?.content.orEmpty() + frame["urlFragment"]?.jsonPrimitive?.content.orEmpty()
                _state.update { it.copy(url = url, history = Links.appendHistory(it.history, url)) }
                updateTitle()
            }
            "Page.navigatedWithinDocument" -> {
                if (params["frameId"]?.jsonPrimitive?.content != mainFrameId) return
                val url = params["url"]?.jsonPrimitive?.content ?: return
                _state.update { it.copy(url = url) }
            }
            "Page.frameRequestedNavigation", "Page.frameStartedLoading" -> {
                if (params["frameId"]?.jsonPrimitive?.content == mainFrameId || mainFrameId == null) {
                    _state.update { it.copy(loading = true) }
                }
            }
            "Page.loadEventFired", "Page.frameStoppedLoading" -> {
                if (method == "Page.loadEventFired" || params["frameId"]?.jsonPrimitive?.content == mainFrameId) {
                    _state.update { it.copy(loading = false) }
                    updateTitle()
                }
            }
            // alert・confirm などのダイアログは開いたままだとページが止まるので、すぐ閉じる
            "Page.javascriptDialogOpening" ->
                cdp?.send("Page.handleJavaScriptDialog", buildJsonObject { put("accept", false) })
        }
    }

    private fun updateTitle() {
        val c = cdp ?: return
        scope.launch {
            runCatching {
                val result = c.call(
                    "Runtime.evaluate",
                    buildJsonObject {
                        put("expression", "document.title")
                        put("returnByValue", true)
                    },
                )
                val title = result["result"]?.jsonObject?.get("value")?.jsonPrimitive?.content.orEmpty()
                _state.update { it.copy(title = title) }
            }
        }
    }

    companion object {
        private const val TAG = "BrowserSession"
        private const val LOCALHOST = "127.0.0.1"
        private const val DEVTOOLS_TIMEOUT_MS = 300_000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}
