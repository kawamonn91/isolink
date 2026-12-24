package com.ttech.isolink.browser

import java.net.URI

/** URL の扱い（画面や Android に頼らないので単体テストできる） */
object Links {
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"'「」（）()]+""", RegexOption.IGNORE_CASE)

    /** 共有された文章から最初の URL を取り出す（「〜を見て https://… 」のような文章でも） */
    fun extractUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return URL_IN_TEXT.find(text)?.value?.trimEnd('.', ',', '、', '。', '!', '?')
    }

    /**
     * 入力された文字を開く URL にする。http(s) でなければ null（javascript: や file: などは開かない）。
     * スキームが無ければ https:// を付ける。
     */
    fun normalize(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(text) && !Regex("^[^/]+:\\d+").matches(text.substringBefore('/'))) {
            text
        } else {
            "https://$text"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return withScheme
    }

    /**
     * リモート隔離サーバーの URL を正規化する。https のみ許可し、末尾の / を除く。
     */
    fun normalizeServerUrl(input: String): String? {
        val text = input.trim().trimEnd('/')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(text)) {
            text
        } else {
            "https://$text"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrBlank()) return null
        return withScheme
    }

    /** 人が読む用に、%XX を文字に戻す（読めないときはそのまま）。開くときは元の URL を使う */
    fun readable(url: String): String =
        runCatching { java.net.URLDecoder.decode(url.replace("+", "%2B"), Charsets.UTF_8.name()) }.getOrDefault(url)

    /** 画面の上に出す短い表示（ホスト名） */
    fun host(url: String?): String = url?.let { runCatching { URI(it).host }.getOrNull() } ?: ""

    /** http なのに鍵が無い、IP アドレスで直接開いているなど、気をつけてほしい点 */
    fun warnings(url: String): List<String> = buildList {
        val uri = runCatching { URI(url) }.getOrNull() ?: return@buildList
        if (uri.scheme.equals("http", ignoreCase = true)) add("暗号化されていない http の通信です")
        val host = uri.host.orEmpty()
        if (Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(host) || host.startsWith("[")) add("ドメイン名ではなく IP アドレスで開いています")
        if (host.startsWith("xn--") || host.contains(".xn--")) add("国際化ドメイン名（見た目の似た文字にすり替えられることがある）です")
        if (uri.userInfo != null) add("URL に「@」の前の部分があり、本当の宛先が分かりにくい形です")
    }

    /**
     * ページの移動の記録（リダイレクトの経路）。同じ URL が続いたら 1 つにまとめる。
     * about:blank は数えない。
     */
    fun appendHistory(history: List<String>, url: String, limit: Int = 30): List<String> {
        if (url.isBlank() || url == "about:blank") return history
        if (history.lastOrNull() == url) return history
        return (history + url).takeLast(limit)
    }
}
