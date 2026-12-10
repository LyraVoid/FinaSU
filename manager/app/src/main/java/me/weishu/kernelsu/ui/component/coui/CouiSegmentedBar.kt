package me.weishu.kernelsu.ui.component.coui

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.segmentbutton.CouiSegmentedControlDefaults
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import me.weishu.kernelsu.ui.coui.LocalCouiCapabilities

/**
 * COUI segmented control that keeps its look on the API levels where the floating material is
 * unavailable, instead of dropping to a list of radio rows.
 */
@Composable
fun CouiSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dark: Boolean = CouiTheme.isDark,
) {
    if (Build.VERSION.SDK_INT >= 34 && LocalCouiCapabilities.current.segmentedControl) {
        SegmentedControl(
            modifier = modifier,
            labels = labels,
            selectedIndex = selectedIndex,
            onSelected = onSelected,
            dark = dark,
        )
    } else {
        StaticSegmentedBar(labels, selectedIndex, onSelected, modifier, dark)
    }
}

@Composable
private fun StaticSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier,
    dark: Boolean,
) {
    val container = CouiSegmentedControlDefaults.containerColor(dark)
    val indicator = CouiSegmentedControlDefaults.indicatorColor(dark)
    val textStyle = rememberCouiTextStyle(CouiTextKind.ItemTitle)
    BoxWithConstraints(
        modifier = modifier
            .height(CouiSegmentedControlDefaults.height)
            .clip(CircleShape)
            .background(container)
            .padding(4.dp),
    ) {
        val segmentWidth = maxWidth / labels.size
        val offsetX by animateDpAsState(
            targetValue = segmentWidth * selectedIndex,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
            label = "couiSegmentedBarOffset",
        )
        Box(
            Modifier
                .offset(x = offsetX)
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(indicator),
        )
        Row(
            modifier = Modifier.fillMaxSize().selectableGroup(),
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = selected,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelected(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = textStyle,
                        color = if (selected) {
                            CouiTheme.colorScheme.onSurface
                        } else {
                            CouiTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
