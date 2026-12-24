package com.ttech.isolink

import android.content.Context
import com.ttech.isolink.browser.BrowserSession
import com.ttech.isolink.settings.ServerSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** アプリ全体で 1 つずつの部品（接続設定・HTTP クライアント・今の閲覧） */
class AppGraph(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    val settings = ServerSettings(context)

    private val _session = MutableStateFlow<BrowserSession?>(null)
    val session: StateFlow<BrowserSession?> = _session.asStateFlow()

    /** 新しく閲覧を始める（前の閲覧は捨てる） */
    fun open(url: String, width: Int, height: Int) {
        val cfg = settings.config.value
        _session.value?.close()
        val next = BrowserSession(http, scope)
        _session.value = next
        next.start(
            wsUrl = ServerSettings.wsUrl(cfg.serverUrl, url, width, height),
            authToken = cfg.accessToken,
            targetUrl = url,
            width = width,
            height = height,
        )
    }

    /** 閲覧を閉じる */
    fun closeSession() {
        _session.value?.close()
        _session.value = null
    }

    /** サーバーへの接続とトークンをテストする */
    suspend fun testConnection(serverUrl: String, accessToken: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(ServerSettings.pingUrl(serverUrl))
                .header("Authorization", "Bearer ${accessToken.trim()}")
                .build()
            http.newCall(req).execute().use { res ->
                when {
                    res.isSuccessful -> "接続できました"
                    res.code == 401 || res.code == 403 -> error("認証に失敗しました（HTTP ${res.code}）")
                    else -> error("サーバーエラー（HTTP ${res.code}）")
                }
            }
        }
    }
}
