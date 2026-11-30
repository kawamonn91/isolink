package com.ttech.isolink.engine

import android.content.Context
import java.io.File

/**
 * アプリ内のファイルの置き場所。ブラウザ（Chromium）は VM のデータ用ディスク（data.img）の中のコンテナにある。
 *
 * ```
 * files/
 *   vm/images/                     カーネルなど（APK から展開。VmImages）
 *   vm/data.img                    データ用ディスク（VM の /data。ブラウザのコンテナ）
 *   vm/agent.sock・qmp.sock        VM との通信
 *   vm/console.log・qemu.log       起動ログ
 *   browser.json                   ブラウザのコンテナの準備が終わったかの印
 *   images/blobs/<sha256>          pull したレイヤーのキャッシュ（準備が終わったら消す）
 * ```
 */
class Paths(
    val filesDir: File,
    val cacheDir: File,
    /** APK から展開された実行ファイル（libqemu.so）の場所 */
    val nativeLibDir: File,
) {
    constructor(context: Context) : this(
        context.filesDir,
        context.cacheDir,
        File(context.applicationInfo.nativeLibraryDir),
    )

    val blobsDir = File(filesDir, "images/blobs")
    val browserState = File(filesDir, "browser.json")

    val qemu = File(nativeLibDir, "libqemu.so")
    val vmDir = File(filesDir, "vm")
    val vmImagesDir = File(vmDir, "images")
    val kernel = File(vmImagesDir, "Image")
    val systemImage = File(vmImagesDir, "system.erofs")
    val dataTemplate = File(vmImagesDir, "data.img.gz")
    val vmData = File(vmDir, "data.img")
    val vmAgentSocket = File(vmDir, "agent.sock")
    val vmQmpSocket = File(vmDir, "qmp.sock")
    val vmConsoleLog = File(vmDir, "console.log")
    val vmQemuLog = File(vmDir, "qemu.log")
    val vmPidFile = File(vmDir, "qemu.pid")

    fun ensureBaseDirs() {
        listOf(blobsDir, vmDir).forEach { it.mkdirs() }
    }
}
