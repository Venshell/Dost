package com.dost.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Pure-UI state injected by the host (app module maps the driver facade
 * snapshot onto this). app-ui never depends on the driver.
 *
 * approvalMode: "ask" (Strict) / "delegate" (Balanced) / "full" (Autonomous).
 * notificationState: 0 未授权 / 1 已授权未连接 / 2 已连接.
 * sensitiveModes values: FOLLOW / ALWAYS_ASK / FORBIDDEN.
 * installedApps: (label, packageName) pairs.
 */
data class DostUiState(
    val tier: Int = 1,
    val approvalMode: String = "delegate",
    /** Shell approval-card detail: "simple" (purpose only) / "detailed" (purpose + statement). */
    val approvalDetailLevel: String = "detailed",
    val paused: Boolean = false,
    val ballEnabled: Boolean = true,
    val ballAlways: Boolean = false,
    val ballGaze: Boolean = true,
    val showOverlay: Boolean = true,
    val shizukuEnabled: Boolean = false,
    val accessibilityOn: Boolean = false,
    val accessibilityBound: Boolean = false,
    val setupCompleted: Boolean = false,
    val useComposeOverlay: Boolean = false,
    val genericShell: Boolean = false,
    val notificationState: Int = 0,
    val pairingCode: String = "",
    /** One-time pairing-link token carried by the connection prompt. */
    val pairingToken: String = "",
    /** Client waiting on the in-app pairing dialog; blank when none. */
    val pendingPairingName: String = "",
    val hostname: String = "",
    val virtualRunning: Boolean = false,
    val serviceRunning: Boolean = false,
    val overlayGranted: Boolean = false,
    val shizukuBinderAlive: Boolean = false,
    val shizukuGranted: Boolean = false,
    /** 0 = root mode, 2000 = shell, -1 unknown. */
    val shizukuUid: Int = -1,
    /** Tailscale login URL while waiting for auth; blank otherwise. */
    val authUrl: String = "",
    /** Node logged in, even before Funnel is ready. */
    val tsLoggedIn: Boolean = false,
    val funnelReady: Boolean = false,
    val mcpUrl: String = "",
    /** Funnel certificate still provisioning: logged in + address known, not yet serving. */
    val certProvisioning: Boolean = false,
    /** Non-empty while Funnel/MagicDNS/HTTPS is not enabled for the tailnet. */
    val setupError: String = "",
    val batteryExempt: Boolean = false,
    /** Optional vendor rows already handled; shown green, not hanging. */
    val autostartHandled: Boolean = false,
    val bgPopupHandled: Boolean = false,
    /** Paired clients holding a token (tsfunnel-reported); -1 unknown. */
    val clientCount: Int = -1,
    val clientNames: String = "",
    /** Wall clock ms of the last agent tool call; 0 while none. */
    val lastAgentCallAtMs: Long = 0,
    val lastAgentName: String = "",
    /** Persisted onboarding step so an interrupted setup resumes in place. */
    val onboardingStep: Int = 0,
    val sensitiveModes: Map<String, String> = emptyMap(),
    val installedApps: List<Pair<String, String>> = emptyList(),
    val versionName: String = "",
)

