package com.ttech.isolink.browser

import com.ttech.isolink.engine.CountingInputStream
import com.ttech.isolink.engine.ImageRef
import com.ttech.isolink.engine.Paths
import com.ttech.isolink.engine.Platform
import com.ttech.isolink.engine.RegistryClient
import com.ttech.isolink.vm.Guest
import com.ttech.isolink.vm.OpenRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

@Serializable
data class BrowserState(val image: String, val setupVersion: Int, val readyAt: Long)

/**
 * VM の中に、ブラウザ（Chromium）を入れたコンテナを 1 つ用意する。初回だけ時間がかかる。
 * 中身は Docker Hub の Alpine に、apk で Chromium と日本語のフォントを足したもの。
 */
class BrowserSetup(
    private val paths: Paths,
    private val registry: RegistryClient,
    private val guest: Guest,
) {
    fun interface Progress {
        fun onProgress(label: String, fraction: Float?)
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun isReady(): Boolean {
        val state = runCatching { json.decodeFromString(BrowserState.serializer(), paths.browserState.readText()) }.getOrNull()
        return state != null && state.setupVersion == BrowserCommands.SETUP_VERSION && state.image == BrowserCommands.IMAGE
    }

    suspend fun prepare(progress: Progress, log: (String) -> Unit) = withContext(Dispatchers.IO) {
        paths.ensureBaseDirs()
        paths.browserState.delete()
        val ref = ImageRef.parse(BrowserCommands.IMAGE)
        progress.onProgress("イメージの情報を取得しています", null)
        val resolved = registry.resolve(ref, Platform.GUEST)
        log("${ref.displayName}（${resolved.layers.size} レイヤー）")

        val count = resolved.layers.size
        resolved.layers.forEachIndexed { index, layer ->
            registry.downloadBlob(ref, layer, File(paths.blobsDir, layer.digest.removePrefix("sha256:"))) { done, total ->
                progress.onProgress("ダウンロード中（${index + 1}/$count）", if (total > 0) done.toFloat() / total else null)
            }
        }

        progress.onProgress("隔離用の Linux を起動しています（初回は数分かかります）", null)
        guest.ensureRunning()
        // やり直しのときは前の中身を消してから
        runCatching { guest.deleteContainer(BrowserCommands.CONTAINER) }
        try {
            resolved.layers.forEachIndexed { index, layer ->
                val archive = File(paths.blobsDir, layer.digest.removePrefix("sha256:"))
                val total = archive.length()
                FileInputStream(archive).use { fileIn ->
                    val counting = CountingInputStream(BufferedInputStream(fileIn, 1 shl 16), 256L * 1024) { read ->
                        progress.onProgress("展開中（${index + 1}/$count）", if (total > 0) read.toFloat() / total else null)
                    }
                    val tar: InputStream = if (layer.isGzip) GZIPInputStream(counting, 1 shl 16) else counting
                    guest.untar(BrowserCommands.CONTAINER, tar)
                }
            }

            progress.onProgress("ブラウザを入れています", null)
            val exit = guest.run(
                OpenRequest(
                    op = "exec",
                    container = BrowserCommands.CONTAINER,
                    hostname = BrowserCommands.HOSTNAME,
                    argv = listOf("/bin/sh", "-c", BrowserCommands.INSTALL_SCRIPT),
                    env = BrowserCommands.ENV,
                    cwd = "/",
                ),
            ) { line ->
                if (line.startsWith("STEP ")) progress.onProgress(line.removePrefix("STEP "), null) else log(line)
            }
            if (exit != 0) throw IOException("ブラウザを入れられませんでした（終了コード $exit）。ネットワークを確かめて、やり直してください")
            // 入れ終わったらコンテナを止める（起動は見るときに）
            runCatching { guest.stopContainer(BrowserCommands.CONTAINER) }
        } catch (e: Throwable) {
            withContext(NonCancellable) { runCatching { guest.deleteContainer(BrowserCommands.CONTAINER) } }
            throw e
        }

        paths.blobsDir.listFiles()?.forEach { it.delete() }
        paths.browserState.writeText(
            json.encodeToString(BrowserState.serializer(), BrowserState(BrowserCommands.IMAGE, BrowserCommands.SETUP_VERSION, System.currentTimeMillis())),
        )
        log("準備ができました")
    }
}
