package com.dost.ui

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.graphicsLayer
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
    val logoDesc = stringResource(R.string.ui_logo_desc)
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = logoDesc },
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

/**
 * One button size for the whole app (m3.19): every primary, outlined and
 * text button is 52dp tall with the same pill shape, so 主界面 actions
 * （停止/暂停/去配对/调整/复制提示词） line up instead of each screen
 * picking its own height.
 */
val DostButtonHeight = 52.dp
val DostButtonShape = RoundedCornerShape(percent = 50)

/**
 * Press feedback (dost-design 3.1): scale 0.97, 120ms ease-out, transform
 * only. Returns the interaction source to hand to the clickable so the
 * scale tracks the real press, including cancellation.
 */
@Composable
fun rememberPressScale(): Pair<MutableInteractionSource, Modifier> {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(120),
        label = "press-scale",
    )
    return interaction to Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
}

/** The single filled primary action of a screen. Touch target >= 48dp. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val (interaction, press) = rememberPressScale()
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.then(press).fillMaxWidth().heightIn(min = DostButtonHeight),
        shape = DostButtonShape,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SecondaryTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (interaction, press) = rememberPressScale()
    TextButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.then(press).heightIn(min = DostButtonHeight),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 28.dp, bottom = 8.dp),
    )
}

/** MIUIX-style grouped preference card: rounded container, rows inside. */
@Composable
fun PreferenceGroup(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(20.dp),
            ),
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
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        } else if (showChevron || onClick != null) {
            // Clickable must look clickable: every navigable/editable row
            // carries the chevron, read-only rows never do.
            Spacer(Modifier.width(8.dp))
            Lucide(
                LucideIcon.ChevronRight,
                MaterialTheme.colorScheme.onSurfaceVariant,
                size = 20.dp,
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
    val borderColor by animateColorAsState(
        when {
            selected && danger -> DostBrand.Danger
            selected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = tween(200), label = "select-border",
    )
    val container by animateColorAsState(
        when {
            selected && danger -> MaterialTheme.colorScheme.errorContainer
            selected -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = tween(200), label = "select-container",
    )
    val (interaction, press) = rememberPressScale()
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(container)
            .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(20.dp))
            .then(press)
            .clickable(interactionSource = interaction, indication = null, role = Role.RadioButton) { onClick() }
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
                val checkColor = if (danger) DostBrand.Danger else MaterialTheme.colorScheme.primary
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Lucide(LucideIcon.Check, checkColor, size = 16.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.ui_selected),
                        style = MaterialTheme.typography.labelMedium,
                        color = checkColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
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
                Box(
                    Modifier
                        .padding(top = 8.dp, end = 10.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant),
                )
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
    val backDesc = stringResource(R.string.ui_back)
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
                    .semantics { contentDescription = backDesc },
                contentAlignment = Alignment.Center,
            ) {
                Lucide(
                    LucideIcon.ChevronLeft,
                    MaterialTheme.colorScheme.onSurface,
                    size = 24.dp,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * MCP address for the prompt: the real mcpUrl only. The configured node
 * name ("dost") is not a resolvable host — the live address is
 * dost-N.<tailnet>.ts.net — so never build a link from it into a link.
 */
internal fun mcpAddress(state: DostUiState): String {
    val url = state.mcpUrl.trim()
    val host = url.removePrefix("https://").removePrefix("http://").substringBefore("/")
    return if (host.contains('.')) url else ""
}

/** Pairing-link URL: MCP address origin + /pair?t=<one-time token>. */
internal fun pairingLink(state: DostUiState): String {
    val mcp = mcpAddress(state)
    if (mcp.isBlank() || state.pairingToken.isBlank()) return ""
    return mcp.removeSuffix("/mcp") + "/pair?t=" + state.pairingToken
}

/**
 * One-tap connection prompt for the user's agent. Only how to connect:
 * the pairing link carries a one-time token, opening it pops an approval
 * card on the phone, and the response hands back the bearer token for
 * the MCP address. Tool names and guard rules stay out — they ship in
 * the MCP tools/list descriptions.
 */
@Composable
internal fun connectionPrompt(state: DostUiState): String =
    stringResource(R.string.ui_connection_prompt, pairingLink(state))

/** Copies [connectionPrompt]; label flips to 已复制 as the only feedback. */
@Composable
fun CopyConnectionPromptButton(state: DostUiState, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val prompt = connectionPrompt(state)
    var copied by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(copied) {
        if (copied) { kotlinx.coroutines.delay(2000); copied = false }
    }
    val (interaction, press) = rememberPressScale()
    OutlinedButton(
        onClick = {
            clipboard.setText(AnnotatedString(prompt))
            copied = true
        },
        enabled = pairingLink(state).isNotBlank(),
        interactionSource = interaction,
        modifier = modifier.then(press).fillMaxWidth().heightIn(min = DostButtonHeight),
        shape = DostButtonShape,
    ) {
        Lucide(
            if (copied) LucideIcon.Check else LucideIcon.Copy,
            MaterialTheme.colorScheme.primary,
            size = 18.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(if (copied) stringResource(R.string.ui_copied) else stringResource(R.string.ui_copy_prompt))
    }
}