/** All side effects leave app-ui through these callbacks. */
class DostCallbacks(
    val onTierChange: (Int) -> Unit = {},
    val onApprovalModeChange: (String) -> Unit = {},
    val onApprovalDetailLevelChange: (String) -> Unit = {},
    val onPausedChange: (Boolean) -> Unit = {},
    val onBallEnabledChange: (Boolean) -> Unit = {},
    val onBallAlwaysChange: (Boolean) -> Unit = {},
    val onBallGazeChange: (Boolean) -> Unit = {},
    val onShowOverlayChange: (Boolean) -> Unit = {},
    val onUseComposeOverlayChange: (Boolean) -> Unit = {},
    val onGenericShellChange: (Boolean) -> Unit = {},
    val onSetupCompleted: (Boolean) -> Unit = {},
    val onEmergencyStop: () -> Unit = {},
    val onSensitiveModeChange: (packageName: String, mode: String) -> Unit = { _, _ -> },
    val onOnboardingStepChange: (Int) -> Unit = {},
    val onOpenAccessibilitySettings: () -> Unit = {},
    val onOpenNotificationSettings: () -> Unit = {},
    val onOpenShizuku: () -> Unit = {},
    val onOpenOverlaySettings: () -> Unit = {},
    /** Triggers Shizuku's permission dialog (tier 2/3). */
    val onRequestShizukuPermission: () -> Unit = {},
    /**
     * Tier 2/3 one-tap self-grant via the approved Shizuku/root backend;
     * returns a per-item summary. Blocking — called off the main thread.
     */
    val onAutoGrant: () -> String = { "" },
    /** Opens the Tailscale login URL in the browser. */
    val onOpenTailscaleLogin: (String) -> Unit = {},
    /** (Re)starts BridgeService / tsfunnel. */
    val onStartService: () -> Unit = {},
    val onRequestBatteryExemption: () -> Unit = {},
    /** Vendor autostart / background-run settings (ColorOS etc.). */
    val onOpenBackgroundSettings: () -> Unit = {},
    /** Marks an optional vendor row handled ("autostart" / "bg_popup"). */
    val onMarkOptionalHandled: (String) -> Unit = {},
    val onPickBallImage: () -> Unit = {},
    val onOpenDefaultAssistantSettings: () -> Unit = {},
    /** Real round-trip check; returns honest result copy. Called off the main thread. */
    val onTestConnection: () -> String = { "尚未接入测试连接。" },
    /** Dual-track rollback: open the legacy driver UI. */
    val onOpenLegacyUi: () -> Unit = {},
    /** In-app pairing dialog decision (no-overlay fallback). */
    val onDecidePairing: (Boolean) -> Unit = {},
)

internal enum class DostScreen { HOME, SETTINGS, SENSITIVE, APPROVAL_PREVIEW, ACTIVITY_LOG }

