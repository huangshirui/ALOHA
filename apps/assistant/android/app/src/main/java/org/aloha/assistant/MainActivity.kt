package org.aloha.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Toast
import android.text.InputType
import org.json.JSONObject
import org.aloha.assistant.footprint.ExperimentConfig
import org.aloha.assistant.footprint.SessionReports
import org.aloha.assistant.footprint.ProcessExitReports
import android.view.View
import androidx.webkit.WebViewAssetLoader
import org.aloha.assistant.footprint.FootprintService
import org.aloha.assistant.footprint.FootprintStore
import org.aloha.assistant.footprint.L1Export
import org.aloha.assistant.footprint.PerceptionSync
import org.aloha.assistant.footprint.SyncDiagnostics
import java.io.ByteArrayInputStream

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var footprint: ScrollView
    private lateinit var status: TextView
    private lateinit var syncStatus: TextView
    private var showingFootprint = false
    private var exporting = false
    private var askedOptionalActivityPermission = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Snapshot recent OS exit records before the bounded system history can rotate.
        val appContext=applicationContext
        Thread { runCatching { ProcessExitReports.collect(appContext) } }.start()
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
        root.addView(TextView(this).apply { text = "开发版 / Assistant AI 网络功能暂未接入" })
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
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(TextView(this@MainActivity).apply {
                text = "足迹 / Footprint\n本地采集实验版：仅在明确开启后记录。位置加密保存在本机；云同步需明确启用。"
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
                text = "实验配置 / Experiment settings"
                setOnClickListener { configure() }
            })
            addView(Button(this@MainActivity).apply {
                text = "导出实验指标 / Export session reports"
                setOnClickListener { export(false) }
            })
            addView(Button(this@MainActivity).apply {
                text = "导出全量数据 / Export all data"
                setOnClickListener { export(true) }
            })
            addView(Button(this@MainActivity).apply {
                text = "导出 L1 V1（HTML 轨迹）"
                setOnClickListener { exportL1(true) }
            })
            addView(Button(this@MainActivity).apply {
                text = "导出 L1 V1（JSON 数据）"
                setOnClickListener { exportL1(false) }
            })
            syncStatus=TextView(this@MainActivity)
            addView(syncStatus)
            addView(Button(this@MainActivity).apply {
                text="云同步设置 / Perception"
                setOnClickListener { configureSync() }
            })
            addView(Button(this@MainActivity).apply {
                text="立即同步 / Sync now"
                setOnClickListener { runCatching{PerceptionSync.now(this@MainActivity)};refreshSync() }
            })
            addView(Button(this@MainActivity).apply {
                text="暂停云同步 / Pause sync"
                setOnClickListener { runCatching{PerceptionSync.pause(this@MainActivity)};refreshSync() }
            })
            addView(Button(this@MainActivity).apply {
                text = "刷新状态 / Refresh"
                setOnClickListener { refresh();refreshSync() }
            })
        }
        footprint = ScrollView(this).apply { addView(panel) }
        root.addView(footprint, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        runCatching { PerceptionSync.schedule(this) }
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
        if (show) {refresh();refreshSync()}
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("footprint", showingFootprint)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized && showingFootprint) {refresh();refreshSync()}
    }

    private fun refreshSync() {
        if(!::syncStatus.isInitialized)return
        Thread {
            val text=runCatching{PerceptionSync.status(applicationContext)}.getOrDefault("云同步状态不可用")
            runOnUiThread{if(!isDestroyed)syncStatus.text=text}
        }.start()
    }
    private fun configureSync() {
        val panel=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(24,8,24,8)}
        val endpoint=EditText(this).apply{hint="HTTPS API 根地址";setText(PerceptionSync.endpoint(this@MainActivity));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI}
        val source=EditText(this).apply{hint="Source ID";setText(PerceptionSync.source(this@MainActivity));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS}
        val token=EditText(this).apply{hint="Device token（不显示）";inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        panel.addView(TextView(this).apply{text="仅将首次启用后新增的原始观测发送到你指定的 HTTPS 服务；本机历史数据不迁移。暂停会保留队列，已发出的请求可能完成。"})
        panel.addView(endpoint);panel.addView(source);panel.addView(token)
        val dialog=AlertDialog.Builder(this).setTitle("Perception 云同步").setView(panel)
            .setNegativeButton("取消",null).setPositiveButton("保存并启用",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val e=endpoint.text.toString();val src=source.text.toString();val t=token.text.toString()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
            Thread {
                val ok=runCatching{PerceptionSync.configure(applicationContext,e,src,t)}.isSuccess
                runOnUiThread{if(!isDestroyed){if(ok){token.text.clear();dialog.dismiss();refreshSync()}else{token.error="配置无效或保存失败";dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true}}}
            }.start()
        }}
        dialog.show()
    }
    private fun configure() {
        if (FootprintService.busy || exporting) {
            toast("请先停止记录并等待完成 / Stop and wait first")
            return
        }
        val presets = arrayOf("V8 路线质量（默认） / Route quality", "高精度 / Precise", "省电 / Economy",
            "V1 Enhanced（原版）", "V1 Legacy（旧 API）", "持续 GPS / Continuous GPS",
            "纯被动 / Passive only", "V2 均衡（对照） / Balanced", "V3 均衡（对照） / Balanced", "V4 均衡（对照） / Balanced", "V5 均衡（对照） / Balanced", "编辑当前参数 / Edit current",
            "导入配置 JSON / Import JSON", "导出当前配置 JSON / Export JSON", "V6 均衡（对照） / Balanced", "V7 信息需求（对照） / Information demand")
        AlertDialog.Builder(this).setTitle("选择实验预设 / Preset")
            .setItems(presets) { _, which ->
                when(which) {
                    12 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE);type="*/*"
                    },83)
                    13 -> startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE);type="application/json"
                        putExtra(Intent.EXTRA_TITLE,"footprint-config.json")
                    },84)
                    else -> runCatching {
                        val selected = when (which) {
                            0 -> ExperimentConfig.v8()
                            1 -> ExperimentConfig.precise()
                            2 -> ExperimentConfig.economy()
                            3 -> ExperimentConfig.v1()
                            4 -> ExperimentConfig.legacy()
                            5 -> ExperimentConfig.continuous()
                            6 -> ExperimentConfig.passive()
                            7 -> ExperimentConfig.v2()
                            8 -> ExperimentConfig.v3()
                            9 -> ExperimentConfig.v4()
                            10 -> ExperimentConfig.v5()
                            14 -> ExperimentConfig.v6()
                            15 -> ExperimentConfig()
                            else -> ExperimentConfig.load(this)
                        }
                        editConfig(selected)
                    }.onFailure { toast("无法读取配置 / Invalid configuration") }
                }
            }.setNegativeButton("取消 / Cancel", null).show()
    }

    private fun editConfig(selected:ExperimentConfig) {
        val editor = EditText(this).apply {
            setText(selected.json().toString(2))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 8
            maxLines = 14
            setHorizontallyScrolling(false)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("参数（秒、米、米/秒） / Configuration")
            .setView(editor).setNegativeButton("取消 / Cancel", null)
            .setPositiveButton("保存 / Save", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    check(!FootprintService.busy && !exporting)
                    val config = ExperimentConfig.parse(JSONObject(editor.text.toString()))
                    check(ExperimentConfig.save(this, config))
                    dialog.dismiss()
                    refresh()
                } catch (_: Exception) {
                    editor.error = "配置无效或正在采集 / Invalid configuration or busy"
                }
            }
        }
        dialog.show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun export(raw: Boolean) {
        if (FootprintService.busy || exporting) {
            toast("请先停止记录并等待完成 / Stop and wait first")
            return
        }
        AlertDialog.Builder(this).setTitle("导出 / Export")
            .setMessage(if (raw) "导出全部历史原始位置、实验报告与诊断事件为未加密 JSONL。包含敏感坐标，请选择本机私密目录，不要传到公开仓库。"
                else "导出全部实验报告（不含坐标），仍包含采集时段、设备及电量信息。请保存在私密目录。")
            .setNegativeButton("取消 / Cancel", null).setPositiveButton("选择保存位置 / Choose file") { _, _ ->
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, if (raw) "footprint-fixes.jsonl" else "footprint-reports.jsonl")
                }, if (raw) 81 else 82)
            }.show()
    }

    private fun exportL1(html:Boolean) {
        if(FootprintService.busy || exporting) { toast("请先停止记录并等待完成 / Stop and wait first");return }
        AlertDialog.Builder(this).setTitle("L1 V1 本地生成 / Derive trace")
            .setMessage("基于本机所有历史 L0 生成推断停留、移动、中断；不修改原始数据。导出含敏感位置，请保存到私密目录。")
            .setNegativeButton("取消 / Cancel",null).setPositiveButton("保存 / Save") { _,_ ->
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type=if(html)"text/html" else "application/json"
                    putExtra(Intent.EXTRA_TITLE,if(html)"aloha-trace-l1-v1.html" else "aloha-trace-l1-v1.json")
                },if(html)85 else 86)
            }.show()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode !in 81..86 || resultCode != RESULT_OK) return
        if (FootprintService.busy || exporting) { toast("正在采集 / Busy"); return }
        if(requestCode==83 || requestCode==84) {
            exporting=true
            Thread {
                val result=runCatching {
                    if(requestCode==83) {
                        val json=requireNotNull(contentResolver.openInputStream(uri)).bufferedReader(Charsets.UTF_8).use { reader ->
                            val buffer=CharArray(4096);val text=StringBuilder()
                            while(true) {
                                val n=reader.read(buffer);if(n<0)break
                                text.append(buffer,0,n);require(text.length<=65536)
                            }
                            text.toString()
                        }
                        ExperimentConfig.parse(JSONObject(json))
                    } else {
                        requireNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter(Charsets.UTF_8).use {
                            it.write(ExperimentConfig.load(this).json().toString(2))
                        }
                        null
                    }
                }
                runOnUiThread {
                    exporting=false
                    if(!isDestroyed) result.onSuccess { config ->
                        if(config!=null) editConfig(config) else toast("配置已导出 / Configuration exported")
                    }.onFailure { toast("配置文件无效或读写失败 / Invalid file or I/O failure") }
                }
            }.start()
            return
        }
        exporting = true
        Thread {
            val success = runCatching {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { writer ->
                    when(requestCode) {
                        85 -> L1Export.writeHtml(this,writer)
                        86 -> L1Export.writeJson(this,writer)
                        else -> {
                            SessionReports.export(this, writer)
                            ProcessExitReports.export(this, writer)
                            SyncDiagnostics.export(this, writer)
                            if (requestCode == 81) FootprintStore(this).use { it.exportJsonLines(writer) }
                        }
                    }
                }
            }.isSuccess
            runOnUiThread {
                exporting = false
                if (!isDestroyed) toast(if (success) "导出完成 / Exported" else "导出失败，文件可能不完整 / Export failed, file may be incomplete")
            }
        }.start()
    }

    private var askedOptionalBluetoothPermission=false
    private fun requestStart() {
        if (FootprintService.busy || exporting) { toast("正在采集或导出 / Busy"); return }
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
        val cfg = runCatching { ExperimentConfig.load(this) }.getOrNull()
        if (Build.VERSION.SDK_INT >= 29 && cfg != null && cfg.algorithmVersion >= 5 && cfg.useStepCounter &&
            cfg.mode == ExperimentConfig.Mode.ADAPTIVE && !askedOptionalActivityPermission &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            askedOptionalActivityPermission = true
            requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 8)
            status.text = "活动识别可选，授权或拒绝后再次点击开始 / Activity permission optional; tap Start again"
            return
        }
        if(Build.VERSION.SDK_INT>=31 && cfg?.algorithmVersion==8 && !askedOptionalBluetoothPermission &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED) {
            askedOptionalBluetoothPermission=true
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT),9)
            status.text="蓝牙事件授权可选 / Bluetooth permission optional; tap Start again"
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
        val last = runCatching { SessionReports.latest(this)?.let { JSONObject(it).optString("summary") } }.getOrNull()
        val summary = if (FootprintService.diagnostics == "No session") last ?: "No session" else FootprintService.diagnostics
        val selected = runCatching { ExperimentConfig.load(this) }.getOrNull()
        status.text = "状态 / State: ${FootprintService.state}\n本地记录 / Local records: ${count ?: "unavailable"}\n" +
            "下次配置 / Next: ${selected?.label()} · V${selected?.algorithmVersion} · ${selected?.mode}\n$summary"
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
