package com.dost.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Dost logo, exact paths from assets/logo.svg (final mark, viewBox 480x400,
 * stroke 24): brow line tangent to the two eye circles (o + rotated d),
 * s ear on the left, smile as the t crossbar with the dimple stroke at its
 * left end. Ink follows onSurface so it stays black on light, light on dark.
 * Paused only dims it; the mark itself never changes shape.
 */
@Composable
fun DostFace(modifier: Modifier = Modifier, size: Dp = 96.dp, paused: Boolean = false) {
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (paused) 0.4f else 1f)
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Dost 标志" },
    ) {
        // Fit the 480x400 viewBox into the square, centered.
        val k = this.size.width / 480f
        val oy = (this.size.height - 400f * k) / 2f
        fun p(x: Float, y: Float) = Offset(x * k, oy + y * k)
        val style = Stroke(width = 24f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun path(block: Path.() -> Unit) = drawPath(Path().apply(block), ink, style = style)
        path { moveTo(p(130f, 104f).x, p(130f, 104f).y); lineTo(p(394f, 104f).x, p(394f, 104f).y) }
        drawCircle(ink, radius = 46f * k, center = p(194f, 150f), style = style)
        drawCircle(ink, radius = 46f * k, center = p(326f, 150f), style = style)
        path {
            moveTo(p(108f, 142f).x, p(108f, 142f).y)
            cubicTo(p(78f, 142f).x, p(78f, 142f).y, p(74f, 172f).x, p(74f, 172f).y, p(98f, 184f).x, p(98f, 184f).y)
            cubicTo(p(118f, 194f).x, p(118f, 194f).y, p(114f, 224f).x, p(114f, 224f).y, p(84f, 226f).x, p(84f, 226f).y)
        }
        path {
            moveTo(p(164f, 256f).x, p(164f, 256f).y)
            cubicTo(p(204f, 292f).x, p(204f, 292f).y, p(316f, 292f).x, p(316f, 292f).y, p(356f, 256f).x, p(356f, 256f).y)
        }
        withTransform({ rotate(15f, p(160f, 256f)) }) {
            path {
                moveTo(p(164f, 241f).x, p(164f, 241f).y)
                cubicTo(p(156f, 253f).x, p(156f, 253f).y, p(156f, 261f).x, p(156f, 261f).y, p(162f, 271f).x, p(162f, 271f).y)
            }
        }
    }
}

/** The single filled primary action of a screen. Touch target >= 48dp. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(percent = 50),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SecondaryTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp),
    )
}

/** MIUIX-style grouped preference card: rounded container, rows inside. */
@Composable
fun PreferenceGroup(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) { content() }
}

@Composable
fun PreferenceDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 20.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

/** Preference row: title + summary + trailing switch or chevron. */
@Composable
fun PreferenceRow(
    title: String,
    summary: String? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    value: String? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .alpha(if (enabled) 1f else 0.45f)
        .then(
            when {
                !enabled -> Modifier
                onClick != null -> Modifier.clickable(role = Role.Button) { onClick() }
                onCheckedChange != null && checked != null -> Modifier.clickable(role = Role.Switch) {
                    onCheckedChange(!checked)
                }
                else -> Modifier
            },
        )
        .padding(horizontal = 20.dp, vertical = 12.dp)
    Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (summary != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (checked != null && onCheckedChange != null) {
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        } else if (showChevron) {
            Spacer(Modifier.width(8.dp))
            Text(
                "›",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Status is never color-only: dot + text label. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).clip(CircleShape).background(color))
}

@Composable
fun Badge(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(container)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = content, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Selectable card (tier / approval mode / connection). Selected state uses
 * shape + tone + a check mark, not color alone.
 */
@Composable
fun SelectCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    danger: Boolean = false,
    content: @Composable () -> Unit,
) {
    val borderColor = when {
        selected && danger -> DostBrand.Danger
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val container = when {
        selected && danger -> MaterialTheme.colorScheme.errorContainer
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(container)
            .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(20.dp))
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics { this.selected = selected }
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (danger) DostBrand.Danger else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (badge != null) {
                Badge(
                    badge,
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
            }
            if (selected) {
                Text(
                    "✓ 已选",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (danger) DostBrand.Danger else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun BulletList(items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { item ->
            Row {
                Text("•  ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun BodyText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onBack() }
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", style = MaterialTheme.typography.headlineSmall)
            }
            Spacer(Modifier.width(4.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

/** MCP address for the prompt: real mcpUrl first, hostname as fallback. */
internal fun mcpAddress(state: DostUiState): String {
    if (state.mcpUrl.isNotBlank()) return state.mcpUrl
    val host = state.hostname.trim()
    if (host.isBlank()) return ""
    return if (host.startsWith("http")) host else "https://$host/mcp"
}

/**
 * One-tap connection prompt for the user's agent, DroidPod-style: address,
 * pairing code, tool families and the guard rules, short enough to paste
 * into any agent chat.
 */
internal fun connectionPrompt(state: DostUiState): String = """
连接 Dost（手机 MCP 底座）：
- MCP 地址：${mcpAddress(state)}
- 配对码：${state.pairingCode}（连接时须在手机上确认）
- 工具：mobile_*（snapshot/screenshot/click/type/swipe/open_app 等主屏操作）、vdisplay_*（虚拟屏）、dost_*（shell/通知/设备状态）
- 规则：先 dost_get_device_state 看状态；优先用虚拟屏（vdisplay_create）不抢主屏，用完 vdisplay_stop 关闭；敏感操作会弹授权卡等用户批准，超时默认拒绝，不要绕过；不要操作 Dost 自身界面。
""".trimIndent()

/** Copies [connectionPrompt]; label flips to 已复制 as the only feedback. */
@Composable
fun CopyConnectionPromptButton(state: DostUiState, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = {
            clipboard.setText(AnnotatedString(connectionPrompt(state)))
            copied = true
        },
        enabled = state.pairingCode.isNotBlank() && mcpAddress(state).isNotBlank(),
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(percent = 50),
    ) {
        Text(if (copied) "已复制" else "复制连接提示词")
    }
}