@Composable
fun DostApp(state: DostUiState, callbacks: DostCallbacks) {
    DostTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            // Pairing-link approval, in-app fallback when no overlay card
            // can show. The agent waits on the /pair request meanwhile.
            if (state.pendingPairingName.isNotBlank()) {
                AlertDialog(
                    onDismissRequest = { callbacks.onDecidePairing(false) },
                    title = { Text("允许 ${state.pendingPairingName} 连接？") },
                    text = {
                        Text(
                            "${state.pendingPairingName} 请求配对这台手机。" +
                                "批准后它拿到连接令牌，可通过 Dost 操作手机。"
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { callbacks.onDecidePairing(true) }) {
                            Text("批准")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { callbacks.onDecidePairing(false) }) {
                            Text("拒绝")
                        }
                    },
                )
            }
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (!state.setupCompleted) {
                    OnboardingFlow(state, callbacks)
                } else {
                    var screen by rememberSaveable { mutableStateOf(DostScreen.HOME) }
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            when (screen) {
                                DostScreen.HOME -> HomeScreen(
                                    state, callbacks,
                                    onOpenSettings = { screen = DostScreen.SETTINGS },
                                    onOpenSensitive = { screen = DostScreen.SENSITIVE },
                                    onOpenActivityLog = { screen = DostScreen.ACTIVITY_LOG },
                                )
                                DostScreen.SETTINGS -> SettingsScreen(
                                    state, callbacks,
                                    onBack = { screen = DostScreen.HOME },
                                    onOpenSensitive = { screen = DostScreen.SENSITIVE },
                                    onOpenApprovalPreview = { screen = DostScreen.APPROVAL_PREVIEW },
                                )
                                DostScreen.SENSITIVE -> SensitiveAppsScreen(
                                    state, callbacks,
                                    onBack = { screen = DostScreen.SETTINGS },
                                )
                                DostScreen.APPROVAL_PREVIEW -> ApprovalPreviewScreen(
                                    onBack = { screen = DostScreen.SETTINGS },
                                )
                                DostScreen.ACTIVITY_LOG -> ActivityLogScreen(
                                    onBack = { screen = DostScreen.HOME },
                                )
                            }
                        }
                        NavigationBar {
                            NavigationBarItem(
                                selected = screen == DostScreen.HOME,
                                onClick = { screen = DostScreen.HOME },
                                icon = { DostNavIcon(0, screen == DostScreen.HOME) },
                                label = { Text("概览") },
                            )
                            NavigationBarItem(
                                selected = screen == DostScreen.ACTIVITY_LOG,
                                onClick = { screen = DostScreen.ACTIVITY_LOG },
                                icon = { DostNavIcon(1, screen == DostScreen.ACTIVITY_LOG) },
                                label = { Text("活动日志") },
                            )
                            NavigationBarItem(
                                selected = screen == DostScreen.SETTINGS ||
                                    screen == DostScreen.SENSITIVE ||
                                    screen == DostScreen.APPROVAL_PREVIEW,
                                onClick = { screen = DostScreen.SETTINGS },
                                icon = {
                                    DostNavIcon(
                                        2,
                                        screen == DostScreen.SETTINGS ||
                                            screen == DostScreen.SENSITIVE ||
                                            screen == DostScreen.APPROVAL_PREVIEW,
                                    )
                                },
                                label = { Text("设置") },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Bottom-nav glyphs (0 house, 1 list, 2 gear), stroke-drawn like the logo. */
@Composable
private fun DostNavIcon(kind: Int, selected: Boolean) {
    val color: Color = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Canvas(Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            0 -> {
                val path = Path().apply {
                    moveTo(w * 0.14f, h * 0.48f)
                    lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.86f, h * 0.48f)
                    moveTo(w * 0.26f, h * 0.4f)
                    lineTo(w * 0.26f, h * 0.84f)
                    lineTo(w * 0.74f, h * 0.84f)
                    lineTo(w * 0.74f, h * 0.4f)
                }
                drawPath(path, color, style = style)
            }
            1 -> {
                listOf(0.3f, 0.5f, 0.7f).forEach { y ->
                    drawLine(color, Offset(w * 0.32f, h * y), Offset(w * 0.84f, h * y), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                    drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.16f, h * y))
                }
            }
            else -> {
                drawCircle(color, radius = w * 0.17f, center = Offset(w / 2, h / 2), style = style)
                for (i in 0 until 6) {
                    val a = Math.toRadians((i * 60).toDouble())
                    val inner = w * 0.3f
                    val outer = w * 0.42f
                    drawLine(
                        color,
                        Offset(w / 2 + (inner * Math.cos(a)).toFloat(), h / 2 + (inner * Math.sin(a)).toFloat()),
                        Offset(w / 2 + (outer * Math.cos(a)).toFloat(), h / 2 + (outer * Math.sin(a)).toFloat()),
                        strokeWidth = w * 0.09f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/** Human names; protocol terms stay in secondary copy only. */
internal fun tierName(tier: Int): String = when (tier) {
    1 -> "一级 · 无障碍"
    2 -> "二级 · Shizuku"
    3 -> "三级 · Root"
    else -> "一级 · 无障碍"
}

internal fun approvalDetailName(level: String): String =
    if (level == "simple") "简单" else "详细"

internal fun approvalName(mode: String): String = when (mode) {
    "ask" -> "严格 Strict"
    "full" -> "全自动 Autonomous"
    else -> "均衡 Balanced"
}

/** Strictness rank for "loosening needs confirmation" checks. */
internal fun approvalRank(mode: String): Int = when (mode) {
    "ask" -> 0
    "delegate" -> 1
    "full" -> 2
    else -> 1
}

internal fun groupedPairingCode(code: String): String {
    val digits = code.filter { it.isDigit() }
    return if (digits.length == 6) "${digits.take(3)} ${digits.drop(3)}" else code.ifBlank { "------" }
}

internal val ScreenPadding = 20.dp
