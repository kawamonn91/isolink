package com.ttech.isolink

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import com.ttech.isolink.browser.BrowserSession
import com.ttech.isolink.browser.BrowserSetup
import com.ttech.isolink.engine.Paths
import com.ttech.isolink.engine.RegistryClient
import com.ttech.isolink.service.VmService
import com.ttech.isolink.vm.Guest
import com.ttech.isolink.vm.QemuLauncher
import com.ttech.isolink.vm.VmImages
import com.ttech.isolink.vm.VmManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.util.concurrent.TimeUnit

/** アプリ全体で 1 つずつの部品（VM・ブラウザの準備・今の閲覧） */
class AppGraph(private val context: Context) {
    val paths = Paths(context)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    val vm = VmManager(
        paths = paths,
        options = {
            VmManager.Options(
                memoryMb = memoryMb(),
                cpus = QemuLauncher.defaultCpus(Runtime.getRuntime().availableProcessors()),
                diskBytes = DISK_BYTES,
                dnsServers = dnsServers(),
                storage = null,
            )
        },
        onEvent = { _, _ -> },
        prepareImages = { VmImages.extract(context.assets, paths) },
        keepAlive = { VmService.start(context) },
    )
    val guest = Guest(vm)
    val setup = BrowserSetup(paths, RegistryClient(http), guest)

    // ---------------------------------------------------------------- 準備

    data class SetupState(
        val ready: Boolean,
        val running: Boolean = false,
        val label: String = "",
        val fraction: Float? = null,
        val log: List<String> = emptyList(),
        val error: String? = null,
    )

    private val _setupState = MutableStateFlow(SetupState(ready = setup.isReady()))
    val setupState: StateFlow<SetupState> = _setupState.asStateFlow()

    fun startSetup() {
        if (_setupState.value.running) return
        _setupState.value = SetupState(ready = false, running = true, label = "始めています")
        scope.launch {
            try {
                setup.prepare(
                    progress = { label, fraction -> _setupState.update { it.copy(label = label, fraction = fraction) } },
                    log = { line -> _setupState.update { it.copy(log = (it.log + line).takeLast(200)) } },
                )
                _setupState.update { it.copy(ready = true, running = false, label = "", fraction = null) }
            } catch (e: Throwable) {
                _setupState.update { it.copy(running = false, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    // ---------------------------------------------------------------- 閲覧

    private val _session = MutableStateFlow<BrowserSession?>(null)
    val session: StateFlow<BrowserSession?> = _session.asStateFlow()
    private var idleStop: Job? = null

    /** 新しく閲覧を始める（前の閲覧は捨てる） */
    fun open(url: String, width: Int, height: Int) {
        idleStop?.cancel()
        _session.value?.close()
        val session = BrowserSession(vm, http, scope)
        _session.value = session
        session.start(url, width, height)
    }

    /** 閲覧を閉じる。しばらく使わなければ VM も止める */
    fun closeSession() {
        _session.value?.close()
        _session.value = null
        idleStop?.cancel()
        idleStop = scope.launch {
            delay(IDLE_STOP_MS)
            if (_session.value == null) vm.shutdown()
        }
    }

    fun stopVm() {
        _session.value?.close()
        _session.value = null
        scope.launch { vm.shutdown() }
    }

    private fun memoryMb(): Int {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        // Chromium は 1 GB では足りないことがあるので、余裕のある端末では多めにする
        return if (info.totalMem >= 7L * GIB) 2048 else 1536
    }

    private fun dnsServers(): List<String> {
        val servers = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
        // 10.0.2.x は QEMU の内側のアドレスなので使えない（エミュレーターの DNS など）
        return servers.filterNot { it.startsWith("10.0.2.") }.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
    }

    companion object {
        private const val GIB = 1L shl 30
        private const val DISK_BYTES = 8L * GIB
        private const val IDLE_STOP_MS = 5 * 60_000L
    }
}
