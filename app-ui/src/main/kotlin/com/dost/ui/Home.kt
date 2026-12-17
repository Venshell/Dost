package com.dost.ui

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class HeroState { NOT_CONNECTED, IDLE, CONNECTED, RUNNING, PAUSED, ESTOP }

/**
 * Overview in the LSPosed shape (m3.19): one big status card, one info
 * list card, bottom navigation (in DostApp). No teaching copy here —
 * onboarding owns that; this screen only shows state and actions.
 * Every button is DostButtonHeight/DostButtonShape.
 */
@Composable
fun HomeScreen(
    state: DostUiState,
    callbacks: DostCallbacks,
    onOpenSettings: () -> Unit,
    onOpenSensitive: () -> Unit,
    onOpenActivityLog: () -> Unit,
) {
    // Real connection state: a paired client holding a token (reported by
    // tsfunnel) or an agent tool call this process. The configured node
    // name alone says nothing — it is set before anyone pairs.
    val agentConnected = state.clientCount > 0 || state.lastAgentCallAtMs > 0
    val hero = when {
        state.estopLocked -> HeroState.ESTOP
        state.paused -> HeroState.PAUSED
        state.virtualRunning -> HeroState.RUNNING
        agentConnected -> HeroState.CONNECTED
        state.mcpUrl.isBlank() && state.hostname.isBlank() -> HeroState.NOT_CONNECTED
        else -> HeroState.IDLE
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DostFace(size = 44.dp, paused = state.paused)
            Spacer(Modifier.width(12.dp))
            Text("Dost", style = MaterialTheme.typography.titleLarge)
        }

        StatusCard(state, callbacks, hero, onOpenSettings)
        InfoCard(state, callbacks, onOpenSettings, onOpenSensitive)
        Spacer(Modifier.height(16.dp))
    }
}

/** Big status card: state first, key facts, actions at the bottom. */
@Composable
private fun StatusCard(
    state: DostUiState,
    callbacks: DostCallbacks,
    hero: HeroState,
    onOpenSettings: () -> Unit,
) {
    val container by animateColorAsState(
        targetValue = when (hero) {
            HeroState.RUNNING -> MaterialTheme.colorScheme.primaryContainer
            HeroState.PAUSED -> MaterialTheme.colorScheme.surfaceContainerHighest
            HeroState.ESTOP -> warnContainerColor()
            HeroState.NOT_CONNECTED -> MaterialTheme.colorScheme.surfaceContainerLow
            HeroState.CONNECTED -> MaterialTheme.colorScheme.surfaceContainer
            HeroState.IDLE -> MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(300),
        label = "hero-color",
    )
    val title = when (hero) {
        HeroState.NOT_CONNECTED -> stringResource(R.string.ui_not_connected)
        HeroState.IDLE -> stringResource(R.string.ui_waiting_agent)
        HeroState.CONNECTED -> stringResource(R.string.ui_agent_connected)
        HeroState.RUNNING -> stringResource(R.string.ui_agent_operating)
        HeroState.PAUSED -> stringResource(R.string.ui_paused)
        HeroState.ESTOP -> stringResource(R.string.ui_estop_locked)
    }
    val body = if (hero == HeroState.ESTOP) {
        stringResource(R.string.ui_estop_body)
    } else if (hero == HeroState.CONNECTED) {
        state.clientNames.ifBlank { state.lastAgentName }
    } else {
        ""
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(container)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(24.dp),
            )
            .padding(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when (hero) {
                    HeroState.RUNNING -> DostBrand.Approval
                    HeroState.CONNECTED -> DostBrand.Healthy
                    HeroState.IDLE -> MaterialTheme.colorScheme.outline
                    HeroState.PAUSED -> warnColor()
                    HeroState.ESTOP -> warnColor()
                    HeroState.NOT_CONNECTED -> MaterialTheme.colorScheme.outline
                },
            )
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall)
        }
        if (body.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(20.dp))
        InfoLine(stringResource(R.string.ui_version), state.versionName.ifBlank { "—" })
        InfoLine(stringResource(R.string.ui_tier), tierName(state.tier))
        // Same label/value grid as the lines above; the edit action sits
        // in its own fixed column so values stay left-aligned.
        Row(
            Modifier.heightIn(min = DostButtonHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ui_approval_mode),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(InfoLabelWidth),
            )
            Text(
                approvalName(state.approvalMode),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            val (adjustInteraction, adjustPress) = rememberPressScale()
            OutlinedButton(
                onClick = onOpenSettings,
                interactionSource = adjustInteraction,
                modifier = adjustPress.width(88.dp).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
            ) { Text(stringResource(R.string.ui_adjust)) }
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Stop is a calm dark-red tonal fill (warn palette), not bright
            // red outline on dark — same height/shape as Pause beside it.
            val (stopInteraction, stopPress) = rememberPressScale()
            Button(
                onClick = callbacks.onEmergencyStop,
                interactionSource = stopInteraction,
                modifier = Modifier.weight(1f).then(stopPress).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = warnContainerColor(),
                    contentColor = onWarnContainerColor(),
                ),
            ) {
                Text(stringResource(R.string.ui_stop), fontWeight = FontWeight.SemiBold)
            }
            val (pauseInteraction, pausePress) = rememberPressScale()
            OutlinedButton(
                onClick = {
                    if (state.estopLocked) callbacks.onResumeEstop()
                    else callbacks.onPausedChange(!state.paused)
                },
                interactionSource = pauseInteraction,
                modifier = Modifier.weight(1f).then(pausePress).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
            ) {
                Text(
                    if (state.estopLocked) stringResource(R.string.ui_estop_resume)
                    else if (state.paused) stringResource(R.string.ui_resume)
                    else stringResource(R.string.ui_pause),
                )
            }
        }
    }
}

