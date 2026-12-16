package com.dost.ui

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
import androidx.compose.foundation.layout.width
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

private enum class HeroState { NOT_CONNECTED, IDLE, CONNECTED, RUNNING, PAUSED }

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
            HeroState.NOT_CONNECTED -> MaterialTheme.colorScheme.surfaceContainerLow
            HeroState.CONNECTED -> MaterialTheme.colorScheme.surfaceContainer
            HeroState.IDLE -> MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(300),
        label = "hero-color",
    )
    val title = when (hero) {
        HeroState.NOT_CONNECTED -> "尚未连接"
        HeroState.IDLE -> "等待 agent 连接"
        HeroState.CONNECTED -> "agent 已连接"
        HeroState.RUNNING -> "agent 正在虚拟屏上操作"
        HeroState.PAUSED -> "已暂停"
    }
    val body = if (hero == HeroState.CONNECTED) {
        state.clientNames.ifBlank { state.lastAgentName }
    } else {
        ""
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(container)
            .padding(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when (hero) {
                    HeroState.RUNNING -> DostBrand.Approval
                    HeroState.CONNECTED -> DostBrand.Healthy
                    HeroState.IDLE -> MaterialTheme.colorScheme.outline
                    HeroState.PAUSED -> warnColor()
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
        InfoLine("版本", state.versionName.ifBlank { "—" })
        InfoLine("权限级别", tierName(state.tier))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "授权档位",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                approvalName(state.approvalMode),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(12.dp))
            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
            ) { Text("调整") }
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Stop is a calm dark-red tonal fill (warn palette), not bright
            // red outline on dark — same height/shape as Pause beside it.
            Button(
                onClick = callbacks.onEmergencyStop,
                modifier = Modifier.weight(1f).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = warnContainerColor(),
                    contentColor = onWarnContainerColor(),
                ),
            ) {
                Text("停止", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { callbacks.onPausedChange(!state.paused) },
                modifier = Modifier.weight(1f).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
            ) {
                Text(if (state.paused) "恢复运行" else "暂停")
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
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
                Text("连接", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                BodyText("尚未配对")
                Spacer(Modifier.height(12.dp))
                PrimaryButton("去配对", onOpenSettings)
            }
        } else {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "配对码",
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
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.heightIn(min = DostButtonHeight),
                        shape = DostButtonShape,
                    ) { Text("去配对") }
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
                        "已连接：${state.clientNames}",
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
            title = "agent 的屏幕",
            summary = if (state.virtualRunning) "运行中" else "未运行",
        )
        PreferenceDivider()
        // Notification listener three states; authorized-but-disconnected
        // is a dark-red warning, never healthy green.
        when (state.notificationState) {
            2 -> PreferenceRow(title = "通知监听", summary = "已授权并已连接")
            1 -> WarnRow(
                title = "通知监听已授权，但未连接",
                onFix = callbacks.onOpenNotificationSettings,
            )
            else -> PreferenceRow(
                title = "通知监听",
                summary = "未授权",
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
        }
        PreferenceDivider()
        if (state.accessibilityOn && state.accessibilityBound) {
            PreferenceRow(title = "无障碍服务", summary = "已开启")
        } else if (state.accessibilityOn) {
            // Granted but unbound (overlay install): ball/presenter are
            // down and writes fail closed. Tier 2/3 self-heals; the
            // settings toggle is the manual path.
            WarnRow(
                title = "无障碍已授权，但未连接",
                onFix = callbacks.onOpenAccessibilitySettings,
            )
        } else {
            PreferenceRow(
                title = "无障碍服务",
                summary = "未开启",
                showChevron = true,
                onClick = callbacks.onOpenAccessibilitySettings,
            )
        }
        if (state.tier >= 2) {
            PreferenceDivider()
            PreferenceRow(
                title = "Shizuku",
                summary = if (state.shizukuEnabled) "已授权" else "未授权",
                showChevron = !state.shizukuEnabled,
                onClick = if (state.shizukuEnabled) null else callbacks.onOpenShizuku,
            )
        }
        PreferenceDivider()
        PreferenceRow("敏感 App 名单", showChevron = true, onClick = onOpenSensitive)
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
        ) { Text("去系统设置修复") }
    }
}

@Composable
fun ActivityLogScreen(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader("活动日志", onBack)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .padding(24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("暂无日志", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
