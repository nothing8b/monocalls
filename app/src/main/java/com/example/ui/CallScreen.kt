package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AudioHardwareDiagnostics
import com.example.data.AudioModeOption
import com.example.data.AudioRoute
import com.example.data.AutoTriggerMode
import com.example.data.CallPhase
import com.example.data.CallUiState
import com.example.data.LastCallOutcome
import com.example.ui.components.CarrierWaveIndicator
import com.example.ui.components.MonochromeSegmentedToggle
import com.example.ui.components.SegmentOption
import com.example.ui.theme.MonoCallTheme

@Composable
fun CallScreen(
    uiState: CallUiState,
    onSelectAudioMode: (AudioModeOption) -> Unit,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onCallButtonClick: () -> Unit,
    onToggleTheme: () -> Unit,
    onAddQuickTile: (() -> Unit)? = null,
    onOpenAccessibilitySettings: () -> Unit = {},
    onToggleAutoDetection: () -> Unit = {},
    onSelectTriggerMode: (AutoTriggerMode) -> Unit = {},
    onSelectAutoStopDelay: (Int) -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current

    val audioModeOptions = listOf(
        SegmentOption(
            value = AudioModeOption.STANDARD,
            label = stringResource(R.string.mode_standard),
            icon = Icons.Outlined.CheckCircle,
            contentDescription = stringResource(R.string.cd_mode_standard),
            testTag = "mode_standard_toggle",
        ),
        SegmentOption(
            value = AudioModeOption.COMMUNICATION,
            label = stringResource(R.string.mode_comm),
            icon = Icons.Outlined.PhoneInTalk,
            contentDescription = stringResource(R.string.cd_mode_comm),
            testTag = "mode_comm_toggle",
        ),
    )

    val audioRouteOptions = listOf(
        SegmentOption(
            value = AudioRoute.EARPIECE,
            label = stringResource(R.string.route_earpiece),
            icon = Icons.Outlined.Headphones,
            contentDescription = stringResource(R.string.cd_route_earpiece),
            testTag = "route_earpiece_toggle",
        ),
        SegmentOption(
            value = AudioRoute.SPEAKER,
            label = stringResource(R.string.route_speaker),
            icon = Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = stringResource(R.string.cd_route_speaker),
            testTag = "route_speaker_toggle",
        ),
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val minViewportHeight = maxHeight
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minViewportHeight)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top cluster: status header + CALL MODE toggle
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TopStatusHeader(
                        isCallActive = uiState.isCallActive,
                        onToggleTheme = onToggleTheme,
                        onAddQuickTile = onAddQuickTile,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    SectionHeaderRow(
                        label = stringResource(R.string.mode_label),
                        value = if (uiState.audioMode == AudioModeOption.COMMUNICATION) {
                            stringResource(R.string.mode_comm_full)
                        } else {
                            stringResource(R.string.mode_standard_full)
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    MonochromeSegmentedToggle(
                        options = audioModeOptions,
                        selectedValue = uiState.audioMode,
                        onSelect = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectAudioMode(it)
                        },
                    )
                }

                // Center Stage: Status, Timer, Carrier Wave, Real Hardware Diagnostics
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CallStatusIndicator(
                        isCallActive = uiState.isCallActive,
                        isAutoKeyboardActive = uiState.isAutoKeyboardActive,
                        isAutoMicActive = uiState.isAutoMicActive,
                        isMicHoldActive = uiState.isMicHoldActive,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = uiState.formattedTimer,
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 62.sp),
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("call_timer_text"),
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CarrierWaveIndicator(
                        isActive = uiState.isCallActive,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = stringResource(R.string.spec_no_mic),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    HardwareDiagnosticsPanel(
                        diagnostics = uiState.diagnostics,
                        telecomStatus = uiState.telecomStatusLabel,
                        isSilentStreamActive = uiState.isSilentStreamActive,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    AutoKeyboardPanel(
                        triggerMode = uiState.triggerMode,
                        isEnabled = uiState.isAutoKeyboardEnabled,
                        isDetectionEnabled = uiState.isAutoDetectionEnabled,
                        isServiceConnected = uiState.isAutoServiceConnected,
                        isMicWatcherRunning = uiState.isMicWatcherRunning,
                        isMicCallSkipped = uiState.isMicCallSkipped,
                        isKeyboardDetected = uiState.isKeyboardDetected,
                        isExternalMicRecording = uiState.isExternalMicRecording,
                        isMicHoldActive = uiState.isMicHoldActive,
                        observedWindowCount = uiState.observedWindowCount,
                        isStandardMode = uiState.audioMode == AudioModeOption.STANDARD,
                        delaySeconds = uiState.autoStopDelaySeconds,
                        onOpenSettings = onOpenAccessibilitySettings,
                        onSelectTriggerMode = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectTriggerMode(it)
                        },
                        onToggleDetection = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleAutoDetection()
                        },
                        onSelectDelay = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectAutoStopDelay(it)
                        },
                    )

                    AnimatedVisibility(
                        visible = !uiState.isCallActive && uiState.lastOutcome != null,
                        enter = fadeIn() + slideInVertically { it / 3 },
                        exit = fadeOut() + slideOutVertically { it / 3 },
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(12.dp))
                            uiState.lastOutcome?.let { outcome ->
                                OutcomeBadge(outcome = outcome)
                            }
                        }
                    }
                }

                // Bottom Controls: Audio Route & Large Override Button
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SectionHeaderRow(
                        label = stringResource(R.string.route_label),
                        value = if (uiState.audioRoute == AudioRoute.SPEAKER) {
                            stringResource(R.string.route_speaker)
                        } else {
                            stringResource(R.string.route_earpiece)
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    MonochromeSegmentedToggle(
                        options = audioRouteOptions,
                        selectedValue = uiState.audioRoute,
                        onSelect = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectAudioRoute(it)
                        },
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    PrimaryCallButton(
                        isCallActive = uiState.isCallActive,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCallButtonClick()
                        },
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun HardwareDiagnosticsPanel(
    diagnostics: AudioHardwareDiagnostics,
    telecomStatus: String,
    isSilentStreamActive: Boolean,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("hardware_diagnostics_panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (diagnostics.headsetDetected) {
            Text(
                text = "● ${stringResource(R.string.diag_jack_warning)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        DiagnosticRow(stringResource(R.string.diag_mode), diagnostics.modeLabel)
        DiagnosticRow(stringResource(R.string.diag_comm_device), diagnostics.commDeviceLabel)
        DiagnosticRow(stringResource(R.string.diag_telecom), telecomStatus)
        DiagnosticRow(
            stringResource(R.string.diag_silent_tx),
            if (isSilentStreamActive) "RUNNING" else "OFF",
        )
        DiagnosticRow(stringResource(R.string.diag_inputs), diagnostics.inputDevicesLabel)
    }
}

@Composable
private fun DiagnosticRow(
    key: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = key,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
private fun TopStatusHeader(
    isCallActive: Boolean,
    onToggleTheme: () -> Unit,
    onAddQuickTile: (() -> Unit)?,
) {
    val themeCd = stringResource(R.string.cd_toggle_theme)
    val addTileCd = stringResource(R.string.cd_add_tile)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCallActive) {
                            MaterialTheme.colorScheme.onBackground
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.offline_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onAddQuickTile != null) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .testTag("add_quick_tile_button")
                        .semantics { contentDescription = addTileCd }
                        .clickable(role = Role.Button, onClick = onAddQuickTile)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.DashboardCustomize,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_add_tile),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                        )
                    }
                }
            }

            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier.testTag("toggle_theme_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Contrast,
                    contentDescription = themeCd,
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AutoKeyboardPanel(
    triggerMode: AutoTriggerMode,
    isEnabled: Boolean,
    isDetectionEnabled: Boolean,
    isServiceConnected: Boolean,
    isMicWatcherRunning: Boolean,
    isMicCallSkipped: Boolean,
    isKeyboardDetected: Boolean,
    isExternalMicRecording: Boolean,
    isMicHoldActive: Boolean,
    observedWindowCount: Int,
    isStandardMode: Boolean,
    delaySeconds: Int,
    onOpenSettings: () -> Unit,
    onSelectTriggerMode: (AutoTriggerMode) -> Unit,
    onToggleDetection: () -> Unit,
    onSelectDelay: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val openCd = stringResource(R.string.cd_open_a11y_settings)
    val toggleCd = stringResource(R.string.cd_toggle_auto_kb)
    val isMicMode = triggerMode == AutoTriggerMode.MIC_ONLY
    val canPauseResume = isMicMode || isEnabled
    val isArmedAndActive = canPauseResume && isDetectionEnabled
    val isIndicatorLit = if (isMicMode) {
        isDetectionEnabled && isMicWatcherRunning
    } else {
        isArmedAndActive && isServiceConnected
    }

    val statusLabel = stringResource(
        when {
            !isMicMode && !isEnabled -> R.string.auto_kb_disabled
            !isDetectionEnabled -> R.string.auto_kb_paused
            else -> R.string.auto_kb_enabled
        },
    )

    val diagText = if (isMicMode) {
        when {
            !isDetectionEnabled -> "${stringResource(R.string.auto_kb_diag_mic_stopped)} · ${stringResource(R.string.auto_kb_diag_paused)}"
            !isMicWatcherRunning -> stringResource(R.string.auto_kb_diag_mic_stopped)
            isStandardMode -> "${stringResource(R.string.auto_kb_diag_mic_watching)} · ${stringResource(R.string.auto_kb_diag_std)}"
            isMicCallSkipped -> "${stringResource(R.string.auto_kb_diag_mic_watching)} · ${stringResource(R.string.auto_kb_diag_mic_call_skip)}"
            isExternalMicRecording -> "${stringResource(R.string.auto_kb_diag_mic_watching)} · ${stringResource(R.string.auto_kb_diag_mic_active)}"
            else -> "${stringResource(R.string.auto_kb_diag_mic_watching)} · ${stringResource(R.string.auto_kb_diag_mic_idle)}"
        }
    } else {
        when {
            !isEnabled -> null
            !isServiceConnected -> stringResource(R.string.auto_kb_diag_waiting)
            !isDetectionEnabled -> "${stringResource(R.string.auto_kb_diag_bound)} · ${stringResource(R.string.auto_kb_diag_paused)}"
            isStandardMode -> "${stringResource(R.string.auto_kb_diag_bound)} · ${stringResource(R.string.auto_kb_diag_std)}"
            isMicHoldActive -> "${stringResource(R.string.auto_kb_diag_bound)} · ${stringResource(R.string.auto_kb_diag_mic_hold)} · WIN $observedWindowCount"
            else -> {
                val kbState = stringResource(
                    if (isKeyboardDetected) R.string.auto_kb_diag_open else R.string.auto_kb_diag_closed,
                )
                val micSuffix = if (isExternalMicRecording) " · ${stringResource(R.string.auto_kb_diag_mic_tag)}" else ""
                "${stringResource(R.string.auto_kb_diag_bound)} · $kbState$micSuffix · WIN $observedWindowCount"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("auto_keyboard_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (isIndicatorLit) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                        ),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${stringResource(R.string.auto_kb_label)} · $statusLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isArmedAndActive) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (canPauseResume) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (isDetectionEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        )
                        .border(
                            width = 1.dp,
                            color = if (isDetectionEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(6.dp),
                        )
                        .testTag("auto_kb_toggle_button")
                        .semantics { contentDescription = toggleCd }
                        .clickable(role = Role.Switch, onClick = onToggleDetection)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isDetectionEnabled) {
                                R.string.auto_kb_action_pause
                            } else {
                                R.string.auto_kb_action_resume
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isDetectionEnabled) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                        maxLines = 1,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(6.dp),
                        )
                        .testTag("auto_kb_settings_button")
                        .semantics { contentDescription = openCd }
                        .clickable(role = Role.Button, onClick = onOpenSettings)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.auto_kb_action_enable),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
                }
            }
        }

        // Compact 2-option mode switch: KEYBOARD | MIC ONLY
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                Triple(AutoTriggerMode.KEYBOARD, R.string.auto_mode_keyboard, R.string.cd_trigger_keyboard),
                Triple(AutoTriggerMode.MIC_ONLY, R.string.auto_mode_mic, R.string.cd_trigger_mic),
            ).forEach { (mode, labelRes, cdRes) ->
                val selected = mode == triggerMode
                val cd = stringResource(cdRes)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        )
                        .border(
                            width = 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(6.dp),
                        )
                        .testTag("trigger_mode_${mode.name.lowercase()}")
                        .semantics { contentDescription = cd }
                        .clickable(role = Role.RadioButton, onClick = { onSelectTriggerMode(mode) })
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }

        if (diagText != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = diagText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("auto_kb_diag_text"),
                )
                if (!isMicMode) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                            .testTag("auto_kb_settings_button")
                            .semantics { contentDescription = openCd }
                            .clickable(role = Role.Button, onClick = onOpenSettings)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.auto_kb_action_manage),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.auto_kb_delay_label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 3).forEach { seconds ->
                    val selected = seconds == delaySeconds
                    val delayCd = stringResource(R.string.cd_delay_option, seconds)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            )
                            .border(
                                width = 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(6.dp),
                            )
                            .testTag("delay_chip_${seconds}s")
                            .semantics { contentDescription = delayCd }
                            .clickable(role = Role.RadioButton, onClick = { onSelectDelay(seconds) })
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${seconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallStatusIndicator(
    isCallActive: Boolean,
    isAutoKeyboardActive: Boolean,
    isAutoMicActive: Boolean,
    isMicHoldActive: Boolean,
) {
    val pulseTransition = rememberInfiniteTransition(label = "active_dot_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "active_dot_alpha",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (isCallActive) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onBackground),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = stringResource(
                when {
                    isCallActive && isAutoMicActive -> R.string.status_auto_mic_active
                    isCallActive && isAutoKeyboardActive && isMicHoldActive -> R.string.status_auto_mic_hold
                    isCallActive && isAutoKeyboardActive -> R.string.status_auto_active
                    isCallActive -> R.string.status_active
                    else -> R.string.status_standby
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (isCallActive) {
                MaterialTheme.colorScheme.onBackground
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.testTag("call_status_label"),
        )
    }
}

@Composable
private fun OutcomeBadge(outcome: LastCallOutcome) {
    val text = when (outcome) {
        is LastCallOutcome.Ended -> stringResource(
            R.string.last_outcome_ended,
            outcome.durationFormatted,
        )
        is LastCallOutcome.Error -> outcome.message
    }

    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 14.dp, vertical = 9.dp)
            .testTag("last_outcome_badge"),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PrimaryCallButton(
    isCallActive: Boolean,
    onClick: () -> Unit,
) {
    val buttonShape = RoundedCornerShape(18.dp)
    val startCd = stringResource(R.string.cd_start_call)
    val endCd = stringResource(R.string.cd_end_call)

    val pulseTransition = rememberInfiniteTransition(label = "call_btn_ring")
    val ringAlpha by pulseTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "call_btn_ring_alpha",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isCallActive) 1.5.dp else 0.dp,
                color = if (isCallActive) {
                    MaterialTheme.colorScheme.primary.copy(alpha = ringAlpha)
                } else {
                    MaterialTheme.colorScheme.background
                },
                shape = RoundedCornerShape(22.dp),
            )
            .padding(if (isCallActive) 4.dp else 0.dp),
    ) {
        Button(
            onClick = onClick,
            shape = buttonShape,
            colors = if (isCallActive) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            },
            border = if (isCallActive) {
                ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                    width = 1.5.dp,
                    brush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            } else {
                null
            },
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .testTag("call_action_button")
                .semantics {
                    contentDescription = if (isCallActive) endCd else startCd
                },
        ) {
            AnimatedContent(
                targetState = isCallActive,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(150)) },
                label = "call_button_content",
            ) { active ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.CallEnd else Icons.Rounded.Call,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(
                            if (active) R.string.action_end_call else R.string.action_start_call,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CallScreenDiagnosticsPreview() {
    MonoCallTheme(darkTheme = true) {
        CallScreen(
            uiState = CallUiState(
                phase = CallPhase.ACTIVE,
                audioMode = AudioModeOption.COMMUNICATION,
                audioRoute = AudioRoute.SPEAKER,
                elapsedSeconds = 42L,
                isSilentStreamActive = true,
                telecomStatusLabel = "ACTIVE",
                diagnostics = AudioHardwareDiagnostics(
                    modeLabel = "IN_COMM",
                    commDeviceLabel = "SPEAKER",
                    inputDevicesLabel = "WIRED_HEADSET, BUILTIN_MIC",
                    headsetDetected = true,
                ),
            ),
            onSelectAudioMode = {},
            onSelectAudioRoute = {},
            onCallButtonClick = {},
            onToggleTheme = {},
        )
    }
}
