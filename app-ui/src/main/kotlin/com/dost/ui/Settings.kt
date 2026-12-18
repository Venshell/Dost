package com.dost.ui

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    onOpenBallAppearance: () -> Unit = {},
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
        ScreenHeader(stringResource(R.string.ui_settings), onBack)

        SectionTitle(stringResource(R.string.ui_section_permissions))
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_tier),
                value = tierName(state.tier),
                showChevron = true,
                onClick = { tierDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_approval_mode),
                value = approvalName(state.approvalMode),
                titleColor = if (state.approvalMode == "full") DostBrand.Danger
                else MaterialTheme.colorScheme.onSurface,
                showChevron = true,
                onClick = { modeDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_detail_title),
                summary = if (state.approvalDetailLevel == "simple") stringResource(R.string.ui_detail_simple_summary) else stringResource(R.string.ui_detail_detailed_summary),
                value = approvalDetailName(state.approvalDetailLevel),
                showChevron = true,
                onClick = { detailDialog = true },
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_generic_shell),
                checked = state.genericShell,
                onCheckedChange = { want ->
                    if (want) shellDialog = true else callbacks.onGenericShellChange(false)
                },
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_sensitive_apps),
                showChevron = true,
                onClick = onOpenSensitive,
            )
        }

        SectionTitle(stringResource(R.string.ui_section_supervision))
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_ball),
                summary = when {
                    !state.ballEnabled -> stringResource(R.string.ui_off)
                    state.ballAlways -> stringResource(R.string.ui_always_shown)
                    else -> stringResource(R.string.ui_ball_when_working)
                },
                checked = state.ballEnabled,
                onCheckedChange = callbacks.onBallEnabledChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_always),
                checked = state.ballAlways,
                onCheckedChange = callbacks.onBallAlwaysChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_free_move),
                summary = stringResource(R.string.ui_ball_free_move_desc),
                checked = state.ballFreeMove,
                onCheckedChange = callbacks.onBallFreeMoveChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_image),
                summary = stringResource(R.string.ui_ball_image_summary),
                showChevron = true,
                onClick = onOpenBallAppearance,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_gaze),
                checked = state.ballGaze,
                onCheckedChange = callbacks.onBallGazeChange,
                enabled = state.ballEnabled,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_marquee),
                checked = state.showOverlay,
                onCheckedChange = callbacks.onShowOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_compose_overlay),
                checked = state.useComposeOverlay,
                onCheckedChange = callbacks.onUseComposeOverlayChange,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_approval_preview),
                showChevron = true,
                onClick = onOpenApprovalPreview,
            )
        }

        SectionTitle(stringResource(R.string.ui_section_connection))
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_pairing_code),
                value = groupedPairingCode(state.pairingCode),
            )
            if (state.hostname.isNotBlank()) {
                PreferenceDivider()
                PreferenceRow(title = stringResource(R.string.ui_connection_address), summary = state.hostname)
            }
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_notification_listener),
                summary = when (state.notificationState) {
                    2 -> stringResource(R.string.ui_granted_connected)
                    1 -> stringResource(R.string.ui_granted_unconnected)
                    else -> stringResource(R.string.ui_not_granted)
                },
                showChevron = true,
                onClick = callbacks.onOpenNotificationSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_accessibility),
                summary = if (state.accessibilityOn) stringResource(R.string.ui_on) else stringResource(R.string.ui_not_on),
                showChevron = true,
                onClick = callbacks.onOpenAccessibilitySettings,
            )
        }

        SectionTitle(stringResource(R.string.ui_background))
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_battery_whitelist),
                summary = if (state.batteryExempt) stringResource(R.string.ui_on) else stringResource(R.string.ui_not_on),
                showChevron = !state.batteryExempt,
                onClick = if (state.batteryExempt) null else callbacks.onRequestBatteryExemption,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_autostart),
                showChevron = true,
                onClick = callbacks.onOpenBackgroundSettings,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_bg_popup),
                showChevron = true,
                onClick = callbacks.onOpenBackgroundSettings,
            )
        }

        SectionTitle(stringResource(R.string.ui_about))
        PreferenceGroup {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                DostFace(size = 72.dp)
            }
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_version),
                value = state.versionName.ifBlank { "—" },
            )
            if (state.updateVersion.isNotBlank()) {
                PreferenceDivider()
                PreferenceRow(
                    title = stringResource(R.string.ui_update_available),
                    summary = state.updateVersion,
                    showChevron = true,
                    onClick = { callbacks.onOpenUpdate(state.updateUrl) },
                )
            }
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_license),
                summary = "MIT License",
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_credits),
                summary = stringResource(R.string.ui_credits_upstream),
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_rerun_setup),
                showChevron = true,
                onClick = {
                    callbacks.onOnboardingStepChange(0)
                    callbacks.onSetupCompleted(false)
                },
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_open_legacy),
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
        title = { Text(stringResource(R.string.ui_tier)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    1 to stringResource(R.string.ui_tier1_long),
                    2 to stringResource(R.string.ui_tier2_long),
                    3 to stringResource(R.string.ui_tier3_long),
                ).forEach { (tier, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(16.dp))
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
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}

/** Loosening (strict -> loose) needs confirmation; tightening never does. */
@Composable
private fun ApprovalModeDialog(state: DostUiState, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var pendingLoosen by rememberSaveable { mutableStateOf<String?>(null) }
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_approval_mode)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    Triple("ask", stringResource(R.string.ui_mode_strict), stringResource(R.string.ui_mode_strict_desc)),
                    Triple("delegate", stringResource(R.string.ui_mode_balanced), stringResource(R.string.ui_mode_balanced_desc_default)),
                    Triple("full", stringResource(R.string.ui_mode_full), stringResource(R.string.ui_mode_full_desc)),
                ).forEach { (mode, label, desc) ->
                    val isCurrent = state.approvalMode == mode
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(16.dp))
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
                            stringResource(R.string.ui_full_warning) +
                                if (state.tier == 3) stringResource(R.string.ui_full_root_warning) else ""
                        } else {
                            stringResource(R.string.ui_loosen_warning)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pendingLoosen == "full") DostBrand.Danger
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    if (pendingLoosen == "full") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Checkbox) { acknowledged = !acknowledged }
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = acknowledged, onCheckedChange = null)
                            Text(
                                stringResource(R.string.ui_full_ack),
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
                        stringResource(R.string.ui_confirm_loosen),
                        color = if (pendingLoosen == "full") DostBrand.Danger
                        else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}

