package com.ttech.isolink

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ttech.isolink.browser.Links
import com.ttech.isolink.ui.IsolinkTheme
import com.ttech.isolink.ui.MainScreen

class MainActivity : ComponentActivity() {
    /** 外から渡された、これから開く URL */
    private var incoming by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming = urlFrom(intent)
        askNotificationPermission()
        setContent {
            IsolinkTheme {
                MainScreen(
                    graph = graph,
                    incoming = incoming,
                    onIncomingHandled = { incoming = null },
                    onOpenOutside = ::openOutside,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFrom(intent)?.let { incoming = it }
    }

    private fun urlFrom(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.dataString?.let(Links::normalize)
        Intent.ACTION_SEND -> Links.extractUrl(intent.getStringExtra(Intent.EXTRA_TEXT))?.let(Links::normalize)
        else -> null
    }

    /** 隔離せずに、ほかのブラウザで開く（このアプリ自身は候補から外す） */
    private fun openOutside(url: String) {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val chooser = Intent.createChooser(view, getString(R.string.open_outside_chooser))
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf<Parcelable>(ComponentName(this, MainActivity::class.java)))
        startActivity(chooser)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }
}
