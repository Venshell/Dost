package com.dost.ui

import androidx.compose.animation.core.RepeatMode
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
                    Text("返回")
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (step < 8) "第 ${step + 1} 步，共 8 步" else "设置完成",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { (step + 1).toFloat() / STEP_COUNT },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
        )
        Box(Modifier.weight(1f)) {
            when (step) {
                0 -> WelcomeStep(onStart = { go(1) })
                1 -> PrincipleStep(onNext = { go(2) })
                2 -> TierStep(state, callbacks, onNext = { go(3) })
                3 -> GrantStep(state, callbacks, onNext = { go(4) })
                4 -> PairingStep(state, callbacks, onNext = { go(5) })
                5 -> ApprovalStep(state, callbacks, onNext = { go(6) })
                6 -> BallImageStep(callbacks, onNext = { go(7) })
                7 -> EntryStep(state, callbacks, onNext = { go(8) })
                else -> CompleteStep(state, callbacks)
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
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DostFace(size = 120.dp)
            Spacer(Modifier.height(32.dp))
            Text(
                "Dost — 你 agent 在手机上的朋友，它会做事。",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
        }
        PrimaryButton("开始设置", onStart)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PrincipleStep(onNext: () -> Unit) {
    StepScaffold("它如何工作", "继续", onNext) {
        // Dual-screen diagram: your screen untouched, agent works on its own.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ScreenMock("你的屏幕", "不受影响", active = false, modifier = Modifier.weight(1f))
            ScreenMock("agent 的屏幕", "动作只落在这里", active = true, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        BulletList(
            listOf(
                "隔离：独立虚拟屏",
                "监督：悬浮球与预览小窗",
                "叫停：三击悬浮球，或双击音量键",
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
        title = "让 agent 用哪一级权限",
        primaryText = "用这一级继续",
        onPrimary = onNext,
        primaryEnabled = backendOk,
    ) {
        SelectCard(
            title = "一级 · 无障碍",
            selected = selected == 1,
            onClick = { pick(1) },
        ) {
            BulletList(listOf("看屏幕、点按、输入", "零额外权限"))
        }
        SelectCard(
            title = "二级 · Shizuku",
            selected = selected == 2,
            badge = "推荐",
            onClick = { pick(2) },
        ) {
            BulletList(listOf("ADB 级能力与虚拟屏", "悬浮窗增强"))
        }
        SelectCard(
            title = "三级 · Root",
            selected = selected == 3,
            danger = true,
            onClick = { pick(3) },
        ) {
            BulletList(listOf("镜像推流、跨屏搬运", "风险最高"))
        }
        if (selected != null && selected!! >= 2 && !backendOk) {
            when {
                !state.shizukuBinderAlive -> {
                    BodyText("Shizuku 未运行，先启动它再回来授权。")
                    OutlinedButton(
                        onClick = callbacks.onOpenShizuku,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text("打开 Shizuku") }
                }
                !state.shizukuGranted -> {
                    BodyText("等待 Shizuku 授权，批准后自动解锁继续。")
                    OutlinedButton(
                        onClick = callbacks.onRequestShizukuPermission,
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text("重新请求授权") }
                }
                else -> BodyText(
                    "Shizuku 当前不是 root 模式（uid ${state.shizukuUid}），" +
                        "三级需要以 root 启动 Shizuku，或退回选二级。",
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
        title = "授予权限",
        primaryText = "继续",
        onPrimary = onNext,
        primaryEnabled = allOk,
    ) {
        GrantRow(
            title = "无障碍服务",
            granted = state.accessibilityOn,
            actionText = "去开启",
            onAction = callbacks.onOpenAccessibilitySettings,
        )
        GrantRow(
            title = "通知访问",
            granted = state.notificationState > 0,
            warn = state.notificationState == 1,
            actionText = if (state.notificationState == 1) "去修复" else "去开启",
            onAction = callbacks.onOpenNotificationSettings,
        )
        GrantRow(
            title = "悬浮窗",
            granted = state.overlayGranted,
            actionText = "去开启",
            onAction = callbacks.onOpenOverlaySettings,
        )
        GrantRow(
            title = "电池优化白名单",
            granted = state.batteryExempt,
            actionText = "去开启",
            onAction = callbacks.onRequestBatteryExemption,
        )
        // No reliable detection API for vendor switches: tier 2/3
        // auto-grant marks these handled, and sending the user to the
        // vendor page marks them too — green on return, never hanging.
        GrantRow(
            title = "自启动 / 后台运行",
            granted = state.autostartHandled,
            optional = true,
            actionText = "去设置",
            onAction = {
                callbacks.onMarkOptionalHandled("autostart")
                callbacks.onOpenBackgroundSettings()
            },
        )
        GrantRow(
            title = "后台弹出界面",
            granted = state.bgPopupHandled,
            optional = true,
            actionText = "去设置",
            onAction = {
                callbacks.onMarkOptionalHandled("bg_popup")
                callbacks.onOpenBackgroundSettings()
            },
        )
        if (state.tier >= 2) {
            GrantRow(
                title = if (state.tier == 3) "Root（Shizuku uid 0）" else "Shizuku",
                granted = tierOk,
                actionText = if (state.shizukuBinderAlive) "请求授权" else "打开 Shizuku",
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
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (granted && !warn) DostBrand.Healthy.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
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
            if (optional) "$title（可选）" else title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (granted && !warn) {
            Lucide(LucideIcon.Check, DostBrand.Healthy, size = 22.dp)
        } else {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(percent = 50),
            ) { Text(actionText) }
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
    // "稍后配对" is the explicit bypass.
    val pairable = state.tsLoggedIn && state.mcpUrl.isNotBlank() &&
        state.pairingCode.isNotBlank()
    val ready = pairable && state.funnelReady
    StepScaffold(
        title = "连接你的 agent",
        primaryText = "继续",
        onPrimary = onNext,
        primaryEnabled = ready,
        secondary = { SecondaryTextButton("稍后配对", onNext) },
    ) {
        GrantRow(
            title = "本地服务",
            granted = state.serviceRunning,
            actionText = "启动",
            onAction = callbacks.onStartService,
        )
        GrantRow(
            title = "Tailscale 登录",
            granted = state.tsLoggedIn,
            warn = state.serviceRunning && !state.tsLoggedIn && state.authUrl.isBlank(),
            actionText = if (state.authUrl.isBlank()) "重试" else "去登录",
            onAction = {
                // No login link yet: never a silent no-op. Kick the service
                // so tsfunnel re-emits its login state.
                if (state.authUrl.isNotBlank()) callbacks.onOpenTailscaleLogin(state.authUrl)
                else callbacks.onStartService()
            },
        )
        GrantRow(
            title = "HTTPS 证书",
            granted = state.funnelReady,
            warn = state.tsLoggedIn && !state.funnelReady,
            actionText = if (state.certProvisioning) "签发中" else "重试",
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
                "配对码",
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
                    !state.serviceRunning -> "点上方「启动」启动本地服务"
                    !state.tsLoggedIn && state.authUrl.isBlank() ->
                        "等待 Tailscale 登录链接…"
                    !state.tsLoggedIn -> "点上方「去登录」完成 Tailscale 登录"
                    state.setupError.isNotBlank() ->
                        "Funnel 还没开启，先在 Tailscale 后台开启 Funnel，开启后这里会自动继续"
                    ready ->
                        "证书已确认。复制连接提示词发给你的 agent，agent 连接时在本机确认"
                    state.certProvisioning ->
                        "正在为这个地址签发 HTTPS 证书（Tailscale 经 Let's Encrypt），" +
                            "签好后这里会出现复制按钮，通常几分钟"
                    pairable ->
                        "Funnel 准备中，证书确认后这里会出现复制按钮"
                    else -> "等待连接地址…"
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
        title = "敏感操作要不要先问你",
        primaryText = "下一步",
        onPrimary = onNext,
        primaryEnabled = selected != null,
    ) {
        SelectCard(
            "严格 Strict", selected = selected == "ask",
            onClick = { selected = "ask"; callbacks.onApprovalModeChange("ask") },
        ) { BodyText("所有写操作都先问你") }
        SelectCard(
            "均衡 Balanced", selected = selected == "delegate", badge = "默认",
            onClick = { selected = "delegate"; callbacks.onApprovalModeChange("delegate") },
        ) { BodyText("只拦截敏感操作") }
        SelectCard(
            "全自动 Autonomous", selected = selected == "full", danger = true,
            onClick = { confirmFull = true },
        ) {
            Text(
                "全部放行，风险最高",
                style = MaterialTheme.typography.bodyMedium,
                color = DostBrand.Danger,
            )
        }
        BodyText(
            "无论哪一档：禁止操作 Dost 自身、禁止读取密钥、" +
                "摄像头与麦克风指示常显、急停永远生效。",
        )
        // Shell approval cards always headline the plain-language final
        // purpose; this picks whether the raw command statement shows too.
        Text("命令授权卡显示多详细", style = MaterialTheme.typography.titleMedium)
        SelectCard(
            "简单", selected = state.approvalDetailLevel == "simple",
            onClick = { callbacks.onApprovalDetailLevelChange("simple") },
        ) { BodyText("只有目的，如「卸载某个应用」") }
        SelectCard(
            "详细", selected = state.approvalDetailLevel == "detailed",
            onClick = { callbacks.onApprovalDetailLevelChange("detailed") },
        ) { BodyText("目的 + 命令语句原文") }
    }
    if (confirmFull) {
        AlertDialog(
            onDismissRequest = { confirmFull = false },
            title = { Text("开启全自动？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "agent 的敏感操作将不再逐次询问。" +
                            if (state.tier == 3) "当前是三级 Root，后果更严重。" else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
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
            },
            confirmButton = {
                TextButton(
                    enabled = acknowledged,
                    onClick = {
                        selected = "full"
                        callbacks.onApprovalModeChange("full")
                        confirmFull = false
                    },
                ) { Text("确认开启全自动", color = DostBrand.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFull = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun BallImageStep(callbacks: DostCallbacks, onNext: () -> Unit) {
    StepScaffold(
        title = "悬浮球长什么样",
        primaryText = "用默认形象继续",
        onPrimary = onNext,
        secondary = { SecondaryTextButton("选一张图", callbacks.onPickBallImage) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            DostFace(size = 120.dp)
        }
    }
}

@Composable
private fun EntryStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    StepScaffold(
        title = "从哪里叫出 Dost",
        primaryText = "继续",
        onPrimary = onNext,
        secondary = { SecondaryTextButton("全部跳过，之后在设置里补", onNext) },
    ) {
        PreferenceGroup {
            PreferenceRow(
                title = "悬浮球常显",
                checked = state.ballAlways,
                onCheckedChange = callbacks.onBallAlwaysChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "操控跑马灯",
                checked = state.showOverlay,
                onCheckedChange = callbacks.onShowOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "默认助手",
                showChevron = true,
                onClick = callbacks.onOpenDefaultAssistantSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "常驻通知按钮",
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
        title = "准备好了",
        primaryText = if (testing) "正在测试连接…" else "测试连接",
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
            ) { Text("进入 Dost") }
        },
    ) {
        PreferenceGroup {
            PreferenceRow("权限级别", value = tierName(state.tier))
            PreferenceDivider()
            PreferenceRow(
                "授权档位",
                value = approvalName(state.approvalMode),
                titleColor = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
            )
            PreferenceDivider()
            PreferenceRow(
                "连接",
                summary = state.mcpUrl.ifBlank { state.hostname }.ifBlank { "未配置" },
                value = if (state.pairingCode.isBlank()) "未配对" else "配对码 ${groupedPairingCode(state.pairingCode)}",
            )
            PreferenceDivider()
            PreferenceRow("悬浮球", value = if (state.ballAlways) "常显" else "非常显")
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
