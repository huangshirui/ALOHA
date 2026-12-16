package org.aloha.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.view.View
import androidx.webkit.WebViewAssetLoader
import org.aloha.assistant.footprint.FootprintService
import org.aloha.assistant.footprint.FootprintStore
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var footprint: LinearLayout
    private lateinit var status: TextView
    private var showingFootprint = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setFitsSystemWindows(true)
        }
        val nav = LinearLayout(this)
        nav.addView(Button(this).apply {
            text = "Assistant"
            setOnClickListener { showFootprint(false) }
        })
        nav.addView(Button(this).apply {
            text = "足迹 / Footprint"
            setOnClickListener { showFootprint(true) }
        })
        root.addView(nav)
        root.addView(TextView(this).apply { text = "开发版 / Local-only · AI 网络功能暂未接入" })
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !isLocal(request.url)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    if (request.method == "GET" && isLocal(request.url)) {
                        assets.shouldInterceptRequest(request.url)?.let { return it }
                    }
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                        emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
            }
        }
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        footprint = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(TextView(this@MainActivity).apply {
                text = "足迹 / Footprint\n本地采集实验版：仅在明确开启后记录。位置加密保存在本机，不上传。"
            })
            status = TextView(this@MainActivity)
            addView(status)
            addView(Button(this@MainActivity).apply {
                text = "开始记录 / Start"
                setOnClickListener { requestStart() }
            })
            addView(Button(this@MainActivity).apply {
                text = "停止记录 / Stop"
                setOnClickListener {
                    stopService(Intent(this@MainActivity, FootprintService::class.java))
                    status.text = "停止请求已发送 / Stop requested"
                }
            })
            addView(Button(this@MainActivity).apply {
                text = "刷新状态 / Refresh"
                setOnClickListener { refresh() }
            })
        }
        root.addView(footprint, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        web.loadUrl("https://appassets.androidplatform.net/index.html")
        showFootprint(state?.getBoolean("footprint") ?: false)
    }

    private fun isLocal(uri: android.net.Uri) =
        uri.scheme == "https" && uri.host == "appassets.androidplatform.net" &&
            uri.port == -1 && uri.userInfo == null

    private fun showFootprint(show: Boolean) {
        showingFootprint = show
        web.visibility = if (show) View.GONE else View.VISIBLE
        footprint.visibility = if (show) View.VISIBLE else View.GONE
        if (show) refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("footprint", showingFootprint)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized && showingFootprint) refresh()
    }

    private fun requestStart() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.ACCESS_FINE_LOCATION
            missing += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 7)
            status.text = "授权后请再次点击开始 / Grant permissions, then tap Start again"
            return
        }
        try {
            startForegroundService(Intent(this, FootprintService::class.java))
            status.text = "启动请求已发送 / Start requested"
        } catch (_: RuntimeException) {
            status.text = "系统拒绝启动 / Start rejected by system"
        }
    }

    private fun refresh() {
        val count = runCatching { FootprintStore(this).use { it.count() } }.getOrNull()
        status.text = "状态 / State: ${FootprintService.state}\n本地记录 / Local records: ${count ?: "unavailable"}\n${FootprintService.diagnostics}"
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
