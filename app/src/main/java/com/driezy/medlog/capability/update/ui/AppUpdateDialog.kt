package com.driezy.medlog.capability.update.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.model.AppUpdateDownloadState
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing
import java.util.Locale

@Composable
fun AppUpdateDialog(
    updateInfo: AppUpdateInfo,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onViewRelease: () -> Unit,
    downloadState: AppUpdateDownloadState = AppUpdateDownloadState.Idle,
    onInstall: (String) -> Unit = {},
) {
    val isBusy = downloadState is AppUpdateDownloadState.Downloading ||
        downloadState is AppUpdateDownloadState.Verifying
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MedLogIcon(
                        MedLogIcons.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        },
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.update_dialog_title),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(MedLogSpacing.Tiny))
                Text(
                    text = "v${updateInfo.latestVersion}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
                if (updateInfo.fileSize > 0L || !updateInfo.downloadFileName.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(MedLogSpacing.Hairline))
                    val sizeText = formatFileSize(updateInfo.fileSize)
                    val archText = updateInfo.downloadFileName ?: ""
                    Text(
                        text = if (sizeText.isNotEmpty()) "$archText · $sizeText" else archText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (updateInfo.releaseNotes.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.update_dialog_changelog_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = MedLogSpacing.Small),
                    )
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(MedLogSpacing.Medium),
                        ) {
                            Text(
                                text = updateInfo.releaseNotes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                AppUpdateDownloadStatus(downloadState = downloadState)
            }
        },
        confirmButton = {
            when (downloadState) {
                is AppUpdateDownloadState.Downloading,
                AppUpdateDownloadState.Verifying,
                -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.update_action_download))
                    }
                }
                is AppUpdateDownloadState.ReadyToInstall -> {
                    Button(
                        onClick = { onInstall(downloadState.apkPath) },
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.update_action_install))
                    }
                }
                is AppUpdateDownloadState.Failed -> {
                    Button(
                        onClick = onDownload,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.update_action_retry))
                    }
                }
                AppUpdateDownloadState.Idle -> {
                    Button(
                        onClick = onDownload,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(stringResource(R.string.update_action_download))
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
                TextButton(
                    onClick = onViewRelease,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(stringResource(R.string.update_action_view_github))
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !isBusy,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(stringResource(R.string.update_action_later))
                }
            }
        },
    )
}

@Composable
private fun AppUpdateDownloadStatus(downloadState: AppUpdateDownloadState) {
    when (downloadState) {
        AppUpdateDownloadState.Idle -> Unit
        is AppUpdateDownloadState.Downloading -> {
            Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
            val progress = downloadState.progress
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    strokeCap = StrokeCap.Round,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    strokeCap = StrokeCap.Round,
                )
            }
            Spacer(modifier = Modifier.height(MedLogSpacing.Tiny))
            val label = if (downloadState.totalBytes > 0L) {
                "${stringResource(R.string.update_status_downloading)} " +
                    "${formatFileSize(downloadState.downloadedBytes)} / ${formatFileSize(downloadState.totalBytes)}"
            } else {
                stringResource(R.string.update_status_downloading)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppUpdateDownloadState.Verifying -> {
            Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp),
                strokeCap = StrokeCap.Round,
            )
            Spacer(modifier = Modifier.height(MedLogSpacing.Tiny))
            Text(
                text = stringResource(R.string.update_status_verifying),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        is AppUpdateDownloadState.ReadyToInstall -> {
            Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
            Text(
                text = stringResource(R.string.update_status_ready),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        is AppUpdateDownloadState.Failed -> {
            Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
            Text(
                text = downloadState.message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return ""
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
