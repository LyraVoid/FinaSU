package me.weishu.kernelsu.ui.screen.builtinzygisk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R

@Composable
internal fun ZnModuleSupporting(targets: List<ZnTargetLine>) {
    Column {
        for (target in targets) {
            val label = target.titleRes?.let { stringResource(it) }
            val name = when {
                label == null -> target.target
                targets.size > 1 -> "$label (${target.target})"
                else -> label
            }
            ZnPrimaryStatus(name, target.pids)
        }
    }
}

@Composable
private fun ZnPrimaryStatus(name: String, pids: List<Int>) {
    when {
        pids.isEmpty() -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_not_running)}",
            )
        }
        pids.size == 1 -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_pids, pids.first().toString())}",
            )
        }
        else -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = name,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ZnProcessCountTag(pids = pids)
            }
        }
    }
}

@Composable
private fun ZnProcessCountTag(pids: List<Int>) {
    val tooltipState = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    val countLabel = stringResource(R.string.fz_zn_process_count, pids.size)
    val pidLabel = stringResource(R.string.fz_zn_pids, pids.joinToString(", "))
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            PlainTooltip(modifier = Modifier.widthIn(max = 280.dp)) {
                Text(pidLabel)
            }
        },
        state = tooltipState,
    ) {
        // Match module summary line height; skip the 48dp touch-target inflation.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Surface(
                onClick = { scope.launch { tooltipState.show() } },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = countLabel,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 0.dp),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
        }
    }
}
