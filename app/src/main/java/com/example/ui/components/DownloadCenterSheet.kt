package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.download.DownloadStatus
import com.example.data.download.DownloadTaskState
import com.example.ui.theme.BlockedBg
import com.example.ui.theme.BlockedRed
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalBg
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import java.util.Locale

/**
 * Always-visible animated download bar pinned below the Hub top bar so the user
 * immediately sees connection state, percentage, MB downloaded, speed, and ETA
 * even while scrolled deep inside a Hugging Face model list.
 */
@Composable
fun PinnedDownloadBanner(
    tasks: List<DownloadTaskState>,
    onOpenSheet: () -> Unit,
    onPause: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onOpenVault: () -> Unit,
) {
    val featured = tasks.firstOrNull { it.isActive }
        ?: tasks.firstOrNull { it.status == DownloadStatus.FAILED }
        ?: tasks.firstOrNull { it.status == DownloadStatus.PAUSED }
        ?: tasks.firstOrNull { it.status == DownloadStatus.COMPLETED }

    AnimatedVisibility(
        visible = featured != null,
        enter = fadeIn(tween(220)) + expandVertically(),
        exit = fadeOut(tween(180)) + shrinkVertically(),
    ) {
        featured?.let { task ->
            val smoothProgress by animateFloatAsState(
                targetValue = task.progress,
                animationSpec = tween(220),
                label = "pinned_dl_progress",
            )
            val isIndeterminate = task.status == DownloadStatus.CONNECTING ||
                task.status == DownloadStatus.VERIFYING ||
                (task.status == DownloadStatus.DOWNLOADING && task.expectedSizeBytes <= 0L)

            val (containerColor, accentColor) = when (task.status) {
                DownloadStatus.COMPLETED -> OptimalBg to OptimalGreen
                DownloadStatus.FAILED -> BlockedBg to BlockedRed
                else -> GunmetalBlack to CreamBackground
            }
            val subTextColor = when (task.status) {
                DownloadStatus.COMPLETED -> OptimalGreen
                DownloadStatus.FAILED -> BlockedRed
                else -> CreamBackground.copy(alpha = 0.78f)
            }

            Surface(
                onClick = onOpenSheet,
                shape = RoundedCornerShape(16.dp),
                color = containerColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .testTag("pinned_download_banner"),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (task.status) {
                            DownloadStatus.CONNECTING,
                            DownloadStatus.VERIFYING -> CircularProgressIndicator(
                                color = accentColor,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                            DownloadStatus.COMPLETED -> Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = "Downloaded",
                                tint = accentColor,
                                modifier = Modifier.size(22.dp),
                            )
                            DownloadStatus.FAILED -> Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = "Download failed",
                                tint = accentColor,
                                modifier = Modifier.size(22.dp),
                            )
                            else -> Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .background(accentColor.copy(alpha = 0.16f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Downloading",
                                    tint = accentColor,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            val titleSuffix = if (tasks.size > 1) " (+${tasks.size - 1})" else ""
                            Text(
                                text = "${task.fileName}$titleSuffix",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = formatDownloadStatusLine(task),
                                style = MaterialTheme.typography.labelSmall,
                                color = subTextColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        when (task.status) {
                            DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING -> {
                                IconButton(onClick = { onPause(task.id) }) {
                                    Icon(Icons.Outlined.Pause, contentDescription = "Pause", tint = accentColor)
                                }
                            }
                            DownloadStatus.PAUSED -> {
                                IconButton(onClick = { onRetry(task.id) }) {
                                    Icon(Icons.Outlined.PlayArrow, contentDescription = "Resume", tint = accentColor)
                                }
                            }
                            DownloadStatus.FAILED -> {
                                IconButton(onClick = { onRetry(task.id) }) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "Retry", tint = accentColor)
                                }
                            }
                            DownloadStatus.COMPLETED -> {
                                TextButton(onClick = onOpenVault) {
                                    Text("Vault", color = OptimalGreen, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            else -> Unit
                        }

                        IconButton(
                            onClick = {
                                if (task.isActive || task.status == DownloadStatus.PAUSED) {
                                    onCancel(task.id)
                                } else {
                                    onDismiss(task.id)
                                }
                            },
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close", tint = accentColor)
                        }
                    }

                    if (task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.FAILED) {
                        Spacer(modifier = Modifier.height(8.dp))
                        if (isIndeterminate) {
                            LinearProgressIndicator(
                                color = CreamBackground,
                                trackColor = CreamBackground.copy(alpha = 0.22f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { smoothProgress },
                                color = CreamBackground,
                                trackColor = CreamBackground.copy(alpha = 0.22f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadManagerDialog(
    tasks: List<DownloadTaskState>,
    freeStorageBytes: Long,
    onDismissDialog: () -> Unit,
    onPause: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismissTask: (String) -> Unit,
    onOpenVault: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissDialog,
        containerColor = CardWhite,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column {
                Text("Downloads", style = MaterialTheme.typography.headlineMedium, color = InkPrimary)
                Text(
                    text = "Free storage: ${RamBudgetCalculator.formatBytes(freeStorageBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateSecondary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (tasks.isEmpty()) {
                    Text(
                        text = "No active downloads yet. Tap Download on any model file in the Hub.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary,
                    )
                } else {
                    tasks.forEach { task ->
                        DownloadDetailRow(
                            task = task,
                            onPause = { onPause(task.id) },
                            onRetry = { onRetry(task.id) },
                            onCancel = { onCancel(task.id) },
                            onDismiss = { onDismissTask(task.id) },
                            onOpenVault = {
                                onDismissDialog()
                                onOpenVault()
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            GunmetalButton(text = "Done", onClick = onDismissDialog)
        },
    )
}

@Composable
private fun DownloadDetailRow(
    task: DownloadTaskState,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenVault: () -> Unit,
) {
    val smoothProgress by animateFloatAsState(
        targetValue = task.progress,
        animationSpec = tween(220),
        label = "dl_row_progress",
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SandSurface,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = task.fileName,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = formatDownloadStatusLine(task),
                style = MaterialTheme.typography.labelSmall,
                color = when (task.status) {
                    DownloadStatus.FAILED -> BlockedRed
                    DownloadStatus.COMPLETED -> OptimalGreen
                    else -> SlateSecondary
                },
            )
            if (task.status == DownloadStatus.CONNECTING || task.status == DownloadStatus.VERIFYING) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    color = GunmetalBlack,
                    trackColor = HairlineBorder,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                )
            } else if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED) {
                Spacer(modifier = Modifier.height(8.dp))
                if (task.expectedSizeBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { smoothProgress },
                        color = GunmetalBlack,
                        trackColor = HairlineBorder,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    )
                } else {
                    LinearProgressIndicator(
                        color = GunmetalBlack,
                        trackColor = HairlineBorder,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (task.status) {
                    DownloadStatus.CONNECTING, DownloadStatus.DOWNLOADING -> {
                        GunmetalOutlinedButton(text = "Pause", onClick = onPause, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                    }
                    DownloadStatus.PAUSED -> {
                        GunmetalButton(text = "Resume", onClick = onRetry, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
                    }
                    DownloadStatus.FAILED -> {
                        GunmetalButton(text = "Retry", onClick = onRetry, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Dismiss", onClick = onDismiss, modifier = Modifier.weight(1f))
                    }
                    DownloadStatus.COMPLETED -> {
                        GunmetalButton(text = "Open in Vault", onClick = onOpenVault, modifier = Modifier.weight(1f))
                    }
                    else -> Unit
                }
            }
        }
    }
}

fun formatDownloadStatusLine(task: DownloadTaskState): String {
    val down = RamBudgetCalculator.formatBytes(task.downloadedBytes)
    val total = if (task.expectedSizeBytes > 0L) RamBudgetCalculator.formatBytes(task.expectedSizeBytes) else "…"
    val pct = if (task.expectedSizeBytes > 0L) "${(task.progress * 100).toInt()}%" else ""
    val speedMb = task.speedBytesPerSec / (1024.0 * 1024.0)
    return when (task.status) {
        DownloadStatus.QUEUED -> "Queued…"
        DownloadStatus.CONNECTING -> "Connecting to Hugging Face CDN…"
        DownloadStatus.DOWNLOADING -> {
            val eta = if (task.etaSeconds >= 0L) " · ETA ${formatEta(task.etaSeconds)}" else ""
            val speed = if (speedMb > 0.05) String.format(Locale.US, " · %.1f MB/s", speedMb) else ""
            if (pct.isNotEmpty()) "$pct · $down / $total$speed$eta" else "$down downloaded$speed"
        }
        DownloadStatus.VERIFYING -> "Verifying SHA-256 integrity…"
        DownloadStatus.PAUSED -> if (pct.isNotEmpty()) "Paused at $pct ($down / $total)" else "Paused ($down)"
        DownloadStatus.COMPLETED -> "Installed · $total ready in Vault"
        DownloadStatus.FAILED -> task.errorMessage ?: "Download failed. Tap Retry."
        DownloadStatus.CANCELLED -> "Cancelled"
    }
}

private fun formatEta(seconds: Long): String = when {
    seconds < 60L -> "${seconds}s"
    seconds < 3600L -> "${seconds / 60L}m ${seconds % 60L}s"
    else -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m"
}
