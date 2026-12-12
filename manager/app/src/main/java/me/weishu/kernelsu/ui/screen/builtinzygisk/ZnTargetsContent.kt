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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.weishu.kernelsu.R

/** Collapsed by default; shown on row expand. Still always in status JSON. */
private val ZnDetailOnlyTargets = setOf("artd", "installd")

internal fun ZnModuleGroup.hasZnDetails(): Boolean =
    targets.any { it.processName in ZnDetailOnlyTargets }

@Composable
internal fun ZnModuleSupporting(targets: List<ZnTargetLine>, expanded: Boolean = false) {
    val hyos = targets.firstOrNull { it.processName == "hyos_spawner" }
    val details = targets.filter { it.processName in ZnDetailOnlyTargets }
    val other = targets.filter {
        it.processName != "hyos_spawner" && it.processName !in ZnDetailOnlyTargets
    }

    val primary: @Composable () -> Unit = {
        when {
            hyos != null -> {
                ZnPrimaryStatus(name = stringResource(R.string.fz_zn_name_hyos), pids = hyos.pids)
            }
            other.isNotEmpty() -> {
                val target = other.first()
                val name = target.titleRes?.let { stringResource(it) } ?: target.processName
                ZnPrimaryStatus(name = name, pids = target.pids)
            }
            details.isNotEmpty() && !expanded -> {
                val pids = details.flatMap { it.pids }.distinct()
                ZnPrimaryStatus(name = stringResource(R.string.fz_zn_native_targets), pids = pids)
            }
        }
    }

    if (!expanded || details.isEmpty()) {
        primary()
        return
    }

    Column {
        primary()
        Text(
            text = znDetailsLine(details),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun znDetailsLine(details: List<ZnTargetLine>): String {
    val parts = ArrayList<String>(details.size)
    for (target in details) {
        parts.add(znStatusText(target))
    }
    return parts.joinToString("  |  ")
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
private fun ZnPrimaryStatus(name: String, pids: List<Int>) {
    when {
        pids.isEmpty() -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_not_running)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        pids.size == 1 -> {
            Text(
                text = "$name · ${stringResource(R.string.fz_zn_pids, pids.first().toString())}",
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
