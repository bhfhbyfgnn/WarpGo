package com.iknalos.warpgo

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.net.VpnService
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.iknalos.warpgo.databinding.ActivityMainBinding
import com.iknalos.warpgo.update.UpdateInfo
import com.iknalos.warpgo.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private enum class Tone(val color: Int) {
        IDLE(0xFF757575.toInt()),
        GOOD(0xFF2E7D32.toInt()),
        WARN(0xFFE65100.toInt()),
        ERROR(0xFFC62828.toInt()),
    }

    private lateinit var binding: ActivityMainBinding
    private var busy = false
    private var wasRunning = false
    private var afterVpnPermission: (() -> Unit)? = null
    private var poller: Job? = null
    private var available: UpdateInfo? = null
    private var pendingApk: File? = null
    private val ui by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private val customButtons = mutableMapOf<Int, WarpManager.CustomNode>()
    private val customViews = mutableListOf<View>()
    private var lastLatencyMs: Long? = null
    private var lastLatencyMode: Mode? = null

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val action = afterVpnPermission
            afterVpnPermission = null
            if (result.resultCode == RESULT_OK && action != null) action()
            else setStatus("VPN 权限被拒绝", Tone.ERROR)
        }

    private val modeButtons by lazy {
        mapOf(
            binding.port4500.id to Mode.WG_4500,
            binding.port2408.id to Mode.WG_2408,
            binding.port500.id to Mode.WG_500,
            binding.masqueH3.id to Mode.MASQUE_H3,
            binding.masqueH2.id to Mode.MASQUE_H2,
            binding.node1921.id to Mode.N_192_1,
            binding.node1931.id to Mode.N_193_1,
            binding.node1951.id to Mode.N_195_1,
            binding.node2041.id to Mode.N_204_1,
            binding.node961.id to Mode.N_96_1,
            binding.node971.id to Mode.N_97_1,
            binding.node981.id to Mode.N_98_1,
            binding.node991.id to Mode.N_99_1,
            binding.node1921p.id to Mode.N_192_1_P,
            binding.node1931p.id to Mode.N_193_1_P,
            binding.node1951p.id to Mode.N_195_1_P,
            binding.node2041p.id to Mode.N_204_1_P,
            binding.node961p.id to Mode.N_96_1_P,
            binding.node971p.id to Mode.N_97_1_P,
            binding.node981p.id to Mode.N_98_1_P,
            binding.node991p.id to Mode.N_99_1_P,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.bgImage.setRenderEffect(
                RenderEffect.createBlurEffect(60f, 60f, Shader.TileMode.CLAMP)
            )
        }

        rebuildCustomNodes()
        restoreSelection()
        binding.portGroup.setOnCheckedChangeListener { _, checkedId ->
            customButtons[checkedId]?.let { WarpManager.setCustomHost(this, it.host) }
            ui.edit().putString("mode", selectedMode()?.id ?: "auto").apply()
        }
        binding.toggleButton.setOnClickListener { onToggle() }
        binding.testAllButton.setOnClickListener { if (!busy) runTests(connect = false) }
        binding.manageNodesButton.setOnClickListener { showNodeManager() }
        binding.resetButton.setOnClickListener {
            if (WarpManager.stats().running) {
                toast("请先断开连接")
            } else {
                WarpManager.resetRegistration(this)
                setStatus("账号已清除，下次连接时会重新注册。", Tone.IDLE)
            }
        }
        binding.showLogButton.setOnClickListener { showLog() }
        binding.checkUpdatesButton.setOnClickListener { checkForUpdate(manual = true) }
        binding.updateNow.setOnClickListener { startUpdate() }
        binding.updateLater.setOnClickListener { binding.updateBanner.visibility = View.GONE }
        binding.buildText.text = "Build ${Updater.installedBuild(this)}"

        checkForUpdate(manual = false)
    }

    override fun onResume() {
        super.onResume()
        poller?.cancel()
        poller = lifecycleScope.launch {
            while (isActive) {
                refreshState()
                delay(1000)
            }
        }
        pendingApk?.let {
            if (Updater.canInstall(this)) {
                pendingApk = null
                Updater.install(this, it)
            }
        }
    }

    override fun onPause() {
        poller?.cancel()
        super.onPause()
    }

    /** The chosen option, or null for Auto. */
    private fun selectedMode(): Mode? {
        val id = binding.portGroup.checkedRadioButtonId
        customButtons[id]?.let { n -> return WarpManager.customModeForPort(n.port) }
        return modeButtons[id]
    }

    private fun restoreSelection() {
        val saved = Mode.fromId(ui.getString("mode", "auto"))
        if (saved != null && saved.isCustom) {
            val host = WarpManager.customHost(this)
            val b = customButtons.entries.firstOrNull {
                WarpManager.customModeForPort(it.value.port) == saved && it.value.host == host
            }?.key
            if (b != null) { binding.portGroup.check(b); return }
        }
        val button = modeButtons.entries.firstOrNull { it.value == saved }?.key ?: binding.modeAuto.id
        binding.portGroup.check(button)
    }

    private fun onToggle() {
        if (busy) return
        if (WarpManager.stats().running) {
            WarpManager.disconnect(this)
            return
        }
        withVpnPermission {
            val mode = selectedMode()
            if (mode == null) runTests(connect = true) else startTunnel(mode)
        }
    }

    private fun withVpnPermission(action: () -> Unit) {
        val intent = VpnService.prepare(this)
        if (intent == null) {
            action()
        } else {
            afterVpnPermission = action
            vpnPermission.launch(intent)
        }
    }

    private fun startTunnel(mode: Mode) {
        if (lastLatencyMode != mode) { lastLatencyMode = null; lastLatencyMs = null }
        WarpManager.connect(this, mode)
        setStatus("连接中 · ${mode.label}…", Tone.IDLE)
    }

    /**
     * Tests the options one at a time. Auto (connect = true) stops at the first
     * one that passes data and connects with it; "测试所有选项" runs them all.
     */
    private fun runTests(connect: Boolean) {
        lifecycleScope.launch {
            setBusy(true)
            if (WarpManager.stats().running) {
                WarpManager.disconnect(this@MainActivity)
                withContext(Dispatchers.IO) { waitUntilStopped() }
            }
            val key = WarpManager.networkKey(this@MainActivity)
            val customPorts = WarpManager.customNodes(this@MainActivity)
                .mapNotNull { WarpManager.customModeForPort(it.port) }.toSet()
            val order = if (connect) {
                Mode.autoOrder(WarpManager.remembered(this@MainActivity, key))
            } else {
                Mode.entries.filter { !it.isCustom || it in customPorts }
            }
            val lines = mutableListOf<String>()
            var winner: Mode? = null
            for (m in order) {
                setStatus("测试中 ${m.label}…", Tone.IDLE)
                showResults(lines + "…  ${m.label}")
                val r = withContext(Dispatchers.IO) { WarpManager.probe(applicationContext, m) }
                lines += if (r.ok) "✓  ${m.label} (${r.ms} ms)" else "✗  ${m.label}: ${r.detail}"
                showResults(lines)
                if (r.ok && winner == null) {
                    winner = m
                    lastLatencyMode = m
                    lastLatencyMs = r.ms
                    if (connect) break
                }
            }
            setBusy(false)
            val found = winner
            if (found == null) {
                setStatus("当前网络下没有可用的连接方式", Tone.ERROR)
                return@launch
            }
            WarpManager.remember(this@MainActivity, key, found)
            if (connect) startTunnel(found) else setStatus("${found.label} 可用", Tone.GOOD)
        }
    }


    // ---- custom nodes ---------------------------------------------------------

    private fun rebuildCustomNodes() {
        for (v in customViews) binding.portGroup.removeView(v)
        customViews.clear()
        customButtons.clear()
        for (n in WarpManager.customNodes(this)) {
            if (WarpManager.customModeForPort(n.port) == null) continue
            val rb = RadioButton(this)
            rb.id = View.generateViewId()
            rb.text = "${n.name} · ${n.host}:${n.port}"
            rb.layoutParams = RadioGroup.LayoutParams(
                RadioGroup.LayoutParams.MATCH_PARENT,
                RadioGroup.LayoutParams.WRAP_CONTENT,
            )
            binding.portGroup.addView(rb)
            customViews.add(rb)
            customButtons[rb.id] = n
        }
    }

    private fun showNodeManager() {
        val nodes = WarpManager.customNodes(this).toMutableList()
        val labels = nodes.map { "${it.name} · ${it.host}:${it.port}" } + "＋ 添加节点" + "导入 WireGuard 配置"
        AlertDialog.Builder(this)
            .setTitle("节点管理")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which == nodes.size -> showNodeEditor(null)
                    which == nodes.size + 1 -> showImportDialog()
                    else -> AlertDialog.Builder(this).setTitle(labels[which])
                        .setItems(arrayOf("编辑", "删除")) { _, op ->
                            if (op == 0) {
                                showNodeEditor(which)
                            } else {
                                nodes.removeAt(which)
                                WarpManager.saveCustomNodes(this, nodes)
                                rebuildCustomNodes()
                                restoreSelection()
                                toast("已删除")
                            }
                        }.show()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showNodeEditor(index: Int?) {
        val nodes = WarpManager.customNodes(this).toMutableList()
        val n = index?.let { nodes.getOrNull(it) }
        val ll = LinearLayout(this)
        ll.orientation = LinearLayout.VERTICAL
        fun field(hint: String, value: String, type: Int): EditText {
            val e = EditText(this)
            e.hint = hint
            e.setText(value)
            e.inputType = type
            ll.addView(e)
            return e
        }
        val nameE = field("名称", n?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val hostE = field("服务器 IP（如 162.159.192.1）", n?.host ?: "", InputType.TYPE_CLASS_TEXT)
        val portE = field("端口（2408/1701/500/4500）", (n?.port ?: 2408).toString(), InputType.TYPE_CLASS_NUMBER)
        AlertDialog.Builder(this)
            .setTitle(if (n == null) "添加节点" else "编辑节点")
            .setView(ll)
            .setPositiveButton("保存") { _, _ ->
                val host = hostE.text.toString().trim()
                val port = portE.text.toString().trim().toIntOrNull() ?: 2408
                if (host.isEmpty()) {
                    toast("请填写服务器 IP")
                    return@setPositiveButton
                }
                if (WarpManager.customModeForPort(port) == null) {
                    toast("端口只支持 2408/1701/500/4500")
                    return@setPositiveButton
                }
                val nn = WarpManager.CustomNode(nameE.text.toString().trim().ifEmpty { host }, host, port)
                if (index == null) nodes.add(nn) else nodes[index] = nn
                WarpManager.saveCustomNodes(this, nodes)
                rebuildCustomNodes()
                restoreSelection()
                toast("已保存")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showImportDialog() {
        val e = EditText(this)
        e.hint = "[Peer]\nEndpoint = 162.159.192.1:2408"
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        e.minLines = 5
        AlertDialog.Builder(this)
            .setTitle("导入 WireGuard 配置")
            .setView(e)
            .setPositiveButton("导入") { _, _ ->
                val text = e.text.toString()
                val m = Regex("(?im)^\\s*Endpoint\\s*=\\s*([^:\\s]+):(\\d+)\\s*$").find(text)
                val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
                val host = m?.groupValues?.get(1) ?: line.substringBefore(":")
                val port = m?.groupValues?.get(2)?.toIntOrNull() ?: 2408
                if (host.isBlank() || WarpManager.customModeForPort(port) == null) {
                    toast("没找到可用 Endpoint（端口只支持 2408/1701/500/4500）")
                    return@setPositiveButton
                }
                val nodes = WarpManager.customNodes(this).toMutableList()
                nodes.add(WarpManager.CustomNode("导入节点", host, port))
                WarpManager.saveCustomNodes(this, nodes)
                rebuildCustomNodes()
                restoreSelection()
                toast("已导入")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun waitUntilStopped() {
        repeat(30) {
            if (!WarpManager.stats().running) return
            Thread.sleep(100)
        }
    }

    private fun refreshState() {
        val s = WarpManager.stats()
        binding.toggleButton.text = if (s.running) "断开" else "连接"
        binding.statusDetail.visibility = if (s.running) View.VISIBLE else View.GONE
        if (busy) return
        if (!s.running) {
            val error = WarpManager.lastError
            when {
                error != null -> setStatus("失败：$error", Tone.ERROR)
                wasRunning -> setStatus("已断开", Tone.IDLE)
            }
            wasRunning = false
            return
        }
        wasRunning = true
        val label = if (s.mode?.isCustom == true) WarpManager.customHost(this).ifBlank { "自定义节点" } else s.mode?.label ?: "tunnel"
        binding.statusDetail.text = "↓ ${bytes(s.rx)}    ↑ ${bytes(s.tx)}"
        when {
            // rx counts what came back through the tunnel, so this is real data, not just "up".
            s.rx > 0 -> {
                val lat = if (lastLatencyMode?.id == s.mode?.id) lastLatencyMs else null
                setStatus("已连接 ✓ · $label" + (lat?.let { " · 延迟 ${it}ms" } ?: ""), Tone.GOOD)
            }
            s.seconds >= 10 && s.tx > 0 ->
                setStatus("$label 已建立，但没有数据返回。试试「自动」。", Tone.WARN)
            else -> setStatus("连接中 · $label…", Tone.IDLE)
        }
    }

    private fun showResults(lines: List<String>) {
        binding.resultsText.visibility = View.VISIBLE
        binding.resultsText.text = lines.joinToString("\n")
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.toggleButton.isEnabled = !value
        binding.testAllButton.isEnabled = !value
        binding.progress.visibility = if (value) View.VISIBLE else View.GONE
    }

    private fun setStatus(text: String, tone: Tone) {
        binding.statusText.text = text
        binding.statusText.setTextColor(tone.color)
    }

    private fun showLog() {
        val log = WarpManager.logs().ifBlank { "(empty)" }
        val view = TextView(this).apply {
            text = log
            setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(32, 16, 32, 16)
        }
        AlertDialog.Builder(this)
            .setTitle("引擎日志")
            .setView(ScrollView(this).apply { addView(view) })
            .setNeutralButton("复制") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("WarpGo 日志", log))
                toast("日志已复制")
            }
            .setPositiveButton("关闭", null)
            .show()
    }

    // ---- updates --------------------------------------------------------------

    private fun checkForUpdate(manual: Boolean) {
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { Updater.check() }
            } catch (e: IOException) {
                if (manual) toast("检查更新失败：${e.message}")
                return@launch
            }
            if (info != null && info.build > Updater.installedBuild(this@MainActivity)) {
                available = info
                binding.updateText.text = buildString {
                    append("WarpGo ${info.version} 可用。")
                    if (info.notes.isNotBlank()) append("\n${info.notes}")
                }
                binding.updateBanner.visibility = View.VISIBLE
            } else if (manual) {
                toast("WarpGo 已是最新版本")
            }
        }
    }

    private fun startUpdate() {
        val info = available ?: return
        binding.updateNow.isEnabled = false
        binding.updateProgress.visibility = View.VISIBLE
        binding.updateProgress.isIndeterminate = true
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    Updater.download(applicationContext, info) { p ->
                        runOnUiThread {
                            binding.updateProgress.isIndeterminate = p < 0
                            if (p >= 0) binding.updateProgress.progress = (p * 1000).toInt()
                        }
                    }
                }
                if (Updater.canInstall(this@MainActivity)) {
                    Updater.install(this@MainActivity, apk)
                } else {
                    pendingApk = apk
                    toast("请允许 WarpGo 安装更新，然后返回")
                    Updater.openInstallPermission(this@MainActivity)
                }
            } catch (e: IOException) {
                binding.updateText.text = "更新失败：${e.message}"
            } finally {
                binding.updateNow.isEnabled = true
                binding.updateProgress.visibility = View.GONE
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun bytes(n: Long): String = when {
        n >= 1L shl 30 -> "%.1f GB".format(n / (1L shl 30).toDouble())
        n >= 1L shl 20 -> "%.1f MB".format(n / (1L shl 20).toDouble())
        n >= 1L shl 10 -> "%.0f KB".format(n / (1L shl 10).toDouble())
        else -> "$n B"
    }
}
