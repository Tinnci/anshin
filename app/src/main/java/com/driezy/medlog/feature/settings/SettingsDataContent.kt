package com.driezy.medlog.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.driezy.medlog.BuildConfig
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.data.repository.UpdateChannel
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun SettingsDataContent(
    backupInProgress: Boolean,
    onBackupClick: (String) -> Unit,
    onRestoreClick: () -> Unit,
    onReplayWelcome: () -> Unit,
    onReplayGuidedTour: () -> Unit = {},
    updateState: AppUpdateState = AppUpdateState.Idle,
    autoCheckUpdates: Boolean = true,
    updateChannel: UpdateChannel = UpdateChannel.STABLE,
    showUpdateDialog: Boolean = false,
    onCheckForUpdates: () -> Unit = {},
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onSelectUpdateChannel: (UpdateChannel) -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
) {
    // Note: AppUpdateDialog is hosted globally in MedLogApp so automatic and manual checks share one dialog.
    @Suppress("UNUSED_EXPRESSION")
    showUpdateDialog
    @Suppress("UNUSED_EXPRESSION")
    onDismissUpdateDialog

    SettingsCard(
        title = stringResource(R.string.settings_group_data_about),
        subtitle = stringResource(R.string.settings_group_data_about_desc),
        icon = MedLogIcons.CloudUpload,
    ) {
        SettingsSectionDivider(
            title = stringResource(R.string.settings_backup_restore),
            icon = MedLogIcons.CloudUpload,
            modifier = Modifier.padding(top = 0.dp),
        )
        DataSafetyPanel()
        DataActionRow(
            title = stringResource(R.string.settings_backup_title),
            subtitle = stringResource(R.string.settings_backup_subtitle),
            icon = MedLogIcons.Upload,
            actionLabel = stringResource(R.string.settings_data_backup_action),
            enabled = !backupInProgress,
            loading = backupInProgress,
            onClick = {
                val ts = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)
                    .format(LocalDateTime.now())
                onBackupClick("anshin_backup_$ts.db")
            },
        )
        Spacer(Modifier.height(MedLogSpacing.Small))
        DataActionRow(
            title = stringResource(R.string.settings_restore_title),
            subtitle = stringResource(R.string.settings_data_restore_warning_body),
            icon = MedLogIcons.Warning,
            actionLabel = stringResource(R.string.settings_data_restore_action),
            enabled = !backupInProgress,
            destructive = true,
            loading = backupInProgress,
            onClick = {
                onRestoreClick()
            },
        )
        SettingsSectionDivider(
            title = stringResource(R.string.settings_about),
            icon = MedLogIcons.Info,
        )
        ListItem(
            content = { Text("Anshin") },
            supportingContent = {
                val buildMeta = listOfNotNull(
                    BuildConfig.GIT_REV_COUNT.takeIf { it.isNotBlank() }?.let { "r$it" },
                    BuildConfig.GIT_SHA.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                val displayVersion = if (buildMeta.isNotEmpty()) {
                    "${BuildConfig.VERSION_NAME} ($buildMeta)"
                } else {
                    BuildConfig.VERSION_NAME
                }
                Text(stringResource(R.string.settings_version, displayVersion, BuildConfig.VERSION_CODE))
            },
            leadingContent = {
                MedLogIcon(
                    MedLogIcons.Medication,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        ListItem(
            content = { Text(stringResource(R.string.settings_check_update_title)) },
            supportingContent = {
                when (updateState) {
                    is AppUpdateState.Checking -> Text(stringResource(R.string.settings_check_update_checking))
                    is AppUpdateState.UpToDate -> Text(
                        stringResource(R.string.settings_check_update_up_to_date, updateState.version),
                    )
                    is AppUpdateState.UpdateAvailable -> Text(
                        stringResource(R.string.settings_check_update_available, updateState.updateInfo.latestVersion),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    is AppUpdateState.Error -> Text(
                        stringResource(R.string.settings_check_update_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                    AppUpdateState.Idle -> Text(stringResource(R.string.settings_check_update_subtitle_idle))
                }
            },
            leadingContent = {
                MedLogIcon(
                    MedLogIcons.Refresh,
                    contentDescription = null,
                    tint = if (updateState is AppUpdateState.UpdateAvailable) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            trailingContent = {
                when (updateState) {
                    is AppUpdateState.Checking -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    is AppUpdateState.UpdateAvailable -> {
                        FilledTonalButton(
                            onClick = onOpenUpdateDialog,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(stringResource(R.string.update_badge_new))
                        }
                    }
                    is AppUpdateState.UpToDate -> {
                        MedLogIcon(
                            MedLogIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    else -> {
                        MedLogIcon(
                            MedLogIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            modifier = Modifier.clickable(
                enabled = updateState !is AppUpdateState.Checking,
                onClick = {
                    if (updateState is AppUpdateState.UpdateAvailable) {
                        onOpenUpdateDialog()
                    } else {
                        onCheckForUpdates()
                    }
                },
            ),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        ListItem(
            content = { Text(stringResource(R.string.settings_whats_new_title)) },
            supportingContent = { Text(stringResource(R.string.settings_whats_new_subtitle)) },
            leadingContent = {
                MedLogIcon(
                    MedLogIcons.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = {
                MedLogIcon(
                    MedLogIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.clickable(onClick = onOpenWhatsNew),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        ListItem(
            content = { Text(stringResource(R.string.settings_auto_check_updates_title)) },
            supportingContent = { Text(stringResource(R.string.settings_auto_check_updates_desc)) },
            trailingContent = {
                Switch(
                    checked = autoCheckUpdates,
                    onCheckedChange = onToggleAutoCheckUpdates,
                )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        UpdateChannelSettingRow(
            updateChannel = updateChannel,
            onSelectUpdateChannel = onSelectUpdateChannel,
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        ListItem(
            content = { Text(stringResource(R.string.settings_replay_tour_title)) },
            supportingContent = { Text(stringResource(R.string.settings_replay_tour_subtitle)) },
            leadingContent = {
                MedLogIcon(
                    MedLogIcons.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            modifier = Modifier.clickable(onClick = onReplayGuidedTour),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = MedLogSpacing.Large))
        ListItem(
            content = { Text(stringResource(R.string.settings_replay_title)) },
            supportingContent = { Text(stringResource(R.string.settings_replay_subtitle)) },
            leadingContent = {
                MedLogIcon(
                    MedLogIcons.Replay,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.clickable(onClick = onReplayWelcome),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun UpdateChannelSettingRow(updateChannel: UpdateChannel, onSelectUpdateChannel: (UpdateChannel) -> Unit) {
    ListItem(
        content = { Text(stringResource(R.string.settings_update_channel_title)) },
        supportingContent = {
            Text(
                stringResource(
                    if (updateChannel == UpdateChannel.DEV) {
                        R.string.settings_update_channel_dev_desc
                    } else {
                        R.string.settings_update_channel_stable_desc
                    },
                ),
            )
        },
        trailingContent = {
            SingleChoiceSegmentedButtonRow {
                val channels = UpdateChannel.entries
                channels.forEachIndexed { index, channel ->
                    SegmentedButton(
                        selected = updateChannel == channel,
                        onClick = { onSelectUpdateChannel(channel) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = channels.size),
                    ) {
                        Text(
                            stringResource(
                                if (channel == UpdateChannel.DEV) {
                                    R.string.settings_update_channel_dev
                                } else {
                                    R.string.settings_update_channel_stable
                                },
                            ),
                        )
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
