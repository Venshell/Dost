package com.dost.ui

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STEP_COUNT = 9 // 8 setup steps + completion

/**
 * 8-step onboarding + completion. Progress on top, back always available,
 * the current step is persisted through the callback so leaving mid-way
 * resumes at the unfinished step.
 */
@Composable
fun OnboardingFlow(state: DostUiState, callbacks: DostCallbacks) {
    var step by rememberSaveable { mutableStateOf(state.onboardingStep.coerceIn(0, STEP_COUNT - 1)) }
    fun go(next: Int) {
        step = next.coerceIn(0, STEP_COUNT - 1)
        callbacks.onOnboardingStepChange(step)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = ScreenPadding)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step > 0) {
                TextButton(onClick = { go(step - 1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Lucide(
                        LucideIcon.ChevronLeft,
                        MaterialTheme.colorScheme.primary,
                        size = 18.dp,
                    )
                    Text(stringResource(R.string.ui_back))
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (step < 8) stringResource(R.string.ui_step_of, step + 1) else stringResource(R.string.ui_setup_done),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val progress by animateFloatAsState(
            (step + 1).toFloat() / STEP_COUNT, tween(300), label = "onboarding-progress",
        )
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
        )
        Box(Modifier.weight(1f)) {
          // Expressive tier, still bounded: 300ms fade + short slide.
          AnimatedContent(
            targetState = step,
            transitionSpec = {
                (fadeIn(tween(300)) + slideInHorizontally(tween(300)) { it / 16 })
                    .togetherWith(fadeOut(tween(150)))
            },
            label = "onboarding-step",
          ) { step ->
            when (step) {
                0 -> WelcomeStep(onStart = { go(1) })
                1 -> PrincipleStep(onNext = { go(2) })
                2 -> TierStep(state, callbacks, onNext = { go(3) })
                3 -> GrantStep(state, callbacks, onNext = { go(4) })
                4 -> PairingStep(state, callbacks, onNext = { go(5) })
                5 -> ApprovalStep(state, callbacks, onNext = { go(6) })
                6 -> BallImageStep(state, callbacks, onNext = { go(7) })
                7 -> EntryStep(state, callbacks, onNext = { go(8) })
                else -> CompleteStep(state, callbacks)
            }
          }
        }
    }
}

@Composable
private fun StepScaffold(
    title: String,
    primaryText: String,
    onPrimary: () -> Unit,
    primaryEnabled: Boolean = true,
    secondary: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            content()
        }
        PrimaryButton(primaryText, onPrimary, enabled = primaryEnabled)
        if (secondary != null) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { secondary() }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WelcomeStep(onStart: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val rise by animateFloatAsState(if (shown) 1f else 0f, tween(500), label = "welcome")
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .graphicsLayer { alpha = rise; translationY = (1f - rise) * 24f },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DostFace(size = 120.dp)
            Spacer(Modifier.height(32.dp))
            Text(
                stringResource(R.string.ui_welcome),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
        }
        PrimaryButton(stringResource(R.string.ui_start_setup), onStart)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PrincipleStep(onNext: () -> Unit) {
    StepScaffold(stringResource(R.string.ui_how_it_works), stringResource(R.string.ui_continue), onNext) {
        // Dual-screen diagram: your screen untouched, agent works on its own.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ScreenMock(stringResource(R.string.ui_your_screen), stringResource(R.string.ui_unaffected), active = false, modifier = Modifier.weight(1f))
            ScreenMock(stringResource(R.string.ui_agent_screen), stringResource(R.string.ui_actions_here), active = true, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        BulletList(
            listOf(
                stringResource(R.string.ui_principle_isolated),
                stringResource(R.string.ui_principle_supervise),
                stringResource(R.string.ui_principle_stop),
            ),
        )
    }
}

@Composable
private fun ScreenMock(title: String, caption: String, active: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    if (active) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                )
                .border(
                    1.dp,
                    if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(20.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            DostFace(size = 64.dp, paused = !active)
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(
            caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TierStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    // No pre-selection: high privilege must be tapped by the user personally.
    // Picking tier 2/3 fires the Shizuku permission dialog (root probe)
    // immediately, and Continue stays locked until the backend is
    // actually granted — tier 3 additionally requires uid 0. Tier 1 has
    // no backend to approve and proceeds straight to manual grants.
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val backendOk = when (selected) {
        3 -> state.shizukuGranted && state.shizukuUid == 0
        2 -> state.shizukuGranted
        else -> selected == 1
    }
    fun pick(tier: Int) {
        selected = tier
        callbacks.onTierChange(tier)
        if (tier >= 2 && state.shizukuBinderAlive && !state.shizukuGranted) {
            callbacks.onRequestShizukuPermission()
        }
    }
    StepScaffold(
        title = stringResource(R.string.ui_tier_title),
        primaryText = stringResource(R.string.ui_continue_tier),
        onPrimary = onNext,
        primaryEnabled = backendOk,
    ) {
        SelectCard(
            title = stringResource(R.string.ui_tier1),
            selected = selected == 1,
            onClick = { pick(1) },
        ) {
            BulletList(listOf(stringResource(R.string.ui_tier1_bullet1), stringResource(R.string.ui_no_extra_permission)))
        }
        SelectCard(
            title = stringResource(R.string.ui_tier2),
            selected = selected == 2,
            badge = stringResource(R.string.ui_recommended),
            onClick = { pick(2) },
        ) {
            BulletList(listOf(stringResource(R.string.ui_tier2_bullet1), stringResource(R.string.ui_overlay_enhanced)))
        }
        SelectCard(
            title = stringResource(R.string.ui_tier3),
            selected = selected == 3,
            danger = true,
            onClick = { pick(3) },
        ) {
            BulletList(listOf(stringResource(R.string.ui_tier3_bullet1), stringResource(R.string.ui_highest_risk)))
        }
        if (selected != null && selected!! >= 2 && !backendOk) {
            when {
                !state.shizukuBinderAlive -> {
                    BodyText(stringResource(R.string.ui_shizuku_not_running))
                    OutlinedButton(
                        onClick = callbacks.onOpenShizuku,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text(stringResource(R.string.ui_open_shizuku)) }
                }
                !state.shizukuGranted -> {
                    BodyText(stringResource(R.string.ui_wait_shizuku))
                    OutlinedButton(
                        onClick = callbacks.onRequestShizukuPermission,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text(stringResource(R.string.ui_request_again)) }
                }
                else -> BodyText(
stringResource(R.string.ui_shizuku_uid, state.shizukuUid),
                )
            }
        }
    }
}

@Composable
private fun GrantStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    // Real grant checklist, gated: Continue stays disabled until every
    // permission the chosen tier needs is detected granted. State refreshes
    // every second in the host, so returning from system settings ticks
    // rows automatically.
    val tierOk = when (state.tier) {
        3 -> state.shizukuGranted && state.shizukuUid == 0
        2 -> state.shizukuGranted
        else -> true
    }
    // Battery whitelist gates every tier (vendor reclaim kills the FGS
    // otherwise); autostart/background-popup have no reliable detection
    // API, so those rows are guided but optional.
    val allOk = state.accessibilityOn && state.notificationState > 0 &&
        state.overlayGranted && state.batteryExempt && tierOk
    var autoRan by rememberSaveable { mutableStateOf(false) }
    // Tier 2/3 arrives here with the backend already approved (TierStep
    // gates on it): run the self-grant automatically. No button, no
    // result form — each row below turns green as the 1s state refresh
    // observes its grant; rows that stay ungranted keep their manual
    // action as the fallback.
    LaunchedEffect(state.tier, state.shizukuGranted) {
        if (state.tier >= 2 && state.shizukuGranted && !autoRan) {
            autoRan = true
            withContext(Dispatchers.IO) { callbacks.onAutoGrant() }
        }
    }
    StepScaffold(
        title = stringResource(R.string.ui_grant_title),
        primaryText = stringResource(R.string.ui_continue),
        onPrimary = onNext,
        primaryEnabled = allOk,
    ) {
        GrantRow(
            title = stringResource(R.string.ui_accessibility),
            granted = state.accessibilityOn,
            actionText = stringResource(R.string.ui_enable),
            onAction = callbacks.onOpenAccessibilitySettings,
        )
        GrantRow(
            title = stringResource(R.string.ui_notification_access),
            granted = state.notificationState > 0,
            warn = state.notificationState == 1,
            actionText = if (state.notificationState == 1) stringResource(R.string.ui_fix) else stringResource(R.string.ui_enable),
            onAction = callbacks.onOpenNotificationSettings,
        )
        GrantRow(
            title = stringResource(R.string.ui_overlay),
            granted = state.overlayGranted,
            actionText = stringResource(R.string.ui_enable),
            onAction = callbacks.onOpenOverlaySettings,
        )
        GrantRow(
            title = stringResource(R.string.ui_battery_whitelist),
            granted = state.batteryExempt,
            actionText = stringResource(R.string.ui_enable),
            onAction = callbacks.onRequestBatteryExemption,
        )
        // No reliable detection API for vendor switches: tier 2/3
        // auto-grant marks these handled, and sending the user to the
        // vendor page marks them too — green on return, never hanging.
        GrantRow(
            title = stringResource(R.string.ui_autostart),
            granted = state.autostartHandled,
            optional = true,
            actionText = stringResource(R.string.ui_open_settings),
            onAction = {
                callbacks.onMarkOptionalHandled("autostart")
                callbacks.onOpenBackgroundSettings()
            },
        )
        GrantRow(
            title = stringResource(R.string.ui_bg_popup),
            granted = state.bgPopupHandled,
            optional = true,
            actionText = stringResource(R.string.ui_open_settings),
            onAction = {
                callbacks.onMarkOptionalHandled("bg_popup")
                callbacks.onOpenBackgroundSettings()
            },
        )
        if (state.tier >= 2) {
            GrantRow(
                title = if (state.tier == 3) "Root（Shizuku uid 0）" else "Shizuku",
                granted = tierOk,
                actionText = if (state.shizukuBinderAlive) stringResource(R.string.ui_request_grant) else stringResource(R.string.ui_open_shizuku),
                onAction = if (state.shizukuBinderAlive) {
                    callbacks.onRequestShizukuPermission
                } else {
                    callbacks.onOpenShizuku
                },
            )
        }
    }
}

@Composable
private fun GrantRow(
    title: String,
    granted: Boolean,
    actionText: String,
    onAction: () -> Unit,
    warn: Boolean = false,
    optional: Boolean = false,
) {
    val container by animateColorAsState(
        if (granted && !warn) DostBrand.Healthy.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = tween(250), label = "grant-row",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(
            when {
                granted && warn -> warnColor()
                granted -> DostBrand.Healthy
                optional -> MaterialTheme.colorScheme.outline
                else -> MaterialTheme.colorScheme.error
            },
        )
        Spacer(Modifier.width(12.dp))
        Text(
            if (optional) stringResource(R.string.ui_optional_title, title) else title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        // Fixed action column: check and button share one right edge.
        Box(Modifier.width(104.dp), contentAlignment = Alignment.CenterEnd) {
            if (granted && !warn) {
                Lucide(LucideIcon.Check, DostBrand.Healthy, size = 22.dp)
            } else {
                val (interaction, press) = rememberPressScale()
                OutlinedButton(
                    onClick = onAction,
                    interactionSource = interaction,
                    modifier = press.fillMaxWidth().heightIn(min = 48.dp),
                    shape = DostButtonShape,
                ) { Text(actionText) }
            }
        }
    }
}


@Composable
internal fun StatusLine(ok: Boolean, text: String, warn: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(
            when {
                ok -> DostBrand.Healthy
                warn -> warnColor()
                else -> MaterialTheme.colorScheme.error
            },
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PairingStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    // Real connection step: BridgeService/tsfunnel state, Tailscale login
    // when the node asks for auth, pairing code once issued.
    // Certificate gate, like the original Pod: copy/continue unlock only
    // once funnelReady, i.e. the hostname's HTTPS certificate (Tailscale
    // via Let's Encrypt) is issued and Funnel is listening. tsfunnel
    // emits MCP_URL right after login, well before READY — handing out
    // the prompt then sends the agent at an address whose certificate
    // does not verify yet. While provisioning, the step shows the
    // certificate row and a progress bar instead of a dead end.
    // stringResource(R.string.ui_pair_later) is the explicit bypass.
    val pairable = state.tsLoggedIn && state.mcpUrl.isNotBlank() &&
        state.pairingCode.isNotBlank()
    val ready = pairable && state.funnelReady
    StepScaffold(
        title = stringResource(R.string.ui_connect_agent),
        primaryText = stringResource(R.string.ui_continue),
        onPrimary = onNext,
        primaryEnabled = ready,
        secondary = { SecondaryTextButton(stringResource(R.string.ui_pair_later), onNext) },
    ) {
        GrantRow(
            title = stringResource(R.string.ui_local_service),
            granted = state.serviceRunning,
            actionText = stringResource(R.string.ui_start),
            onAction = callbacks.onStartService,
        )
        GrantRow(
            title = stringResource(R.string.ui_tailscale_login),
            granted = state.tsLoggedIn,
            warn = state.serviceRunning && !state.tsLoggedIn && state.authUrl.isBlank(),
            actionText = if (state.authUrl.isBlank()) stringResource(R.string.ui_retry) else stringResource(R.string.ui_sign_in),
            onAction = {
                // No login link yet: never a silent no-op. Kick the service
                // so tsfunnel re-emits its login state.
                if (state.authUrl.isNotBlank()) callbacks.onOpenTailscaleLogin(state.authUrl)
                else callbacks.onStartService()
            },
        )
        GrantRow(
            title = stringResource(R.string.ui_https_cert),
            granted = state.funnelReady,
            warn = state.tsLoggedIn && !state.funnelReady,
            actionText = if (state.certProvisioning) stringResource(R.string.ui_issuing) else stringResource(R.string.ui_retry),
            onAction = callbacks.onStartService,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.ui_pairing_code),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                groupedPairingCode(state.pairingCode),
                style = MaterialTheme.typography.displaySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
            val address = state.mcpUrl.ifBlank { state.hostname }
            if (address.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            BodyText(
                when {
                    !state.serviceRunning -> stringResource(R.string.ui_tap_start)
                    !state.tsLoggedIn && state.authUrl.isBlank() ->
                        stringResource(R.string.ui_wait_login_link)
                    !state.tsLoggedIn -> stringResource(R.string.ui_tap_sign_in)
                    state.setupError.isNotBlank() ->
                        stringResource(R.string.ui_enable_funnel)
                    ready ->
                        stringResource(R.string.ui_copy_prompt_hint)
                    state.certProvisioning ->
                        stringResource(R.string.ui_cert_issuing)
                    pairable ->
                        stringResource(R.string.ui_copy_after_cert)
                    else -> stringResource(R.string.ui_wait_address)
                },
            )
            if (pairable && !ready && state.setupError.isBlank()) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (ready) {
                Spacer(Modifier.height(12.dp))
                CopyConnectionPromptButton(state)
            }
        }
    }
}


@Composable
private fun ApprovalStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmFull by rememberSaveable { mutableStateOf(false) }
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    StepScaffold(
        title = stringResource(R.string.ui_approval_title),
        primaryText = stringResource(R.string.ui_next),
        onPrimary = onNext,
        primaryEnabled = selected != null,
    ) {
        SelectCard(
            stringResource(R.string.ui_mode_strict), selected = selected == "ask",
            onClick = { selected = "ask"; callbacks.onApprovalModeChange("ask") },
        ) { BodyText(stringResource(R.string.ui_mode_strict_desc)) }
        SelectCard(
            stringResource(R.string.ui_mode_balanced), selected = selected == "delegate", badge = stringResource(R.string.ui_default),
            onClick = { selected = "delegate"; callbacks.onApprovalModeChange("delegate") },
        ) { BodyText(stringResource(R.string.ui_mode_balanced_desc)) }
        SelectCard(
            stringResource(R.string.ui_mode_full), selected = selected == "full", danger = true,
            onClick = { confirmFull = true },
        ) {
            Text(
                stringResource(R.string.ui_mode_full_desc_short),
                style = MaterialTheme.typography.bodyMedium,
                color = DostBrand.Danger,
            )
        }
        BodyText(
            stringResource(R.string.ui_invariants),
        )
        // Shell approval cards always headline the plain-language final
        // purpose; this picks whether the raw command statement shows too.
        Text(stringResource(R.string.ui_detail_title_onboarding), style = MaterialTheme.typography.titleMedium)
        SelectCard(
            stringResource(R.string.ui_detail_simple), selected = state.approvalDetailLevel == "simple",
            onClick = { callbacks.onApprovalDetailLevelChange("simple") },
        ) { BodyText(stringResource(R.string.ui_detail_simple_desc)) }
        SelectCard(
            stringResource(R.string.ui_detail_detailed), selected = state.approvalDetailLevel == "detailed",
            onClick = { callbacks.onApprovalDetailLevelChange("detailed") },
        ) { BodyText(stringResource(R.string.ui_detail_detailed_desc)) }
    }
    if (confirmFull) {
        AlertDialog(
            onDismissRequest = { confirmFull = false },
            title = { Text(stringResource(R.string.ui_enable_full_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(R.string.ui_full_warning) +
                            if (state.tier == 3) stringResource(R.string.ui_full_root_warning) else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text(
                            stringResource(R.string.ui_full_ack),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = acknowledged,
                    onClick = {
                        selected = "full"
                        callbacks.onApprovalModeChange("full")
                        confirmFull = false
                    },
                ) { Text(stringResource(R.string.ui_confirm_full), color = DostBrand.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFull = false }) { Text(stringResource(R.string.ui_cancel)) }
            },
        )
    }
}

@Composable
private fun BallImageStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    // Three sources, priority user > agent > default. The default source
    // is the expression ball, dressed here by colour + shape; picking
    // 自选图片 opens the system picker at once; agent 提供 needs no
    // action — a connected agent pushes its avatar via
    // dost_set_floating_icon.
    var source by rememberSaveable { mutableStateOf("default") }
    StepScaffold(
        title = stringResource(R.string.ui_ball_image),
        primaryText = stringResource(R.string.ui_continue),
        onPrimary = onNext,
    ) {
        when (source) {
            "custom" -> BallSourcePreview(
                icon = LucideIcon.Copy,
                caption = stringResource(R.string.ui_ball_custom),
            )
            "agent" -> BallSourcePreview(
                icon = null,
                caption = stringResource(R.string.ui_ball_agent_preview),
            )
            else -> {
                BallPreview(state.ballColor, state.ballShape)
                BallAppearancePicker(
                    colorArgb = state.ballColor,
                    shape = state.ballShape,
                    onColorChange = callbacks.onBallColorChange,
                    onShapeChange = callbacks.onBallShapeChange,
                    onReset = callbacks.onBallAppearanceReset,
                )
            }
        }
        SelectCard(
            stringResource(R.string.ui_ball_default), selected = source == "default",
            onClick = { source = "default" },
        ) { BodyText(stringResource(R.string.ui_ball_default_desc)) }
        SelectCard(
            stringResource(R.string.ui_ball_custom), selected = source == "custom",
            onClick = { source = "custom"; callbacks.onPickBallImage() },
        ) { BodyText(stringResource(R.string.ui_ball_custom_desc)) }
        SelectCard(
            stringResource(R.string.ui_ball_agent), selected = source == "agent",
            onClick = { source = "agent" },
        ) { BodyText(stringResource(R.string.ui_ball_agent_desc)) }
    }
}

/** Preview placeholder for image sources (custom / agent-provided). */
@Composable
private fun BallSourcePreview(icon: LucideIcon?, caption: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(20.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(96.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) {
                    Lucide(icon, MaterialTheme.colorScheme.onSurfaceVariant, size = 32.dp)
                } else {
                    DostFace(size = 64.dp, paused = true)
                }
            }
            BodyText(caption)
        }
    }
}

@Composable
private fun EntryStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    StepScaffold(
        title = stringResource(R.string.ui_entry_title),
        primaryText = stringResource(R.string.ui_continue),
        onPrimary = onNext,
        secondary = { SecondaryTextButton(stringResource(R.string.ui_skip_all), onNext) },
    ) {
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_ball_always),
                checked = state.ballAlways,
                onCheckedChange = callbacks.onBallAlwaysChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_marquee),
                checked = state.showOverlay,
                onCheckedChange = callbacks.onShowOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_default_assistant),
                showChevron = true,
                onClick = callbacks.onOpenDefaultAssistantSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_persistent_notification),
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
        }
    }
}

