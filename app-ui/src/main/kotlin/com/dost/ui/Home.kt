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

        HeroCard(state, callbacks, hero)
        ConnectionCard(state, onOpenSettings)
        BadgeRow(state, onOpenSettings)
        VirtualScreenCard(state)
        StatusRows(state, callbacks)

        SectionTitle("快捷入口")
        PreferenceGroup {
            PreferenceRow("设置", showChevron = true, onClick = onOpenSettings)
            PreferenceDivider()
            PreferenceRow("敏感 App 名单", showChevron = true, onClick = onOpenSensitive)
            PreferenceDivider()
            PreferenceRow("活动日志", showChevron = true, onClick = onOpenActivityLog)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HeroCard(state: DostUiState, callbacks: DostCallbacks, hero: HeroState) {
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
    val (title, body) = when (hero) {
        HeroState.NOT_CONNECTED -> "尚未连接" to ""
        HeroState.IDLE -> "等待 agent 连接" to ""
        HeroState.CONNECTED -> "agent 已连接" to
            state.clientNames.ifBlank { state.lastAgentName }
        HeroState.RUNNING -> "agent 正在虚拟屏上操作" to "双击悬浮球看预览 · 三击停止"
        HeroState.PAUSED -> "已暂停" to ""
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
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        if (body.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = callbacks.onEmergencyStop,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                shape = RoundedCornerShape(percent = 50),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, DostBrand.Danger),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DostBrand.Danger),
            ) {
                Text("紧急停止", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { callbacks.onPausedChange(!state.paused) },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                shape = RoundedCornerShape(percent = 50),
            ) {
                Text(if (state.paused) "恢复运行" else "暂停")
            }
        }
    }
}

@Composable
private fun ConnectionCard(state: DostUiState, onOpenSettings: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(20.dp),
    ) {
        Text("连接", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        if (state.mcpUrl.isBlank() && state.hostname.isBlank() && state.pairingCode.isBlank()) {
            BodyText("尚未配对")
            Spacer(Modifier.height(16.dp))
            PrimaryButton("去配对", onOpenSettings)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("配对码", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        groupedPairingCode(state.pairingCode),
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(percent = 50),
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
}

@Composable
private fun BadgeRow(state: DostUiState, onOpenSettings: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            // Whole badge row leads to settings; keep touch target honest via button below.
            Badge(
                tierName(state.tier),
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurface,
            )
        }
        if (state.approvalMode == "full") {
            Badge("全自动 Autonomous", DostBrand.Danger, MaterialTheme.colorScheme.onError)
        } else {
            Badge(
                approvalName(state.approvalMode),
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(percent = 50),
        ) { Text("调整") }
    }
}

@Composable
private fun VirtualScreenCard(state: DostUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("agent 的屏幕", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (state.virtualRunning) {
                Badge("运行中", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun StatusRows(state: DostUiState, callbacks: DostCallbacks) {
    PreferenceGroup {
        // Notification listener three states; authorized-but-disconnected is
        // a dark-red warning, never healthy green.
        when (state.notificationState) {
            2 -> PreferenceRow(
                title = "通知监听",
                summary = "已授权并已连接",
            )
            1 -> Column(
                Modifier
                    .fillMaxWidth()
                    .background(warnContainerColor())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(warnColor())
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "通知监听已授权，但未连接",
                        style = MaterialTheme.typography.bodyLarge,
                        color = onWarnContainerColor(),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "关闭再重新开启通知访问可恢复",
                    style = MaterialTheme.typography.bodySmall,
                    color = onWarnContainerColor(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = callbacks.onOpenNotificationSettings,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(percent = 50),
                ) { Text("去系统设置修复") }
            }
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
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(warnContainerColor())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(warnColor())
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "无障碍已授权，但未连接",
                        style = MaterialTheme.typography.bodyLarge,
                        color = onWarnContainerColor(),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "正在自动恢复；关闭再重新开启无障碍也可恢复",
                    style = MaterialTheme.typography.bodySmall,
                    color = onWarnContainerColor(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = callbacks.onOpenAccessibilitySettings,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(percent = 50),
                ) { Text("去系统设置修复") }
            }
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
