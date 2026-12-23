package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.YouTubeRed

/**
 * Crisp vector-drawn official YouTube rounded rectangle + centered white play triangle logo.
 */
@Composable
fun YouTubeLogoMark(
    modifier: Modifier = Modifier,
    width: Dp = 32.dp,
    height: Dp = 22.dp,
    backgroundColor: Color = YouTubeRed,
    playTint: Color = Color.White,
    contentDescriptionText: String? = "YouTube logo",
) {
    Canvas(
        modifier = modifier
            .size(width = width, height = height)
            .then(
                if (!contentDescriptionText.isNullOrBlank()) {
                    Modifier.semantics { contentDescription = contentDescriptionText }
                } else {
                    Modifier
                },
            ),
    ) {
        val corner = size.height * 0.28f
        drawRoundRect(
            color = backgroundColor,
            topLeft = Offset.Zero,
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(corner, corner),
        )

        val triHalfH = size.height * 0.23f
        val leftX = size.width * 0.41f
        val rightX = size.width * 0.65f
        val centerY = size.height * 0.5f

        val triangle = Path().apply {
            moveTo(leftX, centerY - triHalfH)
            lineTo(rightX, centerY)
            lineTo(leftX, centerY + triHalfH)
            close()
        }
        drawPath(path = triangle, color = playTint)
    }
}
