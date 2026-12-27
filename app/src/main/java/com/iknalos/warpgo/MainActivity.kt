package com.iknalos.warpgo

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.net.VpnService
import android.os.Bundle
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
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        restoreSelection()
        binding.portGroup.setOnCheckedChangeListener { _, _ ->
            ui.edit().putString("mode", selectedMode()?.id ?: "auto").apply()
        }
        binding.toggleButton.setOnClickListener { onToggle() }
        binding.testAllButton.setOnClickListener { if (!busy) runTests(connect = false) }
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
    private fun selectedMode(): Mode? = modeButtons[binding.portGroup.checkedRadioButtonId]

    private fun restoreSelection() {
        val saved = Mode.fromId(ui.getString("mode", "auto"))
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
            val order = if (connect) {
                Mode.autoOrder(WarpManager.remembered(this@MainActivity, key))
            } else {
                Mode.entries.toList()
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
        val label = s.mode?.label ?: "tunnel"
        binding.statusDetail.text = "↓ ${bytes(s.rx)}    ↑ ${bytes(s.tx)}"
        when {
            // rx counts what came back through the tunnel, so this is real data, not just "up".
            s.rx > 0 -> setStatus("已连接 ✓ · $label", Tone.GOOD)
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