/** Shell approval-card detail: simple = purpose only, detailed = purpose + statement. */
@Composable
private fun ApprovalDetailDialog(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_detail_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    Triple("simple", stringResource(R.string.ui_detail_simple), stringResource(R.string.ui_detail_simple_desc)),
                    Triple("detailed", stringResource(R.string.ui_detail_detailed), stringResource(R.string.ui_detail_detailed_desc)),
                ).forEach { (level, label, desc) ->
                    val isCurrent = current == level
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(16.dp))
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
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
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
        title = { Text(stringResource(R.string.ui_enable_shell_title)) },
        text = {
            Text(
stringResource(R.string.ui_shell_dialog_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(enabled = countdown == 0, onClick = onConfirm) {
                Text(
                    if (countdown > 0) stringResource(R.string.ui_confirm_countdown, countdown) else stringResource(R.string.ui_confirm_enable),
                    color = DostBrand.Danger,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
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
        ScreenHeader(stringResource(R.string.ui_sensitive_apps), onBack)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.ui_search_apps)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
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
                        if (state.installedApps.isEmpty()) stringResource(R.string.ui_no_apps_read) else stringResource(R.string.ui_no_matching_apps),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    BodyText(
                        if (state.installedApps.isEmpty()) {
                            stringResource(R.string.ui_retry_later)
                        } else {
                            stringResource(R.string.ui_no_match_hint)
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
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(20.dp),
            )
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
            ModeChip(stringResource(R.string.ui_forbidden), selected = mode == "FORBIDDEN", danger = true, modifier = Modifier.weight(1f)) {
                onModeChange("FORBIDDEN")
            }
            ModeChip(stringResource(R.string.ui_always_ask), selected = mode == "ALWAYS_ASK", modifier = Modifier.weight(1f)) {
                onModeChange("ALWAYS_ASK")
            }
            ModeChip(stringResource(R.string.ui_follow_global), selected = mode == "FOLLOW", modifier = Modifier.weight(1f)) {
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
    val container by animateColorAsState(
        when {
            selected && danger -> DostBrand.Danger
            selected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(200), label = "mode-chip",
    )
    val content by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.onPrimary
            danger -> DostBrand.Danger
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200), label = "mode-chip-content",
    )
    val (interaction, press) = rememberPressScale()
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .then(press)
            .clickable(interactionSource = interaction, indication = null, role = Role.RadioButton) { onClick() }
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
