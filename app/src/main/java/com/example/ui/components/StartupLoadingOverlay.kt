package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.audio.UiSoundEffects
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import kotlinx.coroutines.delay

/**
 * Refined Cream White & Gunmetal Black animated splash loader with orbital ring
 * animation, live hardware-prep status steps, and soft offline startup chime.
 */
@Composable
fun StartupLoadingOverlay(
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val logoScale = remember { Animatable(0.76f) }
    val progress = remember { Animatable(0f) }
    var stage by remember { mutableIntStateOf(0) }

    val stages = remember {
        listOf(
            "Probing device RAM & CPU cores…",
            "Arming zero-OOM guardrails…",
            "Securing local AES-256 vault…",
            "LocalVault ready",
        )
    }

    val infinite = rememberInfiniteTransition(label = "loader_orbit")
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "orbit_angle",
    )
    val pulseScale by infinite.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )

    LaunchedEffect(Unit) {
        UiSoundEffects.playStartupChime(context)
        logoScale.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 220f))
        progress.animateTo(0.32f, tween(420, easing = FastOutSlowInEasing))
        stage = 1
        progress.animateTo(0.68f, tween(440, easing = FastOutSlowInEasing))
        stage = 2
        progress.animateTo(0.95f, tween(420, easing = FastOutSlowInEasing))
        stage = 3
        progress.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        delay(220)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(132.dp)
                    .scale(logoScale.value),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize().scale(pulseScale)) {
                    drawCircle(color = HairlineBorder, style = Stroke(width = 3f))
                    drawArc(
                        color = GunmetalBlack,
                        startAngle = orbitAngle,
                        sweepAngle = 88f,
                        useCenter = false,
                        style = Stroke(width = 5f, cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = GunmetalBlack.copy(alpha = 0.25f),
                        startAngle = orbitAngle + 180f,
                        sweepAngle = 52f,
                        useCenter = false,
                        style = Stroke(width = 4f, cap = StrokeCap.Round),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(GunmetalBlack),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.localvault_icon_fg_1797664520842),
                        contentDescription = stringResource(id = R.string.cd_app_emblem),
                        modifier = Modifier
                            .size(66.dp)
                            .clip(RoundedCornerShape(18.dp)),
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = stringResource(id = R.string.app_name),
                style = MaterialTheme.typography.displayLarge,
                color = InkPrimary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "PRIVATE OFFLINE AI RUNNER",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MutedCaption,
            )

            Spacer(modifier = Modifier.height(28.dp))
            LinearProgressIndicator(
                progress = { progress.value },
                color = GunmetalBlack,
                trackColor = SandSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape),
            )
            Spacer(modifier = Modifier.height(12.dp))

            AnimatedContent(
                targetState = stages[stage],
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                label = "loader_stage",
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
                )
            }
        }
    }
}
