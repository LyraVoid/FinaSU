package me.weishu.kernelsu.ui.component.coui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.itos.coui.theme.CouiTheme

@Composable
fun CouiLinearProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = CouiTheme.colorScheme.accent,
    trackColor: Color = CouiTheme.colorScheme.container,
    progress: Float? = null,
) {
    val fraction = progress?.coerceIn(0f, 1f)
    val shift = if (fraction == null) {
        rememberInfiniteTransition(label = "couiLinearProgress").animateFloat(
            initialValue = -0.4f,
            targetValue = 1.4f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1400, easing = LinearEasing),
            ),
            label = "couiLinearProgressShift",
        )
    } else null

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .semantics {
                progressBarRangeInfo = fraction?.let { ProgressBarRangeInfo(it, 0f..1f) }
                    ?: ProgressBarRangeInfo.Indeterminate
            },
    ) {
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = radius)
        val segment = size.width * (fraction ?: 0.3f)
        if (segment <= 0f) return@Canvas
        val start = when {
            shift != null -> shift.value * size.width
            layoutDirection == LayoutDirection.Rtl -> size.width - segment
            else -> 0f
        }
        clipRect {
            drawRoundRect(
                color = color,
                topLeft = Offset(x = start, y = 0f),
                size = Size(width = segment, height = size.height),
                cornerRadius = radius,
            )
        }
    }
}
