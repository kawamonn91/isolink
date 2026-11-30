package com.ttech.isolink.browser

/** VM の中のコンテナで動かすコマンド */
object BrowserCommands {
    /** ブラウザを入れるコンテナの名前（VM の /data/containers/browser） */
    const val CONTAINER = "browser"
    const val HOSTNAME = "isolink"

    /** 元にするイメージ。Alpine は小さく、arm64 の Chromium がある */
    const val IMAGE = "alpine:3.22"

    /** 準備の中身を変えたら上げる（端末に残っている古い準備をやり直させる） */
    const val SETUP_VERSION = 1

    /** 使い捨てのプロフィール（Cookie・履歴・キャッシュ）を置く場所。起動のたびに消す */
    const val PROFILE_PREFIX = "/tmp/isolink-profile"

    const val PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    val ENV = listOf(
        "HOME=/root",
        "USER=root",
        "LANG=ja_JP.UTF-8",
        "TMPDIR=/tmp",
        "PATH=$PATH",
    )

    /** Chromium と日本語のフォントを入れる。進み具合が分かるように、段階ごとに 1 行出す */
    const val INSTALL_SCRIPT = """
set -e
echo "STEP パッケージの一覧を取得しています"
apk update
echo "STEP Chromium と日本語のフォントを入れています（数百 MB。時間がかかります）"
apk add --no-cache chromium font-noto-cjk ca-certificates
command -v chromium-browser >/dev/null 2>&1 || command -v chromium >/dev/null 2>&1
echo "STEP 終わりました"
"""

    /**
     * Chromium をヘッドレスで起動する。DevTools は VM の中の 127.0.0.1:[port] だけで待つ
     * （アプリへは pocket-agent の proxy と QEMU のポート転送でつなぐ）。
     * 前のプロフィールは起動の前に消すので、毎回まっさらな状態から始まる。
     */
    fun launch(port: Int, width: Int, height: Int): List<String> {
        val flags = listOf(
            "--headless",
            "--no-sandbox", // VM の中のコンテナ（root）で動かすため。外側の隔離は VM が受け持つ
            "--disable-gpu",
            "--disable-dev-shm-usage",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-extensions",
            "--disable-sync",
            "--disable-background-networking",
            "--disable-component-update",
            "--disable-features=Translate,MediaRouter,OptimizationHints,AutofillServerCommunication",
            "--disable-breakpad",
            "--mute-audio",
            "--password-store=basic",
            "--lang=ja",
            "--remote-debugging-address=127.0.0.1",
            "--remote-debugging-port=$port",
            "--window-size=$width,$height",
        )
        val script = buildString {
            append("rm -rf $PROFILE_PREFIX-*; ")
            append("D=$PROFILE_PREFIX-$$; mkdir -p \"\$D\"; ")
            append("B=\$(command -v chromium-browser || command -v chromium); ")
            append("exec \"\$B\" --user-data-dir=\"\$D\" ")
            append(flags.joinToString(" "))
            append(" about:blank")
        }
        return listOf("/bin/sh", "-c", script)
    }

    /** ページが新しい窓を開こうとしたら、同じ画面で開く（見ているページは 1 枚だけにする） */
    const val SAME_TAB_SCRIPT = """
(() => {
  window.open = function (u) { if (u) location.href = u; return null; };
  document.addEventListener('click', (e) => {
    const a = e.target && e.target.closest ? e.target.closest('a[target]') : null;
    if (a) a.removeAttribute('target');
  }, true);
})();
"""

    /** スマホ向けのページを出してもらうための User-Agent（HeadlessChrome の文字は出さない） */
    fun mobileUserAgent(browserVersion: String?): String {
        val version = browserVersion?.substringAfter('/', "")?.takeIf { it.isNotBlank() } ?: "131.0.0.0"
        val major = version.substringBefore('.')
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
    }
}
