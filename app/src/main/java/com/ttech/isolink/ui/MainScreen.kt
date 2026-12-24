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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ttech.isolink.AppGraph
import com.ttech.isolink.browser.Links
import com.ttech.isolink.settings.ServerSettings
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    graph: AppGraph,
    incoming: String?,
    onIncomingHandled: () -> Unit,
    onOpenOutside: (String) -> Unit,
) {
    val config by graph.settings.config.collectAsState()
    val session by graph.session.collectAsState()
    var pending by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(incoming) {
        if (incoming != null) {
            pending = incoming
            onIncomingHandled()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val target = pending
        if ((session != null || target != null) && config.isConfigured) {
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
            HomeScreen(graph, config, waitingUrl = target, onOpen = { pending = it })
        }
    }
}

@Composable
private fun HomeScreen(
    graph: AppGraph,
    config: ServerSettings.Config,
    waitingUrl: String?,
    onOpen: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }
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
            "怪しいリンクを、リモート隔離サーバー上の使い捨てブラウザ（Chromium）で開きます。" +
                "ページのプログラムはサーバー側だけで動き、この端末に届くのは画面の画像と URL だけです。",
            style = MaterialTheme.typography.bodyMedium,
        )

        if (!config.isConfigured) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("はじめにサーバー設定が必要です", fontWeight = FontWeight.Bold)
                    Text(
                        "接続先のサーバー URL とアクセストークンを入力して保存してください。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (waitingUrl != null) {
                        Text("設定を保存すると、次の URL を開けます: $waitingUrl", style = MaterialTheme.typography.bodySmall)
                    }
                    ServerConfigFields(
                        initialUrl = config.serverUrl,
                        initialToken = config.accessToken,
                        onTest = graph::testConnection,
                        onSave = { url, token -> graph.settings.save(url, token) },
                    )
                }
            }
        }

        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("開く URL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = {
                if (config.isConfigured) normalized?.let(onOpen)
            }),
            modifier = Modifier.fillMaxWidth(),
        )
        if (normalized != null) {
            Links.warnings(normalized).forEach {
                Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(onClick = { normalized?.let(onOpen) }, enabled = normalized != null && config.isConfigured) {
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

        if (config.isConfigured) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "接続先: ${config.serverUrl}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                OutlinedButton(onClick = { showSettingsDialog = true }) { Text("サーバー設定") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = { Text("サーバー設定") },
            text = {
                ServerConfigFields(
                    initialUrl = config.serverUrl,
                    initialToken = config.accessToken,
                    onTest = graph::testConnection,
                    onSave = { url, token ->
                        graph.settings.save(url, token)
                        showSettingsDialog = false
                    },
                )
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showSettingsDialog = false }) { Text("閉じる") } },
        )
    }
}

@Composable
private fun ServerConfigFields(
    initialUrl: String,
    initialToken: String,
    onTest: suspend (String, String) -> Result<String>,
    onSave: (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var urlText by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var tokenText by rememberSaveable(initialToken) { mutableStateOf(initialToken) }
    var showToken by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testIsError by remember { mutableStateOf(false) }

    val normalizedUrl = Links.normalizeServerUrl(urlText)
    val canAct = normalizedUrl != null && tokenText.isNotBlank() && !testing

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = urlText,
            onValueChange = { urlText = it; testMessage = null },
            label = { Text("サーバー URL (https://)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = tokenText,
            onValueChange = { tokenText = it; testMessage = null },
            label = { Text("アクセストークン") },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showToken = !showToken }) {
                    Text(if (showToken) "隠す" else "表示")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (urlText.isNotBlank() && normalizedUrl == null) {
            Text("https:// で始まるサーバー URL を入力してください", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        testMessage?.let { msg ->
            Text(
                msg,
                color = if (testIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = canAct,
                onClick = {
                    val u = normalizedUrl ?: return@OutlinedButton
                    testing = true
                    testMessage = null
                    scope.launch {
                        val res = onTest(u, tokenText)
                        testing = false
                        testIsError = res.isFailure
                        testMessage = res.fold(onSuccess = { it }, onFailure = { it.message ?: "接続失敗" })
                    }
                },
            ) { Text(if (testing) "確認中…" else "接続テスト") }
            Button(
                enabled = canAct,
                onClick = { normalizedUrl?.let { onSave(it, tokenText) } },
            ) { Text("保存") }
        }
    }
}
