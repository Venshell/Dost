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

private enum class HeroState { NOT_CONNECTED, IDLE, RUNNING, PAUSED }

@Composable
fun HomeScreen(
    state: DostUiState,
    callbacks: DostCallbacks,
    onOpenSettings: () -> Unit,
    onOpenSensitive: () -> Unit,
    onOpenActivityLog: () -> Unit,
) {
    val hero = when {
        state.paused -> HeroState.PAUSED
        state.virtualRunning -> HeroState.RUNNING
        state.hostname.isBlank() -> HeroState.NOT_CONNECTED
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
            PreferenceRow("设置", summary = "权限、档位、悬浮球与连接", showChevron = true, onClick = onOpenSettings)
            PreferenceDivider()
            PreferenceRow("敏感 App 名单", summary = "禁止或强制授权的应用", showChevron = true, onClick = onOpenSensitive)
            PreferenceDivider()
            PreferenceRow("活动日志", summary = "agent 做过什么", showChevron = true, onClick = onOpenActivityLog)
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
            HeroState.IDLE -> MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(300),
        label = "hero-color",
    )
    val (title, body) = when (hero) {
        HeroState.NOT_CONNECTED -> "尚未连接" to "还没有配置连接地址。完成配对后，agent 才能操作这台手机。"
        HeroState.IDLE -> "等待 agent 连接" to "连接地址已配置，agent 接入后会在虚拟屏上干活，你的屏幕不受影响。"
        HeroState.RUNNING -> "agent 正在虚拟屏上操作" to "你的屏幕不受影响。双击悬浮球可看预览，三击立即停止。"
        HeroState.PAUSED -> "已暂停" to "agent 的操作已被暂停。恢复后才会继续。"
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
                    HeroState.IDLE -> DostBrand.Healthy
                    HeroState.PAUSED -> DostBrand.Amber
                    HeroState.NOT_CONNECTED -> MaterialTheme.colorScheme.outline
                },
            )
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        if (state.hostname.isBlank() && state.pairingCode.isBlank()) {
            BodyText("尚未配对。配对后 agent 才能连上这台手机，连接时必须在手机上点按确认。")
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
            if (state.hostname.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    state.hostname,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
        Spacer(Modifier.height(8.dp))
        if (state.virtualRunning) {
            BodyText("虚拟屏正在运行，agent 的动作只落在那块屏幕上。双击悬浮球查看预览小窗。")
        } else {
            BodyText("虚拟屏未运行。agent 开始任务时会自动创建，任务结束或断连后回收。")
        }
    }
}

@Composable
private fun StatusRows(state: DostUiState, callbacks: DostCallbacks) {
    PreferenceGroup {
        // Notification listener three states; authorized-but-disconnected is
        // an amber warning, never healthy green.
        when (state.notificationState) {
            2 -> PreferenceRow(
                title = "通知监听",
                summary = "已授权并已连接",
            )
            1 -> Column(
                Modifier
                    .fillMaxWidth()
                    .background(DostBrand.AmberContainer)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(DostBrand.Amber)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "通知监听已授权，但未连接",
                        style = MaterialTheme.typography.bodyLarge,
                        color = DostBrand.OnAmberContainer,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "系统可能杀掉了监听服务，通知相关功能暂时不可用。" +
                        "去系统设置关闭再重新开启 Dost 的通知访问，可恢复连接。",
                    style = MaterialTheme.typography.bodySmall,
                    color = DostBrand.OnAmberContainer,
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
                summary = "未授权。开启后 agent 才能读取通知、常驻通知按钮才可用",
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
        }
        PreferenceDivider()
        if (state.accessibilityOn) {
            PreferenceRow(title = "无障碍服务", summary = "已开启")
        } else {
            PreferenceRow(
                title = "无障碍服务",
                summary = "未开启。一级权限与读屏依赖它，点按去系统设置开启",
                showChevron = true,
                onClick = callbacks.onOpenAccessibilitySettings,
            )
        }
        if (state.tier >= 2) {
            PreferenceDivider()
            PreferenceRow(
                title = "Shizuku",
                summary = if (state.shizukuEnabled) "已授权" else "未授权，点按打开 Shizuku 应用启动并授权",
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
                Text("日志界面即将接入", style = MaterialTheme.typography.titleMedium)
                BodyText(
                    "活动日志的本地记录已在底座中保存，Compose 日志列表随后续里程碑接入。" +
                        "在此之前，可在旧版界面查看记录。",
                )
            }
        }
    }
}
