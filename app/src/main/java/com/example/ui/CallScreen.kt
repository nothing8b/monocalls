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
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.data.AudioRoute
import com.example.data.CallPhase
import com.example.data.CallUiState
import com.example.data.LastCallOutcome
import com.example.data.RecordedCall
import com.example.data.RetentionPolicy
import com.example.ui.components.MonochromeSegmentedToggle
import com.example.ui.components.RecordingsBottomSheet
import com.example.ui.components.SegmentOption
import com.example.ui.components.WaveformVisualizer
import com.example.ui.theme.MonoCallTheme

@Composable
fun CallScreen(
    uiState: CallUiState,
    onSelectRetentionPolicy: (RetentionPolicy) -> Unit,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onCallButtonClick: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onToggleMicRelease: () -> Unit = {},
    onOpenAppSettings: () -> Unit,
    onToggleArchive: (Boolean) -> Unit,
    onToggleTheme: () -> Unit,
    onTogglePlayback: (RecordedCall) -> Unit,
    onDeleteRecording: (RecordedCall) -> Unit,
    onDeleteAllRecordings: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current

    val retentionOptions = listOf(
        SegmentOption(
            value = RetentionPolicy.KEEP,
            label = stringResource(R.string.retention_keep),
            icon = if (uiState.retentionPolicy == RetentionPolicy.KEEP) {
                Icons.Rounded.Bookmark
            } else {
                Icons.Outlined.BookmarkBorder
            },
            contentDescription = stringResource(R.string.cd_retention_keep),
            testTag = "retention_keep_toggle",
        ),
        SegmentOption(
            value = RetentionPolicy.AUTO_DELETE,
            label = stringResource(R.string.retention_auto_delete),
            icon = if (uiState.retentionPolicy == RetentionPolicy.AUTO_DELETE) {
                Icons.Rounded.Delete
            } else {
                Icons.Outlined.DeleteOutline
            },
            contentDescription = stringResource(R.string.cd_retention_delete),
            testTag = "retention_delete_toggle",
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
                // Top cluster: status bar + retention toggle
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TopStatusHeader(
                        isCallActive = uiState.isCallActive,
                        savedCount = uiState.savedRecordings.size,
                        onOpenArchive = { onToggleArchive(true) },
                        onToggleTheme = onToggleTheme,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    SectionHeaderRow(
                        label = stringResource(R.string.retention_label),
                        value = if (uiState.retentionPolicy == RetentionPolicy.KEEP) {
                            stringResource(R.string.retention_keep_full)
                        } else {
                            stringResource(R.string.retention_auto_delete_full)
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    MonochromeSegmentedToggle(
                        options = retentionOptions,
                        selectedValue = uiState.retentionPolicy,
                        onSelect = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectRetentionPolicy(it)
                        },
                    )
                }

                // 3. Center Stage: Status, Timer, Waveform, Spec, Outcome/Permission
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CallStatusIndicator(
                        isCallActive = uiState.isCallActive,
                        isMicYielded = uiState.isMicYielded,
                        hasMicPermission = uiState.hasMicPermission,
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = uiState.formattedTimer,
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 68.sp),
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("call_timer_text"),
                    )

                    Spacer(modifier = Modifier.height(28.dp))

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    WaveformVisualizer(
                        samples = uiState.waveformSamples,
                        isActive = uiState.isCallActive && !uiState.isMicYielded,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = if (uiState.isCallActive) {
                            "${uiState.activeFormat.label} · ${stringResource(R.string.mode_badge_comm)}"
                        } else {
                            uiState.activeFormat.label
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // One-tap manual release/resume control (for floating overlays like Wispr Flow)
                    AnimatedVisibility(
                        visible = uiState.isCallActive,
                        enter = fadeIn() + slideInVertically { it / 3 },
                        exit = fadeOut(),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            MicReleaseChip(
                                isReleased = uiState.isMicYielded,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleMicRelease()
                                },
                            )
                            if (uiState.isMicYielded) {
                                Spacer(modifier = Modifier.height(10.dp))
                                YieldedStatusBanner()
                            }
                        }
                    }

                    // Permission notice (inline, minimal, only when mic permission missing)
                    AnimatedVisibility(
                        visible = !uiState.hasMicPermission && !uiState.isCallActive,
                        enter = fadeIn() + slideInVertically { it / 3 },
                        exit = fadeOut(),
                    ) {
                        PermissionBanner(
                            permanentlyDenied = uiState.permissionPermanentlyDenied,
                            onGrantClick = onRequestMicPermission,
                            onSettingsClick = onOpenAppSettings,
                        )
                    }

                    // Last call outcome chip (saved / deleted / error)
                    AnimatedVisibility(
                        visible = uiState.hasMicPermission && !uiState.isCallActive && uiState.lastOutcome != null,
                        enter = fadeIn() + slideInVertically { it / 3 },
                        exit = fadeOut() + slideOutVertically { it / 3 },
                    ) {
                        uiState.lastOutcome?.let { outcome ->
                            OutcomeBadge(outcome = outcome)
                        }
                    }
                }

                // 4. Bottom Controls: Audio Route & Large Call Button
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

    if (uiState.isArchiveVisible) {
        RecordingsBottomSheet(
            recordings = uiState.savedRecordings,
            totalBytes = uiState.totalSavedBytes,
            playingRecordingId = uiState.playingRecordingId,
            isCallActive = uiState.isCallActive,
            onDismiss = { onToggleArchive(false) },
            onTogglePlay = onTogglePlayback,
            onDelete = onDeleteRecording,
            onDeleteAll = onDeleteAllRecordings,
        )
    }
}

@Composable
private fun TopStatusHeader(
    isCallActive: Boolean,
    savedCount: Int,
    onOpenArchive: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    val archiveCd = stringResource(R.string.cd_open_archive)
    val themeCd = stringResource(R.string.cd_toggle_theme)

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
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .border(
                        width = 1.dp,
                        color = if (savedCount > 0) {
                            MaterialTheme.colorScheme.outline
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = RoundedCornerShape(8.dp),
                    )
                    .testTag("open_archive_button")
                    .semantics { contentDescription = archiveCd }
                    .clickable(role = Role.Button, onClick = onOpenArchive)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.recordings_button_count, savedCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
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
private fun CallStatusIndicator(
    isCallActive: Boolean,
    isMicYielded: Boolean,
    hasMicPermission: Boolean,
) {
    val pulseTransition = rememberInfiniteTransition(label = "rec_dot_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "rec_dot_alpha",
    )

    val label = when {
        isCallActive && isMicYielded -> stringResource(R.string.status_mic_yielded)
        isCallActive -> stringResource(R.string.status_active)
        !hasMicPermission -> stringResource(R.string.status_permission_needed)
        else -> stringResource(R.string.status_standby)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (isCallActive) {
            if (isMicYielded) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .border(1.5.dp, MaterialTheme.colorScheme.onBackground, CircleShape),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onBackground),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = label,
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
private fun MicReleaseChip(
    isReleased: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val cdText = stringResource(R.string.cd_toggle_mic_release)
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(
                if (isReleased) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
            )
            .border(
                width = 1.dp,
                color = if (isReleased) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                shape = shape,
            )
            .testTag("toggle_mic_release_button")
            .semantics { contentDescription = cdText }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val contentColor = if (isReleased) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onBackground
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = if (isReleased) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (isReleased) R.string.action_resume_mic else R.string.action_release_mic,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun YieldedStatusBanner() {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(horizontal = 14.dp, vertical = 9.dp)
            .testTag("mic_yielded_banner"),
    ) {
        Text(
            text = stringResource(R.string.yield_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OutcomeBadge(outcome: LastCallOutcome) {
    val text = when (outcome) {
        is LastCallOutcome.Saved -> stringResource(
            R.string.last_outcome_saved,
            outcome.durationFormatted,
            outcome.sizeFormatted,
        )
        is LastCallOutcome.Deleted -> stringResource(
            R.string.last_outcome_deleted,
            outcome.durationFormatted,
        )
        is LastCallOutcome.Error -> outcome.message
    }

    val isSaved = outcome is LastCallOutcome.Saved
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                if (isSaved) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
            )
            .border(
                width = 1.dp,
                color = if (isSaved) {
                    MaterialTheme.colorScheme.outline
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = shape,
            )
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
private fun PermissionBanner(
    permanentlyDenied: Boolean,
    onGrantClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.MicOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (permanentlyDenied) {
                    R.string.permission_denied_permanently
                } else {
                    R.string.permission_rationale
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedButton(
            onClick = if (permanentlyDenied) onSettingsClick else onGrantClick,
            shape = RoundedCornerShape(10.dp),
            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                brush = SolidColor(MaterialTheme.colorScheme.primary),
            ),
            modifier = Modifier.testTag("grant_permission_button"),
        ) {
            if (permanentlyDenied) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = stringResource(
                    if (permanentlyDenied) {
                        R.string.permission_settings_button
                    } else {
                        R.string.permission_grant_button
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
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
private fun CallScreenIdlePreview() {
    MonoCallTheme(darkTheme = true) {
        CallScreen(
            uiState = CallUiState(
                phase = CallPhase.IDLE,
                retentionPolicy = RetentionPolicy.AUTO_DELETE,
                audioRoute = AudioRoute.EARPIECE,
                hasMicPermission = true,
                lastOutcome = LastCallOutcome.Deleted("00:12"),
            ),
            onSelectRetentionPolicy = {},
            onSelectAudioRoute = {},
            onCallButtonClick = {},
            onRequestMicPermission = {},
            onOpenAppSettings = {},
            onToggleArchive = {},
            onToggleTheme = {},
            onTogglePlayback = {},
            onDeleteRecording = {},
            onDeleteAllRecordings = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun CallScreenActiveLightPreview() {
    MonoCallTheme(darkTheme = false) {
        CallScreen(
            uiState = CallUiState(
                phase = CallPhase.ACTIVE,
                retentionPolicy = RetentionPolicy.KEEP,
                audioRoute = AudioRoute.SPEAKER,
                elapsedSeconds = 83L,
                waveformSamples = List(28) { idx -> ((idx * 17) % 10) / 10f },
                hasMicPermission = true,
            ),
            onSelectRetentionPolicy = {},
            onSelectAudioRoute = {},
            onCallButtonClick = {},
            onRequestMicPermission = {},
            onOpenAppSettings = {},
            onToggleArchive = {},
            onToggleTheme = {},
            onTogglePlayback = {},
            onDeleteRecording = {},
            onDeleteAllRecordings = {},
        )
    }
}
