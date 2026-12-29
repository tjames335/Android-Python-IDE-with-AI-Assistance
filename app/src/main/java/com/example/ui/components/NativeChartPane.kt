package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

private const val CHART_URL = "https://pypocket.invalid/chart"

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun NativeChartPane(files: List<String>, clear: () -> Unit, modifier: Modifier) {
    var index by remember(files) { mutableIntStateOf(files.lastIndex) }
    val name = files[index]
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ index-- }, enabled = index > 0) { Text("Prev") }
            Text("${index + 1} / ${files.size}")
            TextButton({ index++ }, enabled = index < files.lastIndex) { Text("Next") }
            Spacer(Modifier.weight(1f))
            TextButton(clear) { Text("Clear") }
        }
        key(name) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val chart = File(context.cacheDir, "charts/$name")
                    val html = name.endsWith(".html")
                    WebView(context).apply {
                        settings.apply {
                            javaScriptEnabled = html
                            allowFileAccess = false
                            allowContentAccess = false
                            blockNetworkLoads = true
                            builtInZoomControls = !html
                            displayZoomControls = false
                            useWideViewPort = !html
                            loadWithOverviewMode = !html
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                                if (request.url.toString() != CHART_URL) return WebResourceResponse("text/plain", "utf-8", null)
                                val stream = runCatching { chart.inputStream() }.getOrNull()
                                    ?: return WebResourceResponse("text/plain", "utf-8",
                                        "Chart expired. Run the script again.".byteInputStream())
                                return WebResourceResponse(if (html) "text/html" else "image/png",
                                    if (html) "utf-8" else null, stream)
                            }
                        }
                        loadUrl(CHART_URL)
                    }
                },
                onReset = null,
                onRelease = { it.destroy() }
            )
        }
    }
}
