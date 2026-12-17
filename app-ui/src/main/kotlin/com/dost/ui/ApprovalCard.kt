package com.dost.ui

import androidx.compose.ui.res.stringResource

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
import androidx.compose.foundation.layout.size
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
 * blue -> dark red, calm, never flashing.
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
    val barColor = lerp(warnColor(), DostBrand.Approval, fraction)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        // Sheet grabber: this card rises from the bottom edge.
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .size(width = 36.dp, height = 4.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(
                stringResource(R.string.ui_needs_approval),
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
        Spacer(Modifier.height(16.dp))
        // Source / target on one aligned label grid, then the concrete
        // action as its own block — read in order, no run-on line.
        CardFact(stringResource(R.string.ui_source), sourceScreen)
        CardFact(stringResource(R.string.ui_target_app), targetApp)
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(action, style = MaterialTheme.typography.bodyMedium)
            if (consequence != null) {
                Text(
                    consequence,
                    style = MaterialTheme.typography.bodySmall,
                    color = warnColor(),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val (rejectInteraction, rejectPress) = rememberPressScale()
            OutlinedButton(
                onClick = onReject,
                enabled = enabled,
                interactionSource = rejectInteraction,
                modifier = Modifier.weight(1f).then(rejectPress).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
            ) {
                Text(stringResource(R.string.ui_reject), style = MaterialTheme.typography.labelLarge)
            }
            val (allowInteraction, allowPress) = rememberPressScale()
            Button(
                onClick = onAllow,
                enabled = enabled,
                interactionSource = allowInteraction,
                modifier = Modifier.weight(1f).then(allowPress).heightIn(min = DostButtonHeight),
                shape = DostButtonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DostBrand.Approval,
                    contentColor = Color.White,
                ),
            ) {
                Text(stringResource(R.string.ui_allow_once), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun CardFact(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(80.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** Dual-track preview: sample data only, approving here runs nothing. */
@Composable
fun ApprovalPreviewScreen(onBack: () -> Unit) {
    var remaining by remember { mutableFloatStateOf(1f) }
    var result by remember { mutableStateOf<String?>(null) }
    val timedOutText = stringResource(R.string.ui_timed_out)
    val allowedText = stringResource(R.string.ui_allowed_once)
    val rejectedText = stringResource(R.string.ui_rejected)
    LaunchedEffect(result) {
        if (result == null) {
            remaining = 1f
            while (remaining > 0f) {
                delay(100)
                remaining = (remaining - 0.01f).coerceAtLeast(0f)
            }
            if (result == null) result = timedOutText
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 16.dp)) {
        ScreenHeader(stringResource(R.string.ui_approval_preview), onBack)
        Spacer(Modifier.weight(1f))
        if (result != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(result!!, style = MaterialTheme.typography.bodyLarge)
                    PrimaryButton(stringResource(R.string.ui_watch_again), onClick = { result = null })
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            ApprovalCard(
                purpose = stringResource(R.string.ui_preview_purpose),
                sourceScreen = stringResource(R.string.ui_virtual_display),
                targetApp = stringResource(R.string.ui_preview_app),
                action = stringResource(R.string.ui_preview_action),
                consequence = stringResource(R.string.ui_sent_visible),
                remainingFraction = remaining,
                queueText = stringResource(R.string.ui_preview_queue),
                onAllow = { result = allowedText },
                onReject = { result = rejectedText },
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
