package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.engines.CompanionPreflightReport
import com.example.core.engines.CompanionRequirement
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.HardwareProfile
import com.example.domain.model.RamGuardrailDecision
import com.example.domain.model.WatchdogQuarantine
import com.example.ui.theme.VaultTheme

@Composable
fun CreamCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VaultTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
        tonalElevation = 0.dp,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun GunmetalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && perf.allowSprings) 0.96f else 1f,
        animationSpec = perf.floatPressSpec(),
        label = "btn_scale",
    )
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.actionBg,
            contentColor = colors.actionFg,
            disabledContainerColor = colors.sandSurface,
            disabledContentColor = colors.mutedCaption,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier
            .height(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        if (leadingIcon != null) {
            leadingIcon()
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun GunmetalOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && perf.allowSprings) 0.97f else 1f,
        animationSpec = perf.floatPressSpec(),
        label = "outlined_btn_scale",
    )
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (enabled) colors.actionBg else colors.border),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = colors.inkPrimary,
            disabledContentColor = colors.mutedCaption,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier
            .height(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun CompatibilityPill(
    badge: CompatibilityBadge,
    modifier: Modifier = Modifier,
) {
    val colors = VaultTheme.colors
    val (fg, bg) = when (badge) {
        CompatibilityBadge.OPTIMAL -> colors.optimalFg to colors.optimalBg
        CompatibilityBadge.USABLE_SLOWER -> colors.usableFg to colors.usableBg
        CompatibilityBadge.HIGH_RAM_RISK -> colors.riskFg to colors.riskBg
        CompatibilityBadge.UNSUPPORTED -> colors.blockedFg to colors.blockedBg
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = badge.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun VaultTopBar(
    title: String,
    subtitle: String?,
    vaultLocked: Boolean,
    onToggleVault: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    val colors = VaultTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (trailingAction != null) {
                trailingAction()
                Spacer(modifier = Modifier.width(6.dp))
            }
            val pillBg by animateColorAsState(
                targetValue = if (vaultLocked) colors.actionBg else colors.card,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "vault_pill_bg",
            )
            val pillBorder by animateColorAsState(
                targetValue = if (vaultLocked) colors.actionBg else colors.border,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "vault_pill_border",
            )
            val pillFg by animateColorAsState(
                targetValue = if (vaultLocked) colors.actionFg else colors.inkPrimary,
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                label = "vault_pill_fg",
            )
            Surface(
                onClick = onToggleVault,
                shape = RoundedCornerShape(999.dp),
                color = pillBg,
                border = BorderStroke(1.dp, pillBorder),
                shadowElevation = if (vaultLocked && !colors.isDark) 1.dp else 0.dp,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("vault_lock_toggle"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (vaultLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                        contentDescription = stringResource(id = R.string.cd_vault_toggle),
                        tint = pillFg,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (vaultLocked) "Offline" else "Hub On",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = pillFg,
                    )
                }
            }
        }
    }
}

@Composable
fun PulsingStatusDot(
    color: Color,
    active: Boolean,
    dotSize: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    val perf = LocalUiPerformanceProfile.current
    val scale: Float
    val alpha: Float
    if (active && perf.allowShimmer) {
        val infiniteTransition = rememberInfiniteTransition(label = "status_dot_pulse")
        scale = infiniteTransition.animateFloat(
            initialValue = 0.85f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot_scale",
        ).value
        alpha = infiniteTransition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot_alpha",
        ).value
    } else {
        scale = 1f
        alpha = 1f
    }
    Box(
        modifier = modifier
            .size(dotSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .background(color = color, shape = CircleShape),
    )
}

@Composable
fun CodeAwareMessageText(
    text: String,
    textColor: Color,
    isUserBubble: Boolean = false,
    isStreaming: Boolean = false,
    cacheKey: String? = null,
) {
    RichMarkdownMessage(
        text = text,
        textColor = textColor,
        isUserBubble = isUserBubble,
        isStreaming = isStreaming,
        cacheKey = cacheKey,
    )
}

@Composable
fun OnboardingHardwareDialog(
    profile: HardwareProfile,
    onContinue: () -> Unit,
) {
    val colors = VaultTheme.colors
    AlertDialog(
        onDismissRequest = onContinue,
        containerColor = colors.card,
        shape = RoundedCornerShape(24.dp),
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(colors.actionBg, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Memory,
                    contentDescription = null,
                    tint = colors.actionFg,
                    modifier = Modifier.size(24.dp),
                )
            }
        },
        title = {
            Text(
                text = "Hardware Scan Complete",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "LocalVault classified your Android device for safe offline inference with zero cloud tracking.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.sandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${profile.tier.label} · ${profile.tier.ramRange}",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.inkPrimary,
                        )
                        Text(
                            text = "Usable AI Budget: ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.optimalFg,
                        )
                        Text(
                            text = "Recommended: ${profile.tier.recommendedParams}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.slateSecondary,
                        )
                        Text(
                            text = "CPU: ${profile.perfCores}P + ${profile.effCores}E cores · ${profile.primaryAbi}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                }
            }
        },
        confirmButton = {
            GunmetalButton(
                text = "Enter LocalVault",
                onClick = onContinue,
                modifier = Modifier.testTag("onboarding_continue_btn"),
            )
        },
    )
}

