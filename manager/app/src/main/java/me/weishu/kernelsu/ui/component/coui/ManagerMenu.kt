package me.weishu.kernelsu.ui.component.coui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu

@Composable
internal fun <T> ManagerTopBarMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    items: List<CouiMenuItem<T>>,
    onItemClick: (T) -> Unit,
    trailingGroup: List<CouiMenuItem<T>> = emptyList(),
    buttonContent: @Composable () -> Unit,
) {
    Box {
        ManagerTopBarButton(onClick = { onExpandedChange(true) }, content = buttonContent)
        Menu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            items = items + trailingGroup.mapIndexed { index, item ->
                item.copy(dividerBefore = index == 0)
            },
            onItemClick = { onItemClick(it.value) },
            showSelectionCheckmark = true,
            offset = DpOffset(0.dp, 4.dp),
        )
    }
}
