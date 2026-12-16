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
                    Text("‹ 返回")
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
                0 -> WelcomeStep(onStart = { go(1) }, onHow = { go(1) })
                1 -> PrincipleStep(onNext = { go(2) })
                2 -> TierStep(state, callbacks, onNext = { go(3) })
                3 -> GrantStep(state, callbacks, onNext = { go(4) })
                4 -> PairingStep(state, onNext = { go(5) })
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
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { secondary() }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WelcomeStep(onStart: () -> Unit, onHow: () -> Unit) {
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
            Spacer(Modifier.height(16.dp))
            Text(
                "agent 在另一个屏幕上干活，你的屏幕不受影响。",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        PrimaryButton("开始设置", onStart)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SecondaryTextButton("先看看它如何工作", onHow)
        }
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
                "隔离：你的屏幕不被碰，agent 在独立的虚拟屏上操作。",
                "监督：悬浮球与预览小窗随时能看它在做什么。",
                "叫停：三击悬浮球，或双击音量键，立即停止。",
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
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    StepScaffold(
        title = "让 agent 用哪一级权限",
        primaryText = "用这一级继续",
        onPrimary = onNext,
        primaryEnabled = selected != null,
    ) {
        BodyText("功能按最低够用级别运行，低级不会偷走高级通道；随时可降级。")
        SelectCard(
            title = "一级 · 无障碍",
            selected = selected == 1,
            onClick = { selected = 1; callbacks.onTierChange(1) },
        ) {
            BulletList(listOf("看屏幕、点按、输入", "零额外权限，风险最低", "适合先试用"))
        }
        SelectCard(
            title = "二级 · Shizuku",
            selected = selected == 2,
            badge = "推荐",
            onClick = { selected = 2; callbacks.onTierChange(2) },
        ) {
            BulletList(listOf("ADB 级能力与虚拟屏", "悬浮窗增强，监督更完整", "适合大多数人"))
        }
        SelectCard(
            title = "三级 · Root",
            selected = selected == 3,
            danger = true,
            onClick = { selected = 3; callbacks.onTierChange(3) },
        ) {
            BulletList(listOf("最高权限，镜像推流、跨屏搬运", "风险最高", "适合已 root 的极客"))
        }
        if (selected == null) {
            BodyText("请选择一级后继续。推荐二级，但不会替你预选。")
        }
    }
}