@Composable
private fun CompleteStep(state: DostUiState, callbacks: DostCallbacks) {
    var testResult by rememberSaveable { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    StepScaffold(
        title = stringResource(R.string.ui_ready),
        primaryText = if (testing) stringResource(R.string.ui_testing) else stringResource(R.string.ui_test_connection),
        primaryEnabled = !testing,
        onPrimary = {
            testing = true
            scope.launch {
                testResult = withContext(Dispatchers.IO) { callbacks.onTestConnection() }
                testing = false
            }
        },
        secondary = {
            OutlinedButton(
                onClick = { callbacks.onSetupCompleted(true) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(percent = 50),
            ) { Text(stringResource(R.string.ui_enter_dost)) }
        },
    ) {
        PreferenceGroup {
            PreferenceRow(stringResource(R.string.ui_tier), value = tierName(state.tier))
            PreferenceDivider()
            PreferenceRow(
                stringResource(R.string.ui_approval_mode),
                value = approvalName(state.approvalMode),
                titleColor = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
            )
            PreferenceDivider()
            PreferenceRow(
                stringResource(R.string.ui_connection),
                summary = state.mcpUrl.ifBlank { state.hostname }.ifBlank { stringResource(R.string.ui_unconfigured) },
                value = if (state.pairingCode.isBlank()) stringResource(R.string.ui_unpaired) else stringResource(R.string.ui_pairing_code_value, groupedPairingCode(state.pairingCode)),
            )
            PreferenceDivider()
            PreferenceRow(stringResource(R.string.ui_ball), value = if (state.ballAlways) stringResource(R.string.ui_always) else stringResource(R.string.ui_not_always))
        }
        if (testResult != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(16.dp),
            ) {
                Text(testResult!!, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
