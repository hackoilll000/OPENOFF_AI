package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.hardware.RamBudgetCalculator
import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.HardwareProfile
import com.example.domain.model.RamGuardrailDecision
import com.example.domain.model.WatchdogQuarantine
import com.example.ui.theme.BlockedBg
import com.example.ui.theme.BlockedRed
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.GunmetalElevated
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalBg
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.RiskBg
import com.example.ui.theme.RiskOrange
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.UsableAmber
import com.example.ui.theme.UsableBg

@Composable
fun CreamCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = CardWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        tonalElevation = 0.dp,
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
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "btn_scale",
    )
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = GunmetalBlack,
            contentColor = CreamBackground,
            disabledContainerColor = SandSurface,
            disabledContentColor = MutedCaption,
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
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (enabled) GunmetalBlack else HairlineBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = GunmetalBlack,
            disabledContentColor = MutedCaption,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.height(48.dp),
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
    val (fg, bg) = when (badge) {
        CompatibilityBadge.OPTIMAL -> OptimalGreen to OptimalBg
        CompatibilityBadge.USABLE_SLOWER -> UsableAmber to UsableBg
        CompatibilityBadge.HIGH_RAM_RISK -> RiskOrange to RiskBg
        CompatibilityBadge.UNSUPPORTED -> BlockedRed to BlockedBg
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
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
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
            Surface(
                onClick = onToggleVault,
                shape = RoundedCornerShape(999.dp),
                color = if (vaultLocked) GunmetalBlack else CardWhite,
                border = BorderStroke(1.dp, if (vaultLocked) GunmetalBlack else HairlineBorder),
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
                        tint = if (vaultLocked) CreamBackground else InkPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (vaultLocked) "Offline" else "Hub On",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (vaultLocked) CreamBackground else InkPrimary,
                    )
                }
            }
        }
    }
}

/**
 * Renders chat text using the full ChatGPT/Gemini-style Markdown renderer (headings, bold/italic,
 * inline code pills, lists, blockquotes, tables, collapsible thinking blocks, and syntax code
 * blocks with one-tap Copy feedback).
 */
@Composable
fun CodeAwareMessageText(
    text: String,
    textColor: androidx.compose.ui.graphics.Color,
    isUserBubble: Boolean = false,
    isStreaming: Boolean = false,
) {
    RichMarkdownMessage(
        text = text,
        textColor = textColor,
        isUserBubble = isUserBubble,
        isStreaming = isStreaming,
    )
}

@Composable
fun OnboardingHardwareDialog(
    profile: HardwareProfile,
    onContinue: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onContinue,
        containerColor = CardWhite,
        shape = RoundedCornerShape(24.dp),
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(GunmetalBlack, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Memory,
                    contentDescription = null,
                    tint = CreamBackground,
                    modifier = Modifier.size(24.dp),
                )
            }
        },
        title = {
            Text(
                text = "Hardware Scan Complete",
                style = MaterialTheme.typography.titleLarge,
                color = InkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "LocalVault classified your Android device for safe offline inference with zero cloud tracking.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${profile.tier.label} · ${profile.tier.ramRange}",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary,
                        )
                        Text(
                            text = "Usable AI Budget: ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = OptimalGreen,
                        )
                        Text(
                            text = "Recommended: ${profile.tier.recommendedParams}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateSecondary,
                        )
                        Text(
                            text = "CPU: ${profile.perfCores}P + ${profile.effCores}E cores · ${profile.primaryAbi}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedCaption,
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
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = BlockedRed,
            )
        },
        title = {
            Text("Blocked by RAM Guardrail", style = MaterialTheme.typography.titleLarge, color = InkPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(modelName, style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                Text(decision.explanation, style = MaterialTheme.typography.bodyMedium, color = SlateSecondary)
                if (!decision.recommendedAlternative.isNullOrBlank()) {
                    Surface(shape = RoundedCornerShape(12.dp), color = SandSurface) {
                        Text(
                            text = decision.recommendedAlternative,
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            GunmetalButton(text = "Understood", onClick = onDismiss)
        },
    )
}

@Composable
fun WatchdogRecoveryDialog(
    quarantine: WatchdogQuarantine,
    onSafeMode: () -> Unit,
    onClearAndRetry: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onSafeMode,
        containerColor = CardWhite,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = RiskOrange,
            )
        },
        title = {
            Text("Crash-Loop Recovered", style = MaterialTheme.typography.titleLarge, color = InkPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Quarantined: ${quarantine.modelName}",
                    style = MaterialTheme.typography.titleMedium,
                    color = InkPrimary,
                )
                Text(
                    text = quarantine.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
                )
            }
        },
        confirmButton = {
            GunmetalButton(text = "Safe Mode", onClick = onSafeMode)
        },
        dismissButton = {
            TextButton(onClick = onClearAndRetry) {
                Text("Clear Flag", color = GunmetalBlack)
            }
        },
    )
}
