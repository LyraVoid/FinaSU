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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R

@Composable
internal fun ZnModuleSupporting(targets: List<ZnTargetLine>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (target in targets) {
            ZnTargetRow(target)
        }
    }
}

@Composable
private fun ZnTargetRow(target: ZnTargetLine) {
    val name = target.titleRes?.let { stringResource(it) } ?: target.processName
    when {
        target.pids.isEmpty() -> {
            Text("$name · ${stringResource(R.string.fz_zn_not_running)}")
        }
        target.pids.size == 1 -> {
            Text("$name · ${stringResource(R.string.fz_zn_pids, target.pids.first().toString())}")
        }
        else -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(name)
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
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
