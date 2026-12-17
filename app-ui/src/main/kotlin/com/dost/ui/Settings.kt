package com.dost.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
    state: DostUiState,
    callbacks: DostCallbacks,
    onBack: () -> Unit,
    onOpenSensitive: () -> Unit,
    onOpenApprovalPreview: () -> Unit,
) {
    var tierDialog by rememberSaveable { mutableStateOf(false) }
    var modeDialog by rememberSaveable { mutableStateOf(false) }
    var shellDialog by rememberSaveable { mutableStateOf(false) }
    var detailDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding, vertical = 16.dp),
    ) {
        ScreenHeader("设置", onBack)

        SectionTitle("权限与授权")
        PreferenceGroup {
            PreferenceRow(
                title = "权限级别",
                value = tierName(state.tier),
                showChevron = true,
                onClick = { tierDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "授权档位",
                value = approvalName(state.approvalMode),
                titleColor = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
                showChevron = true,
                onClick = { modeDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "命令授权卡详细程度",
                summary = if (state.approvalDetailLevel == "simple") "只有目的" else "目的 + 命令语句",
                value = approvalDetailName(state.approvalDetailLevel),
                showChevron = true,
                onClick = { detailDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "通用命令执行",
                checked = state.genericShell,
                onCheckedChange = { want ->
                    if (want) shellDialog = true else callbacks.onGenericShellChange(false)
                },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "敏感 App 名单",
                showChevron = true,
                onClick = onOpenSensitive,
            )
        }

        SectionTitle("监督与显示")
        PreferenceGroup {
            PreferenceRow(
                title = "悬浮球",
                summary = when {
                    !state.ballEnabled -> "已关闭"
                    state.ballAlways -> "一直显示"
                    else -> "agent 工作时显示"
                },
                checked = state.ballEnabled,
                onCheckedChange = callbacks.onBallEnabledChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "悬浮球常显",
                checked = state.ballAlways,
                onCheckedChange = callbacks.onBallAlwaysChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "悬浮球自由移动",
                summary = "松手停在原地，不自动贴边",
                checked = state.ballFreeMove,
                onCheckedChange = callbacks.onBallFreeMoveChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "视线跟随",
                checked = state.ballGaze,
                onCheckedChange = callbacks.onBallGazeChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "操控跑马灯",
                checked = state.showOverlay,
                onCheckedChange = callbacks.onShowOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "新版悬浮层（双轨）",
                checked = state.useComposeOverlay,
                onCheckedChange = callbacks.onUseComposeOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "授权卡预览",
                showChevron = true,
                onClick = onOpenApprovalPreview,
            )
        }

        SectionTitle("连接与配对")
        PreferenceGroup {
            PreferenceRow(
                title = "配对码",
                value = groupedPairingCode(state.pairingCode),
            )
            if (state.hostname.isNotBlank()) {
                PreferenceDivider()
                PreferenceRow(title = "连接地址", summary = state.hostname)
            }
            PreferenceDivider()
            PreferenceRow(
                title = "通知监听",
                summary = when (state.notificationState) {
                    2 -> "已授权并已连接"
                    1 -> "已授权未连接"
                    else -> "未授权"
                },
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "无障碍服务",
                summary = if (state.accessibilityOn) "已开启" else "未开启",
                showChevron = true,
                onClick = callbacks.onOpenAccessibilitySettings,
            )
        }

        SectionTitle("后台运行")
        PreferenceGroup {
            PreferenceRow(
                title = "电池优化白名单",
                summary = if (state.batteryExempt) "已开启" else "未开启",
                showChevron = !state.batteryExempt,
                onClick = if (state.batteryExempt) null else callbacks.onRequestBatteryExemption,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "自启动 / 后台运行",
                showChevron = true,
                onClick = callbacks.onOpenBackgroundSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "后台弹出界面",
                showChevron = true,
                onClick = callbacks.onOpenBackgroundSettings,
            )
        }

        SectionTitle("关于")
        PreferenceGroup {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                DostFace(size = 72.dp)
            }
            PreferenceDivider()
            PreferenceRow(
                title = "版本",
                value = state.versionName.ifBlank { "0.1.0-m3.2" },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "开源许可证",
                summary = "MIT License",
            )
            PreferenceDivider()
            PreferenceRow(
                title = "致谢",
                summary = "DroidPod 上游",
            )
            PreferenceDivider()
            PreferenceRow(
                title = "重新运行设置向导",
                showChevron = true,
                onClick = {
                    callbacks.onOnboardingStepChange(0)
                    callbacks.onSetupCompleted(false)
                },
            )
            PreferenceDivider()
            PreferenceRow(
                title = "打开旧版界面",
                showChevron = true,
                onClick = callbacks.onOpenLegacyUi,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (tierDialog) {
        TierDialog(
            current = state.tier,
            onDismiss = { tierDialog = false },
            onPick = {
                callbacks.onTierChange(it)
                tierDialog = false
            },
        )
    }
    if (modeDialog) {
        ApprovalModeDialog(
            state = state,
            onDismiss = { modeDialog = false },
            onPick = {
                callbacks.onApprovalModeChange(it)
                modeDialog = false
            },
        )
    }
    if (detailDialog) {
        ApprovalDetailDialog(
            current = state.approvalDetailLevel,
            onDismiss = { detailDialog = false },
            onPick = {
                callbacks.onApprovalDetailLevelChange(it)
                detailDialog = false
            },
        )
    }
    if (shellDialog) {
        GenericShellDialog(
            onDismiss = { shellDialog = false },
            onConfirm = {
                callbacks.onGenericShellChange(true)
                shellDialog = false
            },
        )
    }
}

@Composable
private fun TierDialog(current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("权限级别") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    1 to "一级 · 无障碍 — 零额外权限，风险最低",
                    2 to "二级 · Shizuku — 虚拟屏与悬浮窗增强（推荐）",
                    3 to "三级 · Root — 最高权限，风险最高",
                ).forEach { (tier, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (tier == current) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                            )
                            .clickable(role = Role.RadioButton) { onPick(tier) }
                            .semantics { selected = tier == current }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (tier == 3) DostBrand.Danger else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (tier == current) {
                            Lucide(LucideIcon.Check, MaterialTheme.colorScheme.primary, size = 20.dp)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Loosening (strict -> loose) needs confirmation; tightening never does. */
@Composable
private fun ApprovalModeDialog(state: DostUiState, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var pendingLoosen by rememberSaveable { mutableStateOf<String?>(null) }
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("授权档位") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    Triple("ask", "严格 Strict", "所有写操作都先问你"),
                    Triple("delegate", "均衡 Balanced", "只拦截敏感操作（默认）"),
                    Triple("full", "全自动 Autonomous", "全部放行，不再逐次询问"),
                ).forEach { (mode, label, desc) ->
                    val isCurrent = state.approvalMode == mode
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                when {
                                    isCurrent && mode == "full" -> MaterialTheme.colorScheme.errorContainer
                                    isCurrent -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                },
                            )
                            .clickable(role = Role.RadioButton) {
                                if (approvalRank(mode) > approvalRank(state.approvalMode)) {
                                    pendingLoosen = mode
                                    acknowledged = false
                                } else {
                                    onPick(mode)
                                }
                            }
                            .semantics { selected = isCurrent }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (mode == "full") DostBrand.Danger
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isCurrent) {
                            Lucide(LucideIcon.Check, MaterialTheme.colorScheme.primary, size = 20.dp)
                        }
                    }
                }
                if (pendingLoosen != null) {
                    Text(
                        if (pendingLoosen == "full") {
                            "agent 的敏感操作将不再逐次询问。" +
                                if (state.tier == 3) "当前是三级 Root，后果更严重。" else ""
                        } else {
                            "放宽后，部分操作将不再逐次询问。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pendingLoosen == "full") DostBrand.Danger
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    if (pendingLoosen == "full") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                            Text(
                                "我已知晓全自动运行的风险，并熟悉三击悬浮球急停",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (pendingLoosen != null) {
                TextButton(
                    enabled = pendingLoosen != "full" || acknowledged,
                    onClick = { onPick(pendingLoosen!!) },
                ) {
                    Text(
                        "确认放宽",
                        color = if (pendingLoosen == "full") DostBrand.Danger
                        else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Shell approval-card detail: simple = purpose only, detailed = purpose + statement. */
@Composable
private fun ApprovalDetailDialog(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("命令授权卡详细程度") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    Triple("simple", "简单", "只有目的，如「卸载某个应用」"),
                    Triple("detailed", "详细", "目的 + 命令语句原文"),
                ).forEach { (level, label, desc) ->
                    val isCurrent = current == level
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                            )
                            .clickable(role = Role.RadioButton) { onPick(level) }
                            .semantics { selected = isCurrent }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isCurrent) {
                            Lucide(LucideIcon.Check, MaterialTheme.colorScheme.primary, size = 20.dp)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Enabling generic shell: risk copy + confirm button locked for 3 seconds. */
@Composable
private fun GenericShellDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var countdown by remember { mutableIntStateOf(3) }
    LaunchedEffect(Unit) {
        while (countdown > 0) {
            delay(1000)
            countdown -= 1
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("开启通用命令执行？") },
        text = {
            Text(
                "开启后，agent 可执行任意 shell 命令。守卫会拦截读取 Dost 自身数据、" +
                    "禁止操作 Dost 自身，急停永远生效；但这只是纵深防御——" +
                    "root 档下 shell 等于全机权限，黑名单拦不住所有写法。关闭即时生效。",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(enabled = countdown == 0, onClick = onConfirm) {
                Text(
                    if (countdown > 0) "确认开启（$countdown）" else "确认开启",
                    color = DostBrand.Danger,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun SensitiveAppsScreen(state: DostUiState, callbacks: DostCallbacks, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val apps = remember(state.installedApps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) state.installedApps
        else state.installedApps.filter { (label, pkg) ->
            label.lowercase().contains(q) || pkg.lowercase().contains(q)
        }
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 16.dp),
    ) {
        ScreenHeader("敏感 App 名单", onBack)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("搜索应用") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        )
        Spacer(Modifier.height(16.dp))
        if (apps.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(24.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (state.installedApps.isEmpty()) "还没有读到已安装应用" else "没有匹配的应用",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    BodyText(
                        if (state.installedApps.isEmpty()) {
                            "应用列表加载中或读取失败，稍后返回本页重试。"
                        } else {
                            "换个关键词试试，或清空搜索查看全部应用。"
                        },
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(apps, key = { it.second }) { (label, pkg) ->
                    SensitiveAppRow(
                        label = label,
                        packageName = pkg,
                        mode = state.sensitiveModes[pkg] ?: "FOLLOW",
                        onModeChange = { callbacks.onSensitiveModeChange(pkg, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SensitiveAppRow(
    label: String,
    packageName: String,
    mode: String,
    onModeChange: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(
            packageName,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeChip("完全禁止", selected = mode == "FORBIDDEN", danger = true, modifier = Modifier.weight(1f)) {
                onModeChange("FORBIDDEN")
            }
            ModeChip("每次授权", selected = mode == "ALWAYS_ASK", modifier = Modifier.weight(1f)) {
                onModeChange("ALWAYS_ASK")
            }
            ModeChip("跟随全局", selected = mode == "FOLLOW", modifier = Modifier.weight(1f)) {
                onModeChange("FOLLOW")
            }
        }
    }
}

@Composable
private fun ModeChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val container = when {
        selected && danger -> DostBrand.Danger
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        danger -> DostBrand.Danger
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics { this.selected = selected }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Lucide(LucideIcon.Check, content, size = 14.dp)
                Spacer(Modifier.width(4.dp))
            }
            Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}
