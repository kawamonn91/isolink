package com.ttech.isolink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ttech.isolink.AppGraph
import com.ttech.isolink.browser.Links
import com.ttech.isolink.vm.VmManager

@Composable
fun MainScreen(
    graph: AppGraph,
    incoming: String?,
    onIncomingHandled: () -> Unit,
    onOpenOutside: (String) -> Unit,
) {
    val setup by graph.setupState.collectAsState()
    val session by graph.session.collectAsState()
    // 開きたい URL（ビューアの大きさが分かってから開く）
    var pending by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(incoming) {
        if (incoming != null) {
            pending = incoming
            onIncomingHandled()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val target = pending
        if ((session != null || target != null) && setup.ready) {
            BackHandler { pending = null; graph.closeSession() }
            ViewerScreen(
                graph = graph,
                session = session,
                pendingUrl = target,
                onStarted = { pending = null },
                onClose = { pending = null; graph.closeSession() },
                onOpenOutside = onOpenOutside,
            )
        } else {
            HomeScreen(graph, setup, waitingUrl = target, onOpen = { pending = it })
        }
    }
}

@Composable
private fun HomeScreen(graph: AppGraph, setup: AppGraph.SetupState, waitingUrl: String?, onOpen: (String) -> Unit) {
    val vmStatus by graph.vm.status.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val normalized = Links.normalize(input)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Isolink", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "怪しいリンクを、スマホの中の使い捨ての Linux（VM）で開きます。ページのプログラムは VM の中だけで動き、" +
                "この端末に届くのは画面の画像だけです。閉じると Cookie や履歴は消えます。",
            style = MaterialTheme.typography.bodyMedium,
        )

        if (!setup.ready) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("はじめに準備が必要です", fontWeight = FontWeight.Bold)
                    Text(
                        "VM の中にブラウザ（Chromium）を入れます。数百 MB をダウンロードし、10〜30 分ほどかかります。" +
                            "Wi-Fi につないで、充電しながら行ってください。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (waitingUrl != null) {
                        Text("準備が終わると、次の URL を開けます: $waitingUrl", style = MaterialTheme.typography.bodySmall)
                    }
                    if (setup.running) {
                        Text(setup.label)
                        val fraction = setup.fraction
                        if (fraction != null) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    } else {
                        Button(onClick = graph::startSetup) { Text(if (setup.error != null) "やり直す" else "準備する") }
                    }
                    setup.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (setup.log.isNotEmpty()) {
                        Text(
                            setup.log.takeLast(6).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 6,
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("開く URL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { normalized?.let(onOpen) }),
            modifier = Modifier.fillMaxWidth(),
        )
        if (normalized != null) {
            Links.warnings(normalized).forEach {
                Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(onClick = { normalized?.let(onOpen) }, enabled = normalized != null && setup.ready) {
            Text("隔離して開く")
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("使い方", fontWeight = FontWeight.Bold)
                Text(
                    "・メールや SMS のリンクを押して「Isolink」を選ぶ\n" +
                        "・ほかのアプリの「共有」から Isolink を選ぶ\n" +
                        "・上の欄に URL を貼る\n\n" +
                        "開いたら、移動の経路（リダイレクト）と最後の URL を確かめられます。" +
                        "安全そうなら「外で開く」で普段のブラウザに渡せます。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "注意: 偽のログイン画面にパスワードを入れると、隔離していても漏れます。ここでは入力しないでください。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "VM: " + when (vmStatus.state) {
                    VmManager.State.STOPPED -> "停止中"
                    VmManager.State.STARTING -> "起動中"
                    VmManager.State.RUNNING -> "動作中"
                    VmManager.State.STOPPING -> "停止しています"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (vmStatus.state == VmManager.State.RUNNING && !setup.running) {
            OutlinedButton(onClick = graph::stopVm) { Text("VM を止める") }
        }
        vmStatus.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(24.dp))
    }
}
