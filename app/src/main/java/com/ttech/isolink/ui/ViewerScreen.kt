package com.ttech.isolink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ttech.isolink.AppGraph
import com.ttech.isolink.browser.BrowserSession
import com.ttech.isolink.browser.Links
import kotlinx.coroutines.delay

@Composable
fun ViewerScreen(
    graph: AppGraph,
    session: BrowserSession?,
    pendingUrl: String?,
    onStarted: () -> Unit,
    onClose: () -> Unit,
    onOpenOutside: (String) -> Unit,
) {
    val state = session?.state?.collectAsState()?.value ?: BrowserSession.State()
    var showText by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var showOutside by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        // 上: 今のページ
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                Links.host(state.url.ifEmpty { state.requestedUrl }).ifEmpty { "隔離ブラウザ" },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                state.url.ifEmpty { state.requestedUrl.ifEmpty { pendingUrl.orEmpty() } },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.url.isNotEmpty()) {
                Links.warnings(state.url).forEach {
                    Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        // 真ん中: 画面の画像
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val cssWidth = maxWidth.value.toInt().coerceAtLeast(200)
            val cssHeight = maxHeight.value.toInt().coerceAtLeast(200)

            LaunchedEffect(pendingUrl) {
                if (pendingUrl != null) {
                    graph.open(pendingUrl, cssWidth, cssHeight)
                    onStarted()
                }
            }

            LaunchedEffect(session, cssWidth, cssHeight) {
                if (pendingUrl == null) {
                    session?.resize(cssWidth, cssHeight)
                }
            }

            val frame = state.frame
            if (frame != null && state.error == null) {
                Image(
                    bitmap = frame.asImageBitmap(),
                    contentDescription = "リモート隔離ブラウザの画面",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(session) {
                            detectTapGestures { offset ->
                                val scale = with(density) { 1.dp.toPx() }
                                session?.tap(offset.x / scale.toDouble(), offset.y / scale.toDouble())
                            }
                        }
                        .pointerInput(session) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val scale = with(density) { 1.dp.toPx() }
                                session?.scroll(
                                    change.position.x / scale.toDouble(),
                                    change.position.y / scale.toDouble(),
                                    drag.x / scale.toDouble(),
                                    drag.y / scale.toDouble(),
                                )
                            }
                        },
                )
            } else {
                val retryUrl = state.requestedUrl.ifEmpty { pendingUrl.orEmpty() }
                StartingView(
                    state = state,
                    onRetry = {
                        if (retryUrl.isNotEmpty()) graph.open(retryUrl, cssWidth, cssHeight)
                    },
                    onClose = onClose,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        // 下: 操作
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TextButton(onClick = { session?.back() }) { Text("戻る") }
            TextButton(onClick = { session?.reload() }) { Text("再読込") }
            TextButton(onClick = { showText = true }) { Text("文字") }
            TextButton(onClick = { showRoute = true }) { Text("経路") }
            TextButton(onClick = { showOutside = true }, enabled = state.url.isNotEmpty()) { Text("外で開く") }
            TextButton(onClick = onClose) { Text("閉じる") }
        }
    }

    if (showText && session != null) TextDialog(session) { showText = false }
    if (showRoute) RouteDialog(state) { showRoute = false }
    if (showOutside) OutsideDialog(state.url, onOpenOutside) { showOutside = false }
}

@Composable
private fun StartingView(
    state: BrowserSession.State,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    Column(
        modifier.padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.error != null) {
            Text("開けませんでした", fontWeight = FontWeight.Bold)
            Text(state.error, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onRetry) { Text("再試行") }
                OutlinedButton(onClick = onClose) { Text("閉じる") }
            }
        } else {
            CircularProgressIndicator()
            Text(state.status)
            if (state.startMillis > 0) {
                Text("${(now - state.startMillis) / 1000} 秒", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "リモートサーバー上の使い捨てブラウザでページを開いています。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun TextDialog(session: BrowserSession, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("文字を送る") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("先にページの入力欄を押してから送ってください。パスワードは入れないでください。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { session.pressKey(BrowserSession.Key.BACKSPACE) }) { Text("1 字消す") }
                    TextButton(onClick = { session.pressKey(BrowserSession.Key.ENTER) }) { Text("Enter") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                session.typeText(text)
                text = ""
            }) { Text("送る") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun RouteDialog(state: BrowserSession.State, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移動の経路") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.history.isEmpty()) Text("まだありません")
                state.history.forEachIndexed { index, url ->
                    Text("${index + 1}. ${Links.readable(url)}", style = MaterialTheme.typography.bodySmall)
                }
                if (state.title.isNotEmpty()) Text("ページの題名: ${state.title}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun OutsideDialog(url: String, onOpenOutside: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("隔離せずに開きますか") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ほかのブラウザで開くと、ページはこの端末で直接動きます。宛先を確かめてください。", style = MaterialTheme.typography.bodySmall)
                Box(Modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp)) {
                    Text(url, style = MaterialTheme.typography.bodySmall)
                }
                Links.warnings(url).forEach {
                    Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onOpenOutside(url)
            }) { Text("ほかのブラウザで開く") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("URL", url))
                    onDismiss()
                }) { Text("コピー") }
                TextButton(onClick = onDismiss) { Text("やめる") }
            }
        },
    )
}
