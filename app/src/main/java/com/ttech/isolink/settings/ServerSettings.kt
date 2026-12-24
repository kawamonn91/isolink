package com.ttech.isolink.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder

/** リモート隔離サーバーの接続設定を SharedPreferences に保持する */
class ServerSettings(context: Context) {
    data class Config(
        val serverUrl: String = DEFAULT_SERVER_URL,
        val accessToken: String = "",
    ) {
        val isConfigured: Boolean
            get() = serverUrl.isNotBlank() && accessToken.isNotBlank()
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<Config> = _config.asStateFlow()

    private fun load(): Config = Config(
        serverUrl = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL)?.ifBlank { DEFAULT_SERVER_URL } ?: DEFAULT_SERVER_URL,
        accessToken = prefs.getString(KEY_ACCESS_TOKEN, "").orEmpty(),
    )

    fun save(serverUrl: String, accessToken: String) {
        val cleanUrl = serverUrl.trim().trimEnd('/')
        val cleanToken = accessToken.trim()
        prefs.edit()
            .putString(KEY_SERVER_URL, cleanUrl)
            .putString(KEY_ACCESS_TOKEN, cleanToken)
            .apply()
        _config.value = Config(cleanUrl, cleanToken)
    }

    companion object {
        const val DEFAULT_SERVER_URL = "https://isolink.kawamonn.com"
        private const val PREFS_NAME = "isolink_settings"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_ACCESS_TOKEN = "access_token"

        fun pingUrl(serverUrl: String): String = "${serverUrl.trimEnd('/')}/api/ping"

        fun wsUrl(serverUrl: String, targetUrl: String, width: Int, height: Int): String {
            val base = serverUrl.trimEnd('/')
                .replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "wss://")
                .replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "ws://")
            val encoded = URLEncoder.encode(targetUrl, "UTF-8")
            return "$base/ws?url=$encoded&width=$width&height=$height"
        }
    }
}
