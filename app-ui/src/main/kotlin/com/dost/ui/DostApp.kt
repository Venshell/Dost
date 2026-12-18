package com.dost.ui

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
    val estopLocked: Boolean = false,
    val ballEnabled: Boolean = true,
    val ballAlways: Boolean = false,
    val ballGaze: Boolean = true,
    val ballFreeMove: Boolean = false,
    /** Built-in ball body colour (ARGB) and picker shape key. */
    val ballColor: Long = BALL_DEFAULT_COLOR,
    val ballShape: String = BALL_DEFAULT_SHAPE,
    /**
     * Ball image sources in app-private storage ("" = none). Priority:
     * custom while [ballCustomActive] > agent art > built-in ball.
     * Versions bust preview caches when a file is replaced in place.
     */
    val ballCustomImagePath: String = "",
    val ballCustomImageVersion: Long = 0,
    val ballCustomActive: Boolean = false,
    val ballAgentImagePath: String = "",
    val ballAgentImageVersion: Long = 0,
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
    /** Newer GitHub release tag (e.g. v0.1.0-m3.33), blank when none/unknown. */
    val updateVersion: String = "",
    val updateUrl: String = "",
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
    val onBallFreeMoveChange: (Boolean) -> Unit = {},
    val onBallColorChange: (Long) -> Unit = {},
    val onBallShapeChange: (String) -> Unit = {},
    val onBallAppearanceReset: () -> Unit = {},
    val onShowOverlayChange: (Boolean) -> Unit = {},
    val onUseComposeOverlayChange: (Boolean) -> Unit = {},
    val onGenericShellChange: (Boolean) -> Unit = {},
    val onSetupCompleted: (Boolean) -> Unit = {},
    val onEmergencyStop: () -> Unit = {},
    val onResumeEstop: () -> Unit = {},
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
    /** Switch ball source to/from the retained custom image. */
    val onBallCustomActiveChange: (Boolean) -> Unit = {},
    /** Delete the custom image; agent art or the default ball shows. */
    val onClearBallCustomImage: () -> Unit = {},
    val onOpenDefaultAssistantSettings: () -> Unit = {},
    /** Real round-trip check; returns honest result copy. Called off the main thread. */
    val onTestConnection: () -> String = { "" },
    /** Dual-track rollback: open the legacy driver UI. */
    val onOpenLegacyUi: () -> Unit = {},
    /** Opens the newer release page (user-triggered download/install). */
    val onOpenUpdate: (String) -> Unit = {},
    /** In-app pairing dialog decision (no-overlay fallback). */
    val onDecidePairing: (Boolean) -> Unit = {},
)

internal enum class DostScreen { HOME, SETTINGS, SENSITIVE, APPROVAL_PREVIEW, ACTIVITY_LOG, BALL_APPEARANCE }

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
                    title = { Text(stringResource(R.string.ui_pairing_title, state.pendingPairingName)) },
                    text = {
Text(stringResource(R.string.ui_pairing_body, state.pendingPairingName))
                    },
                    confirmButton = {
                        TextButton(onClick = { callbacks.onDecidePairing(true) }) {
                            Text(stringResource(R.string.ui_approve))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { callbacks.onDecidePairing(false) }) {
                            Text(stringResource(R.string.ui_reject))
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
                          // Standard-tier transition: 250ms fade + 12dp rise,
                          // ease-out, never blocking the dock.
                          AnimatedContent(
                            targetState = screen,
                            transitionSpec = {
                                (fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 24 })
                                    .togetherWith(fadeOut(tween(150)))
                            },
                            label = "screen",
                          ) { current ->
                            when (current) {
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
                                    onOpenBallAppearance = { screen = DostScreen.BALL_APPEARANCE },
                                )
                                DostScreen.BALL_APPEARANCE -> BallAppearanceScreen(
                                    state, callbacks,
                                    onBack = { screen = DostScreen.SETTINGS },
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
                        }
                        DostDock(
                            screen = screen,
                            onSelect = { screen = it },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom dock, structured BEM-style (Block Element Modifier):
 *
 *   dock                      the floating pill bar (block)
 *   dock__item                one destination (element)
 *   dock__item--selected      the current destination (modifier)
 *   dock__icon / dock__label  the item's glyph and caption (elements)
 *
 * The names ride along as testTags so the structure is inspectable in
 * tests and layout dumps, the same way BEM class names are in a DOM.
 * One block, elements only exist inside it, state is a modifier on the
 * element — no screen reaches in and restyles a piece of the dock.
 */
@Composable
private fun DostDock(screen: DostScreen, onSelect: (DostScreen) -> Unit) {
    val settingsSelected = screen == DostScreen.SETTINGS ||
        screen == DostScreen.SENSITIVE ||
        screen == DostScreen.APPROVAL_PREVIEW ||
        screen == DostScreen.BALL_APPEARANCE
    Row(
        Modifier
            .testTag("dock")
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding, vertical = 12.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                RoundedCornerShape(32.dp),
            )
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockItem(
            icon = LucideIcon.House,
            label = stringResource(R.string.ui_overview),
            selected = screen == DostScreen.HOME,
            modifier = Modifier.weight(1f),
        ) { onSelect(DostScreen.HOME) }
        DockItem(
            icon = LucideIcon.History,
            label = stringResource(R.string.ui_activity_log),
            selected = screen == DostScreen.ACTIVITY_LOG,
            modifier = Modifier.weight(1f),
        ) { onSelect(DostScreen.ACTIVITY_LOG) }
        DockItem(
            icon = LucideIcon.SlidersHorizontal,
            label = stringResource(R.string.ui_settings),
            selected = settingsSelected,
            modifier = Modifier.weight(1f),
        ) { onSelect(DostScreen.SETTINGS) }
    }
}

/** dock__item, with dock__item--selected when it is the current screen. */
@Composable
private fun DockItem(
    icon: LucideIcon,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val content by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(200), label = "dock-content",
    )
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(200), label = "dock-container",
    )
    val iconScale by animateFloatAsState(
        if (selected) 1.08f else 1f, animationSpec = tween(200), label = "dock-icon",
    )
    val (interaction, press) = rememberPressScale()
    Column(
        modifier
            .testTag(if (selected) "dock__item--selected" else "dock__item")
            .clip(RoundedCornerShape(26.dp))
            .background(container)
            .then(press)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab) { onClick() }
            .semantics { this.selected = selected }
            .heightIn(min = 52.dp)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Lucide(
            icon, content,
            modifier = Modifier.testTag("dock__icon")
                .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
            size = 22.dp,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.testTag("dock__label"),
        )
    }
}

/** Human names; protocol terms stay in secondary copy only. */
@Composable
internal fun tierName(tier: Int): String = when (tier) {
    1 -> stringResource(R.string.ui_tier1)
    2 -> stringResource(R.string.ui_tier2)
    3 -> stringResource(R.string.ui_tier3)
    else -> stringResource(R.string.ui_tier1)
}

@Composable
internal fun approvalDetailName(level: String): String =
    if (level == "simple") stringResource(R.string.ui_detail_simple) else stringResource(R.string.ui_detail_detailed)

@Composable
internal fun approvalName(mode: String): String = when (mode) {
    "ask" -> stringResource(R.string.ui_mode_strict)
    "full" -> stringResource(R.string.ui_mode_full)
    else -> stringResource(R.string.ui_mode_balanced)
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
