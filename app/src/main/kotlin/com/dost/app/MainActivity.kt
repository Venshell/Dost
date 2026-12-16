package com.dost.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dost.driver.DostHost
import com.dost.ui.DostApp
import com.dost.ui.DostCallbacks
import com.dost.ui.DostUiState
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Compose shell entry. State comes from the driver facade (DostHost),
 * refreshed every second and on resume; every action goes back through
 * DostHost setters or system-settings intents. The legacy driver
 * MainActivity stays reachable for dual-track rollback.
 */
class MainActivity : ComponentActivity() {

    private var uiState by mutableStateOf(DostUiState())
    private var installedApps: List<Pair<String, String>> = emptyList()

    private val pickBallImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                    .edit().putString(KEY_BALL_IMAGE, uri.toString()).apply()
                toast("已保存所选图片，形象接入后将优先使用它。")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refresh()
        setContent {
            LaunchedEffect(Unit) {
                installedApps = withContext(Dispatchers.IO) {
                    runCatching {
                        DostHost.installedApps(this@MainActivity)
                            .map { row -> (row.getOrNull(0) ?: "") to (row.getOrNull(1) ?: "") }
                            .filter { it.second.isNotBlank() }
                    }.getOrDefault(emptyList())
                }
                refresh()
                while (true) {
                    delay(1000)
                    refresh()
                }
            }
            DostApp(state = uiState, callbacks = callbacks)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val snap = runCatching { DostHost.snapshot(this) }.getOrNull() ?: return
        val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
        uiState = DostUiState(
            tier = snap.tier,
            approvalMode = snap.approvalMode ?: "delegate",
            paused = snap.paused,
            ballAlways = snap.ballAlways,
            showOverlay = snap.showOverlay,
            shizukuEnabled = snap.shizukuEnabled,
            accessibilityOn = snap.accessibilityOn,
            setupCompleted = snap.setupCompleted,
            useComposeOverlay = snap.useComposeOverlay,
            genericShell = snap.genericShell,
            notificationState = snap.notificationState,
            pairingCode = snap.pairingCode ?: "",
            hostname = snap.hostname ?: "",
            virtualRunning = snap.virtualRunning,
            onboardingStep = prefs.getInt(KEY_ONBOARDING_STEP, 0),
            sensitiveModes = runCatching { DostHost.sensitiveModes(this) }.getOrDefault(emptyMap()),
            installedApps = installedApps,
            versionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName ?: ""
            }.getOrDefault(""),
        )
    }

    private val callbacks = DostCallbacks(
        onTierChange = { DostHost.setTier(this, it); refresh() },
        onApprovalModeChange = { DostHost.setApprovalMode(this, it); refresh() },
        onPausedChange = { DostHost.setPaused(this, it); refresh() },
        onBallAlwaysChange = { DostHost.setBallAlways(this, it); refresh() },
        onShowOverlayChange = { DostHost.setShowOverlay(this, it); refresh() },
        onUseComposeOverlayChange = { DostHost.setUseComposeOverlay(this, it); refresh() },
        onGenericShellChange = { DostHost.setGenericShell(this, it); refresh() },
        onSetupCompleted = { DostHost.setSetupCompleted(this, it); refresh() },
        onEmergencyStop = {
            DostHost.emergencyStop(this)
            toast("已紧急停止：虚拟屏与待授权请求已清除。")
            refresh()
        },
        onSensitiveModeChange = { pkg, mode ->
            DostHost.setSensitiveMode(this, pkg, mode)
            refresh()
        },
        onOnboardingStepChange = { step ->
            getSharedPreferences(UI_PREFS, MODE_PRIVATE)
                .edit().putInt(KEY_ONBOARDING_STEP, step).apply()
        },
        onOpenAccessibilitySettings = {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        onOpenNotificationSettings = {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        onOpenShizuku = {
            val launch = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            if (launch != null) {
                startActivity(launch)
            } else {
                toast("未找到 Shizuku 应用，请先从官方渠道安装并启动服务。")
            }
        },
        onPickBallImage = { pickBallImage.launch("image/*") },
        onOpenDefaultAssistantSettings = {
            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            runCatching { startActivity(intent) }
                .onFailure { toast("无法打开默认应用设置，请在系统设置中手动设置。") }
        },
        onTestConnection = { testConnection() },
        onOpenLegacyUi = {
            startActivity(Intent(this, com.dost.driver.MainActivity::class.java))
        },
    )

    /**
     * Real local round-trip: is the bridge service actually running, is a
     * pairing code issued, and does the configured hostname resolve?
     * Reports exactly what was found; no fake celebration.
     */
    private fun testConnection(): String {
        val snap = runCatching { DostHost.snapshot(this) }.getOrNull()
            ?: return "测试失败：无法读取本地状态。请重启 Dost 后重试。"
        val serviceRunning = isBridgeServiceRunning()
        val lines = mutableListOf<String>()
        lines += if (serviceRunning) {
            "本地服务：运行中。"
        } else {
            "本地服务：未运行。打开旧版界面启动服务，或重启 Dost。"
        }
        lines += if (!snap.pairingCode.isNullOrBlank()) {
            "配对码：已生成（${snap.pairingCode}）。"
        } else {
            "配对码：尚未生成，agent 暂时无法配对。"
        }
        val hostname = snap.hostname.orEmpty()
        if (hostname.isBlank()) {
            lines += "连接地址：尚未配置，只能等待本地配对。"
        } else {
            val resolved = runCatching {
                InetAddress.getByName(hostname).hostAddress
            }.getOrNull()
            lines += if (resolved != null) {
                "连接地址：$hostname 可解析（$resolved）。"
            } else {
                "连接地址：$hostname 当前无法解析，检查网络或隧道服务后重试。"
            }
        }
        lines += if (snap.virtualRunning) "虚拟屏：运行中。" else "虚拟屏：未运行（agent 开始任务时自动创建）。"
        return lines.joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun isBridgeServiceRunning(): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return runCatching {
            manager.getRunningServices(Int.MAX_VALUE).any {
                it.service.className == BRIDGE_SERVICE_CLASS && it.service.packageName == packageName
            }
        }.getOrDefault(false)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val UI_PREFS = "dost_ui"
        const val KEY_ONBOARDING_STEP = "onboarding_step"
        const val KEY_BALL_IMAGE = "ball_image_uri"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val BRIDGE_SERVICE_CLASS = "com.dost.driver.BridgeService"
    }
}