@Composable
fun GuardrailBlockedDialog(
    modelName: String,
    decision: RamGuardrailDecision,
    onDismiss: () -> Unit,
    onLoadAnyway: () -> Unit = {},
) {
    val colors = VaultTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.riskFg,
            )
        },
        title = {
            Text("High RAM Usage Warning", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(modelName, style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(decision.explanation, style = MaterialTheme.typography.bodyMedium, color = colors.slateSecondary)
                Surface(shape = RoundedCornerShape(12.dp), color = colors.sandSurface) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "mmap Working Set: ${RamBudgetCalculator.formatBytes(decision.mmapResidentBytes)} · zRAM Credit: +${RamBudgetCalculator.formatBytes(decision.effectiveZramCreditBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        if (!decision.recommendedAlternative.isNullOrBlank()) {
                            Text(
                                text = decision.recommendedAlternative,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.slateSecondary,
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("guardrail_cancel_btn"),
            ) {
                Text("Cancel", color = colors.inkPrimary)
            }
        },
        confirmButton = {
            GunmetalButton(
                text = "Load Anyway (Risk Crash)",
                onClick = onLoadAnyway,
                modifier = Modifier.testTag("guardrail_load_anyway_btn"),
            )
        },
    )
}

@Composable
fun WatchdogRecoveryDialog(
    quarantine: WatchdogQuarantine,
    onSafeMode: () -> Unit,
    onClearAndRetry: () -> Unit,
) {
    val colors = VaultTheme.colors
    AlertDialog(
        onDismissRequest = onSafeMode,
        containerColor = colors.card,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.riskFg,
            )
        },
        title = {
            Text("Crash-Loop Recovered", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Quarantined: ${quarantine.modelName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                )
                Text(
                    text = quarantine.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                )
            }
        },
        confirmButton = {
            GunmetalButton(text = "Safe Mode", onClick = onSafeMode)
        },
        dismissButton = {
            TextButton(onClick = onClearAndRetry) {
                Text("Clear Flag", color = colors.inkPrimary)
            }
        },
    )
}

@Composable
fun ShimmerModelCard(modifier: Modifier = Modifier) {
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    val shimmerAlpha = if (perf.allowShimmer) {
        val infinite = rememberInfiniteTransition(label = "hub_shimmer")
        infinite.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 780, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "shimmer_alpha",
        ).value
    } else {
        0.55f
    }
    val placeholderColor = colors.sandSurface.copy(alpha = shimmerAlpha)
    CreamCard(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.58f)
                .height(18.dp)
                .background(placeholderColor, RoundedCornerShape(6.dp)),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .height(12.dp)
                .background(placeholderColor, RoundedCornerShape(6.dp)),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .height(22.dp)
                    .background(placeholderColor, RoundedCornerShape(999.dp)),
            )
            Box(
                modifier = Modifier
                    .width(68.dp)
                    .height(22.dp)
                    .background(placeholderColor, RoundedCornerShape(999.dp)),
            )
        }
    }
}

@Composable
fun InlineErrorActionCard(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    tertiaryLabel: String? = null,
    onTertiary: (() -> Unit)? = null,
) {
    val colors = VaultTheme.colors
    CreamCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.blockedFg,
                modifier = Modifier.size(18.dp),
            )
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.blockedFg)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.slateSecondary)
        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GunmetalButton(
                text = primaryLabel,
                onClick = onPrimary,
                modifier = Modifier.weight(1f),
            )
            if (secondaryLabel != null && onSecondary != null) {
                GunmetalOutlinedButton(
                    text = secondaryLabel,
                    onClick = onSecondary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (tertiaryLabel != null && onTertiary != null) {
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(onClick = onTertiary, modifier = Modifier.align(Alignment.End)) {
                Text(tertiaryLabel, color = colors.inkPrimary)
            }
        }
    }
}

@Composable
fun CompanionPreflightDialog(
    report: CompanionPreflightReport,
    onDownloadMissing: () -> Unit,
    onAttachLocal: (CompanionRequirement) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val firstMissing = report.missingRequired.firstOrNull() ?: report.requirements.firstOrNull()
    val hasDownloadable = report.missingRequired.any { !it.remoteDownloadUrl.isNullOrBlank() } ||
        report.model.repoId.contains('/')

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.testTag("preflight_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = colors.riskFg,
            )
        },
        title = {
            Text(
                text = "Missing Companion Files",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = report.model.displayName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                        Text(
                            text = report.detectedCategory.badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.actionFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.sandSurface) {
                        Text(
                            text = report.detectedFormat.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.inkPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = report.summaryMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.slateSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Bundle folder: models/${report.bundleDir.name}/",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        report.requirements.forEach { req ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = if (req.isPresent) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                    contentDescription = if (req.isPresent) "Present" else "Missing",
                                    tint = if (req.isPresent) colors.optimalFg else if (req.required) colors.blockedFg else colors.mutedCaption,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = req.displayName,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = req.targetRelativePath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (req.isPresent) colors.optimalFg else colors.mutedCaption,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (req.isPresent) colors.optimalBg else if (req.required) colors.blockedBg else colors.card,
                                ) {
                                    Text(
                                        text = when {
                                            req.isPresent -> "Present"
                                            req.required -> "Required"
                                            else -> "Optional"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (req.isPresent) colors.optimalFg else if (req.required) colors.blockedFg else colors.mutedCaption,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (firstMissing != null) {
                    GunmetalOutlinedButton(
                        text = "Attach Local File",
                        onClick = { onAttachLocal(firstMissing) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("preflight_attach_local_btn"),
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("preflight_dismiss_btn"),
            ) {
                Text("Cancel", color = colors.inkPrimary)
            }
        },
        confirmButton = {
            GunmetalButton(
                text = if (report.missingRequired.size > 1) "Download All Missing Files (${report.missingRequired.size})" else "Download Missing File",
                enabled = hasDownloadable && report.missingRequired.isNotEmpty(),
                onClick = onDownloadMissing,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.testTag("preflight_download_missing_btn"),
            )
        },
    )
}

