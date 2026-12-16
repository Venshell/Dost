package com.dost.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Bottom-sheet approval card (pure display component; the overlay host owns
 * queueing, timeout semantics and RPC). Two keys only, positions fixed:
 * allow filled, reject outlined. Timeout always means reject.
 *
 * Information hierarchy: final purpose > source screen & target app >
 * concrete action > consequence. The 3dp top bar drains calmly,
 * blue -> amber, never red-flashing.
 */
@Composable
fun ApprovalCard(
    purpose: String,
    sourceScreen: String,
    targetApp: String,
    action: String,
    consequence: String? = null,
    /** 1f = full time left, 0f = timed out (reject). */
    remainingFraction: Float = 1f,
    queueText: String? = null,
    enabled: Boolean = true,
    onAllow: () -> Unit = {},
    onReject: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val fraction = remainingFraction.coerceIn(0f, 1f)
    val barColor = lerp(DostBrand.Amber, DostBrand.Approval, fraction)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(
                "需要你的授权",
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer,
            )
            if (queueText != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    queueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        // Final purpose first: why, before what.
        Text(purpose, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Text(
            "来源：$sourceScreen · 目标应用：$targetApp",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(action, style = MaterialTheme.typography.bodyMedium)
        if (consequence != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                consequence,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "不操作将在倒计时结束后默认拒绝，命令不会执行。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onReject,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RoundedCornerShape(percent = 50),
            ) {
                Text("拒绝", style = MaterialTheme.typography.labelLarge)
            }
            Button(
                onClick = onAllow,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RoundedCornerShape(percent = 50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DostBrand.Approval,
                    contentColor = Color.White,
                ),
            ) {
                Text("允许这一次", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Dual-track preview: sample data only, approving here runs nothing. */
@Composable
fun ApprovalPreviewScreen(onBack: () -> Unit) {
    var remaining by remember { mutableFloatStateOf(1f) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(result) {
        if (result == null) {
            remaining = 1f
            while (remaining > 0f) {
                delay(100)
                remaining = (remaining - 0.01f).coerceAtLeast(0f)
            }
            if (result == null) result = "已超时，默认拒绝（预览，未执行任何操作）。"
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 16.dp)) {
        ScreenHeader("授权卡预览", onBack)
        BodyText("这是新版授权卡的样子，使用示例内容。点按按钮不会真的放行或拒绝任何操作。")
        Spacer(Modifier.weight(1f))
        if (result != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(result!!, style = MaterialTheme.typography.bodyLarge)
                    PrimaryButton("再看一次", onClick = { result = null })
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            ApprovalCard(
                purpose = "帮你把会议纪要发给同事",
                sourceScreen = "虚拟屏",
                targetApp = "微信",
                action = "点击「发送」按钮，发送一条文字消息",
                consequence = "消息发出后对方可见，无法撤回（2 分钟内可在微信内撤回）。",
                remainingFraction = remaining,
                queueText = "第 1 个，共 1 个",
                onAllow = { result = "已允许这一次（预览，未执行任何操作）。" },
                onReject = { result = "已拒绝，命令未执行（预览）。" },
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