@Composable
private fun GrantStep(state: DostUiState, callbacks: DostCallbacks, onNext: () -> Unit) {
    when (state.tier) {
        2 -> {
            StepScaffold(
                title = "启动 Shizuku 并授权",
                primaryText = "继续",
                onPrimary = onNext,
                primaryEnabled = state.shizukuEnabled,
                secondary = {
                    SecondaryTextButton("降级回一级继续", onClick = { callbacks.onTierChange(1) })
                },
            ) {
                if (state.shizukuEnabled) {
                    StatusLine(ok = true, text = "Shizuku 已授权，可以继续。")
                } else {
                    StatusLine(ok = false, text = "还没有检测到 Shizuku 授权。")
                    BodyText(
                        "先打开 Shizuku 应用并启动服务（无线调试或电脑 ADB），" +
                            "再回到 Dost。若未安装，请先从官方渠道安装 Shizuku。" +
                            "被拒绝时可以重试，或降级回一级继续。",
                    )
                    OutlinedButton(
                        onClick = callbacks.onOpenShizuku,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text("打开 Shizuku 应用") }
                }
            }
        }
        3 -> {
            StepScaffold(
                title = "授予 Root 权限",
                primaryText = "继续",
                onPrimary = onNext,
                secondary = {
                    SecondaryTextButton("降级回一级继续", onClick = { callbacks.onTierChange(1) })
                },
            ) {
                BodyText(
                    "Root 授权由你的 root 管理器弹窗确认。点下方按钮打开旧版界面完成探针授权，" +
                        "被拒绝时可以重试，或降级回一级继续。",
                )
                OutlinedButton(
                    onClick = callbacks.onOpenLegacyUi,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(percent = 50),
                ) { Text("打开旧版界面授权") }
            }
        }
        else -> {
            // Returning from system settings auto-detects and advances once.
            var wasOff by rememberSaveable { mutableStateOf(!state.accessibilityOn) }
            LaunchedEffect(state.accessibilityOn) {
                if (state.accessibilityOn && wasOff) {
                    wasOff = false
                    onNext()
                }
            }
            StepScaffold(
                title = "开启无障碍服务",
                primaryText = "继续",
                onPrimary = onNext,
                primaryEnabled = state.accessibilityOn,
            ) {
                if (state.accessibilityOn) {
                    StatusLine(ok = true, text = "无障碍服务已开启，可以继续。")
                } else {
                    StatusLine(ok = false, text = "无障碍服务尚未开启。")
                    BodyText(
                        "在系统设置中找到「Dost」无障碍服务并开启。" +
                            "开启后回到 Dost 会自动检测并前进，不需要回来点确认。",
                    )
                    OutlinedButton(
                        onClick = callbacks.onOpenAccessibilitySettings,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = RoundedCornerShape(percent = 50),
                    ) { Text("去系统设置开启") }
                }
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
                warn -> DostBrand.Amber
                else -> MaterialTheme.colorScheme.error
            },
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PairingStep(state: DostUiState, onNext: () -> Unit) {
    var method by rememberSaveable { mutableStateOf(0) }
    val transition = rememberInfiniteTransition(label = "pairing-breath")
    val breath by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "pairing-alpha",
    )
    StepScaffold(
        title = "连接你的 agent",
        primaryText = "继续",
        onPrimary = onNext,
        secondary = { SecondaryTextButton("稍后配对", onNext) },
    ) {
        SelectCard("同一 Wi-Fi 直连", selected = method == 0, badge = "默认", onClick = { method = 0 }) {
            BodyText("同一网络可用，默认关闭、需要鉴权，只绑定局域网。")
        }
        SelectCard("不在同一网络也能连", selected = method == 1, onClick = { method = 1 }) {
            BodyText("通过隧道服务远程连接，需要对应的账号。")
        }
        SelectCard("用自己的服务器转发", selected = method == 2, onClick = { method = 2 }) {
            BodyText("数据经过你自己的机器，适合自托管。")
        }
        Spacer(Modifier.height(8.dp))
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
            if (state.hostname.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    state.hostname,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(10.dp).alpha(breath).clip(CircleShape)
                        .background(DostBrand.Approval),
                )
                Spacer(Modifier.width(10.dp))
                Text("正在等待连接…", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(8.dp))
            BodyText("连接方出现后，必须在这台手机上点按确认，不可跳过。")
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
        ) { BodyText("所有写操作都先弹授权卡问你。最稳，也最常打扰。") }
        SelectCard(
            "均衡 Balanced", selected = selected == "delegate", badge = "默认",
            onClick = { selected = "delegate"; callbacks.onApprovalModeChange("delegate") },
        ) { BodyText("只拦截敏感操作，日常动作直接执行。适合大多数人。") }
        SelectCard(
            "全自动 Autonomous", selected = selected == "full", danger = true,
            onClick = { confirmFull = true },
        ) {
            Text(
                "全部放行，敏感操作不再逐次询问。风险最高。",
                style = MaterialTheme.typography.bodyMedium,
                color = DostBrand.Danger,
            )
        }
        BodyText(
            "无论哪一档：禁止操作 Dost 自身、禁止读取密钥、" +
                "摄像头与麦克风指示常显、急停永远生效。",
        )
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
        BodyText("形象优先级：你手动选的 > agent 推送的 > 应用默认表情球。")
        BulletList(
            listOf(
                "agent 推送的形象会自动生效，不需要在这里选择。",
                "手动选图后，推送不再覆盖；设置里可清除手动选择，恢复推送。",
                "透明底图片效果最好，预览即所见。",
            ),
        )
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
                summary = "监督与急停入口，默认开启",
                checked = state.ballAlways,
                onCheckedChange = callbacks.onBallAlwaysChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "操控跑马灯",
                summary = "agent 操控时屏幕边缘流光提示",
                checked = state.showOverlay,
                onCheckedChange = callbacks.onShowOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "默认助手",
                summary = "长按电源或手势唤起，跳转系统设置",
                showChevron = true,
                onClick = callbacks.onOpenDefaultAssistantSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = "常驻通知按钮",
                summary = "通知里停止与踢线，需要通知监听授权",
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
        }
        BodyText("快捷磁贴、Widget 与语音唤醒可在设置里补开，语音唤醒默认关闭。")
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
                summary = state.hostname.ifBlank { "尚未配置连接地址，可稍后配对" },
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
        } else {
            BodyText("测试连接会做一次真实往返检查，并显示结果与恢复路径。")
        }
    }
}
