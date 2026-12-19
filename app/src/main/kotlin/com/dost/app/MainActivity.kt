package com.dost.app

import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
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
    private var updateVersion = ""
    private var updateUrl = ""
    private var appListGeneration by mutableStateOf(0)

    private val pickBallImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            // Copy into app-private storage at once: the picker's URI
            // grant is temporary, the stored file is what the ball reads.
            if (uri != null) importBallImage(uri)
        }

    private fun importBallImage(uri: Uri) {
        Thread({
            val ok = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    DostHost.saveBallCustomImage(this, input)
                } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                toast(
                    getString(
                        if (ok) com.dost.driver.R.string.ball_icon_saved
                        else com.dost.driver.R.string.ball_icon_failed,
                    ),
                )
                refresh()
            }
        }, "dost-ball-image").start()
    }

    /**
     * m3.24/m3.25 stored only the picker URI. Try once to import it
     * into real storage (the grant may already be dead), then drop it.
     */
    private fun migrateLegacyBallImageUri() {
        val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
        val legacy = prefs.getString(KEY_BALL_IMAGE, null) ?: return
        prefs.edit().remove(KEY_BALL_IMAGE).apply()
        runCatching { Uri.parse(legacy) }.getOrNull()?.let { importBallImage(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // BridgeService hosts tsfunnel (Tailscale login + Funnel); without
        // this the node never comes up after an overlay install.
        DostHost.ensureServiceStarted(this)
        requestNotificationPermissionIfNeeded()
        migrateLegacyBallImageUri()
        checkForUpdate()
        refresh()
        setContent {
            LaunchedEffect(appListGeneration) {
                installedApps = withContext(Dispatchers.IO) {
                    runCatching {
                        DostHost.installedApps(this@MainActivity)
                            .map { row -> (row.getOrNull(0) ?: "") to (row.getOrNull(1) ?: "") }
                            .filter { it.second.isNotBlank() }
                    }.getOrNull()
                } ?: return@LaunchedEffect
                refresh()
            }
            LaunchedEffect(Unit) {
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
        // Returning from the installer can change the list without recreating this activity.
        appListGeneration++
        DostHost.ensureServiceStarted(this)
        refresh()
    }

    /** The foreground-service notification needs this on API 33+. */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun refresh() {
        val snap = runCatching { DostHost.snapshot(this) }.getOrNull() ?: return
        val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
        uiState = DostUiState(
            tier = snap.tier,
            approvalMode = snap.approvalMode ?: "delegate",
            approvalDetailLevel = snap.approvalDetailLevel ?: "detailed",
            paused = snap.paused,
            estopLocked = snap.estopLocked,
            ballEnabled = snap.ballEnabled,
            ballAlways = snap.ballAlways,
            ballGaze = snap.ballGaze,
            ballFreeMove = snap.ballFreeMove,
            ballColor = snap.ballColor.toLong() and 0xFFFFFFFFL,
            ballShape = snap.ballShape ?: "circle",
            ballCustomImagePath = snap.ballCustomImagePath ?: "",
            ballCustomImageVersion = snap.ballCustomImageVersion,
            ballCustomActive = snap.ballCustomActive,
            ballAgentImagePath = snap.ballAgentImagePath ?: "",
            ballAgentImageVersion = snap.ballAgentImageVersion,
            showOverlay = snap.showOverlay,
            shizukuEnabled = snap.shizukuEnabled,
            accessibilityOn = snap.accessibilityOn,
            accessibilityBound = snap.accessibilityBound,
            setupCompleted = snap.setupCompleted,
            useComposeOverlay = snap.useComposeOverlay,
            genericShell = snap.genericShell,
            notificationState = snap.notificationState,
            pairingCode = snap.pairingCode ?: "",
            pairingToken = snap.pairingToken ?: "",
            pendingPairingName = snap.pendingPairingName ?: "",
            hostname = snap.hostname ?: "",
            virtualRunning = snap.virtualRunning,
            serviceRunning = snap.serviceRunning,
            overlayGranted = snap.overlayGranted,
            shizukuBinderAlive = snap.shizukuBinderAlive,
            shizukuGranted = snap.shizukuGranted,
            shizukuUid = snap.shizukuUid,
            authUrl = snap.authUrl ?: "",
            tsLoggedIn = snap.tsLoggedIn,
            funnelReady = snap.funnelReady,
            mcpUrl = snap.mcpUrl ?: "",
            certProvisioning = snap.certProvisioning,
            setupError = snap.setupError ?: "",
            batteryExempt = snap.batteryExempt,
            autostartHandled = snap.autostartHandled,
            bgPopupHandled = snap.bgPopupHandled,
            clientCount = snap.clientCount,
            clientNames = snap.clientNames ?: "",
            lastAgentCallAtMs = snap.lastAgentCallAtMs,
            lastAgentName = snap.lastAgentName ?: "",
            onboardingStep = prefs.getInt(KEY_ONBOARDING_STEP, 0),
            sensitiveModes = runCatching { DostHost.sensitiveModes(this) }.getOrDefault(emptyMap()),
            installedApps = installedApps,
            versionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName ?: ""
            }.getOrDefault(""),
            updateVersion = updateVersion,
            updateUrl = updateUrl,
        )
    }

    private val callbacks = DostCallbacks(
        onTierChange = { DostHost.setTier(this, it); refresh() },
        onApprovalModeChange = { DostHost.setApprovalMode(this, it); refresh() },
        onApprovalDetailLevelChange = { DostHost.setApprovalDetailLevel(this, it); refresh() },
        onPausedChange = { DostHost.setPaused(this, it); refresh() },
        onBallEnabledChange = { DostHost.setBallEnabled(this, it); refresh() },
        onBallAlwaysChange = { DostHost.setBallAlways(this, it); refresh() },
        onBallGazeChange = { DostHost.setBallGaze(this, it); refresh() },
        onBallFreeMoveChange = { DostHost.setBallFreeMove(this, it); refresh() },
        onBallColorChange = { DostHost.setBallColor(this, it.toInt()); refresh() },
        onBallShapeChange = { DostHost.setBallShape(this, it); refresh() },
        onBallAppearanceReset = { DostHost.resetBallAppearance(this); refresh() },
        onShowOverlayChange = { DostHost.setShowOverlay(this, it); refresh() },
        onUseComposeOverlayChange = { DostHost.setUseComposeOverlay(this, it); refresh() },
        onGenericShellChange = { DostHost.setGenericShell(this, it); refresh() },
        onSetupCompleted = { DostHost.setSetupCompleted(this, it); refresh() },
        onEmergencyStop = {
            DostHost.emergencyStop(this)
            refresh()
        },
        onResumeEstop = {
            DostHost.resumeFromEstop(this)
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
                toast("未找到 Shizuku")
            }
        },
        onOpenOverlaySettings = {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        },
        onRequestShizukuPermission = {
            DostHost.requestShizukuPermission()
            refresh()
        },
        onAutoGrant = {
            // Blocking shell round-trips; onboarding calls this on IO.
            val summary = runCatching { DostHost.autoGrant(this) }
                .getOrElse { "自动授权失败：${it.message ?: it.javaClass.simpleName}" }
            refresh()
            summary
        },
        onOpenTailscaleLogin = { url ->
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { toast("无法打开浏览器") }
        },
        onStartService = {
            DostHost.ensureServiceStarted(this)
            toast("服务启动中，登录链接生成后点「去登录」")
            refresh()
        },
        onRequestBatteryExemption = {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }.onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        },
        onOpenBackgroundSettings = { openBackgroundSettings() },
        onMarkOptionalHandled = { DostHost.markOptionalHandled(this, it); refresh() },
        onPickBallImage = { pickBallImage.launch("image/*") },
        onBallCustomActiveChange = { DostHost.setBallCustomActive(this, it); refresh() },
        onClearBallCustomImage = { DostHost.clearBallCustomImage(this); refresh() },
        onOpenDefaultAssistantSettings = {
            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            runCatching { startActivity(intent) }
                .onFailure { toast("无法打开设置") }
        },
        onTestConnection = { testConnection() },
        onOpenLegacyUi = {
            startActivity(Intent(this, com.dost.driver.MainActivity::class.java))
        },
        onDecidePairing = { DostHost.decidePairing(it); refresh() },
        onOpenUpdate = { url ->
            // User-triggered only: open the release page; download and
            // install stay in the browser / system installer.
            if (url.isNotBlank()) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { toast("无法打开浏览器") }
            }
        },
    )

    /**
     * Once per launch, ask GitHub for the latest Dost release and
     * surface a settings row when it is newer than the installed
     * build. Any failure (offline, rate-limited, no releases yet) is
     * silent: no toast, no row, no retry loop.
     */
    private fun checkForUpdate() {
        Thread({
            runCatching {
                val installed = packageManager.getPackageInfo(packageName, 0).versionName
                    ?: return@runCatching
                val conn = java.net.URL(
                    "https://api.github.com/repos/Venshell/Dost/releases/latest",
                ).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "Dost-Android")
                if (conn.responseCode != 200) return@runCatching
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = org.json.JSONObject(body)
                val tag = json.optString("tag_name")
                if (!com.dost.driver.UpdateCheck.isNewer(tag, installed)) return@runCatching
                // Prefer a direct APK asset; fall back to the release page.
                var url = json.optString("html_url")
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                            url = asset.optString("browser_download_url", url)
                            break
                        }
                    }
                }
                updateVersion = tag
                updateUrl = url
                runOnUiThread { refresh() }
            }
        }, "dost-update-check").start()
    }

    /**
     * Real local round-trip, judged on the actual MCP address and Funnel
     * state — never the configured node name ("dost" alone is not a
     * resolvable hostname; the live address is dost-N.<tailnet>.ts.net).
     * Reports exactly what was found; no fake celebration.
     */
    private fun testConnection(): String {
        val snap = runCatching { DostHost.snapshot(this) }.getOrNull()
            ?: return "无法读取本地状态"
        val lines = mutableListOf<String>()
        lines += if (snap.serviceRunning) "本地服务：运行中" else "本地服务：启动中…"
        lines += if (snap.tsLoggedIn) "Tailscale：已登录" else "Tailscale：未登录"
        val mcpUrl = snap.mcpUrl.orEmpty()
        lines += if (mcpUrl.isNotBlank()) "地址：$mcpUrl" else "地址：未生成"
        lines += when {
            snap.funnelReady -> "Funnel：已就绪，证书已确认"
            !snap.setupError.isNullOrBlank() -> "Funnel：未开启（需在 Tailscale 后台开启）"
            snap.certProvisioning -> "Funnel：证书签发中，稍等几分钟"
            else -> "Funnel：未就绪"
        }
        val host = runCatching { Uri.parse(mcpUrl).host }.getOrNull()
        if (!host.isNullOrBlank()) {
            val resolved = runCatching {
                InetAddress.getByName(host).hostAddress
            }.getOrNull()
            lines += if (resolved != null) "$host 可解析" else "$host 无法解析"
        }
        lines += if (!snap.pairingCode.isNullOrBlank()) {
            "配对码：${snap.pairingCode}"
        } else {
            "配对码：未生成"
        }
        lines += if (snap.virtualRunning) "虚拟屏：运行中" else "虚拟屏：未运行"
        return lines.joinToString("\n")
    }

    /** Vendor autostart/background pages first (ColorOS, MIUI, EMUI…), app details as fallback. */
    private fun openBackgroundSettings() {
        val candidates = listOf(
            // ColorOS / OxygenOS autostart & background management
            Intent().setClassName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.startupapp.StartupAppListActivity",
            ),
            Intent().setClassName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            ),
            Intent().setClassName(
                "com.oplus.safecenter",
                "com.oplus.safecenter.startupapp.StartupAppListActivity",
            ),
            // MIUI autostart
            Intent().setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            // EMUI / MagicOS startup management
            Intent().setClassName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            Intent().setClassName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
        )
        for (intent in candidates) {
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val UI_PREFS = "dost_ui"
        const val KEY_ONBOARDING_STEP = "onboarding_step"
        const val KEY_BALL_IMAGE = "ball_image_uri"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
