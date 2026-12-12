package me.weishu.kernelsu.ui.screen.builtinzygisk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R

@Composable
internal fun ZnModuleSupporting(targets: List<ZnTargetLine>) {
    when {
        targets.isEmpty() -> Unit
        targets.size <= 2 -> {
            Column {
                for (target in targets) {
                    ZnTargetItem(target)
                }
            }
        }
        else -> {
            Column {
                ZnTargetItem(targets.first())
                val rest = ArrayList<String>(targets.size - 1)
                for (target in targets.drop(1)) {
                    rest.add(znStatusText(target))
                }
                Text(
                    text = rest.joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun znStatusText(target: ZnTargetLine): String {
    val name = target.titleRes?.let { stringResource(it) } ?: target.processName
    return when {
        target.pids.isEmpty() -> "$name · ${stringResource(R.string.fz_zn_not_running)}"
        target.pids.size == 1 -> "$name · ${stringResource(R.string.fz_zn_pids, target.pids.first().toString())}"
        else -> "$name · ${stringResource(R.string.fz_zn_process_count, target.pids.size)}"
    }
}

@Composable
private fun ZnTargetItem(target: ZnTargetLine) {
    val name = target.titleRes?.let { stringResource(it) } ?: target.processName
    when {
        target.pids.isEmpty() -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_not_running)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        target.pids.size == 1 -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_pids, target.pids.first().toString())}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        else -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ZnProcessCountTag(pids = target.pids)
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
        Surface(
            onClick = { scope.launch { tooltipState.show() } },
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Text(
                text = countLabel,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}