/** Fixed label column: every value on the status card starts at one x. */
private val InfoLabelWidth = 96.dp

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(InfoLabelWidth),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** Info list card: connection, virtual screen, service states, entries. */
@Composable
private fun InfoCard(
    state: DostUiState,
    callbacks: DostCallbacks,
    onOpenSettings: () -> Unit,
    onOpenSensitive: () -> Unit,
) {
    PreferenceGroup {
        // Connection
        if (state.mcpUrl.isBlank() && state.hostname.isBlank() && state.pairingCode.isBlank()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(stringResource(R.string.ui_connection), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                BodyText(stringResource(R.string.ui_not_paired))
                Spacer(Modifier.height(12.dp))
                PrimaryButton(stringResource(R.string.ui_pair), onOpenSettings)
            }
        } else {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.ui_pairing_code),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            groupedPairingCode(state.pairingCode),
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    val (pairInteraction, pairPress) = rememberPressScale()
                    OutlinedButton(
                        onClick = onOpenSettings,
                        interactionSource = pairInteraction,
                        modifier = pairPress.width(104.dp).heightIn(min = DostButtonHeight),
                        shape = DostButtonShape,
                    ) { Text(stringResource(R.string.ui_pair)) }
                }
                // Actual live host (dost-N.<tailnet>.ts.net), not the
                // configured node name.
                val host = state.mcpUrl
                    .substringAfter("://", "")
                    .substringBefore("/")
                    .ifBlank { state.hostname }
                if (host.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        host,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.clientCount > 0 && state.clientNames.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.ui_connected_names, state.clientNames),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                CopyConnectionPromptButton(state)
            }
        }
        PreferenceDivider()
        PreferenceRow(
            title = stringResource(R.string.ui_agent_screen),
            summary = if (state.virtualRunning) stringResource(R.string.ui_running) else stringResource(R.string.ui_not_running),
        )
        PreferenceDivider()
        // Notification listener three states; authorized-but-disconnected
        // is a dark-red warning, never healthy green.
        when (state.notificationState) {
            2 -> PreferenceRow(title = stringResource(R.string.ui_notification_listener), summary = stringResource(R.string.ui_granted_connected))
            1 -> WarnRow(
                title = stringResource(R.string.ui_notification_unbound),
                onFix = callbacks.onOpenNotificationSettings,
            )
            else -> PreferenceRow(
                title = stringResource(R.string.ui_notification_listener),
                summary = stringResource(R.string.ui_not_granted),
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
        }
        PreferenceDivider()
        if (state.accessibilityOn && state.accessibilityBound) {
            PreferenceRow(title = stringResource(R.string.ui_accessibility), summary = stringResource(R.string.ui_on))
        } else if (state.accessibilityOn) {
            // Granted but unbound (overlay install): ball/presenter are
            // down and writes fail closed. Tier 2/3 self-heals; the
            // settings toggle is the manual path.
            WarnRow(
                title = stringResource(R.string.ui_accessibility_unbound),
                onFix = callbacks.onOpenAccessibilitySettings,
            )
        } else {
            PreferenceRow(
                title = stringResource(R.string.ui_accessibility),
                summary = stringResource(R.string.ui_not_on),
                showChevron = true,
                onClick = callbacks.onOpenAccessibilitySettings,
            )
        }
        if (state.tier >= 2) {
            PreferenceDivider()
            // Live binder state (snapshot polls 1 s): dead service reads
            // grey with a one-tap relaunch; uid is always shown, and
            // uid 0 states plainly that agents get root, not ADB shell.
            when {
                !state.shizukuBinderAlive -> PreferenceRow(
                    title = "Shizuku",
                    summary = stringResource(R.string.ui_shizuku_dead),
                    showChevron = true,
                    onClick = callbacks.onOpenShizuku,
                )
                !state.shizukuGranted -> PreferenceRow(
                    title = "Shizuku",
                    summary = stringResource(R.string.ui_shizuku_ungranted, state.shizukuUid),
                    showChevron = true,
                    onClick = callbacks.onRequestShizukuPermission,
                )
                state.shizukuUid == 0 -> PreferenceRow(
                    title = "Shizuku",
                    summary = stringResource(R.string.ui_shizuku_root),
                )
                else -> PreferenceRow(
                    title = "Shizuku",
                    summary = stringResource(R.string.ui_shizuku_shell, state.shizukuUid),
                )
            }
        }
        PreferenceDivider()
        PreferenceRow(stringResource(R.string.ui_sensitive_apps), showChevron = true, onClick = onOpenSensitive)
    }
}

/** Authorized-but-unbound warning row with its repair action. */
@Composable
private fun WarnRow(title: String, onFix: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(warnContainerColor())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(warnColor())
            Spacer(Modifier.width(10.dp))
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = onWarnContainerColor(),
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = onFix,
            modifier = Modifier.fillMaxWidth().heightIn(min = DostButtonHeight),
            shape = DostButtonShape,
        ) { Text(stringResource(R.string.ui_fix_in_settings)) }
    }
}

@Composable
fun ActivityLogScreen(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader(stringResource(R.string.ui_activity_log), onBack)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .padding(24.dp),
        ) {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Lucide(LucideIcon.History, MaterialTheme.colorScheme.onSurfaceVariant, size = 26.dp)
                }
                Text(stringResource(R.string.ui_no_logs), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
