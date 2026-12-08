package me.weishu.kernelsu.ui.coui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageColors
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.theme.LocalCouiDarkTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import com.itos.coui.topappbar.LargeTopAppBar
import com.itos.coui.topappbar.TopAppBar

@Composable
private fun couiPageColors(): CouiPageColors =
    LocalCouiPageColors.current ?: CouiPageDefaults.themeColors(LocalCouiDarkTheme.current == true)

@Composable
private fun couiDark(): Boolean = LocalCouiDarkTheme.current == true

@Composable
fun CouiPageTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    large: Boolean = false,
    backIcon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val dark = couiDark()
    val navigationIcon: @Composable () -> Unit = {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(backIcon, contentDescription = null)
            }
        }
    }
    val titleContent: @Composable () -> Unit = {
        Text(
            text = title,
            style = if (large) {
                MaterialTheme.typography.headlineMedium
            } else {
                MaterialTheme.typography.titleLarge
            },
        )
    }
    if (large) {
        LargeTopAppBar(
            title = titleContent,
            navigationIcon = navigationIcon,
            actions = actions,
            dark = dark,
            colors = CouiTopAppBarDefaults.colors(dark = dark),
        )
    } else {
        TopAppBar(
            title = titleContent,
            navigationIcon = navigationIcon,
            actions = actions,
            dark = dark,
            colors = CouiTopAppBarDefaults.colors(dark = dark),
        )
    }
}

@Composable
fun CouiSettingsGroup(
    title: String? = null,
    footer: String? = null,
    colors: CouiPageColors = couiPageColors(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Group(title = title, footer = footer, colors = colors, content = content)
}

@Composable
fun CouiSettingRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    colors: CouiPageColors = couiPageColors(),
    trailing: @Composable () -> Unit = {},
) {
    val iconSlot: (@Composable () -> Unit)? = if (icon != null) {
        {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(CouiPageDefaults.iconSize),
            )
        }
    } else {
        null
    }
    val summarySlot: (@Composable () -> Unit)? = if (summary != null) {
        {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) colors.summary else colors.disabled,
            )
        }
    } else {
        null
    }
    Item(
        modifier = Modifier.fillMaxWidth(),
        icon = iconSlot,
        summary = summarySlot,
        trailing = trailing,
        onClick = onClick,
        enabled = enabled,
        dark = couiDark(),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) colors.title else colors.disabled,
            )
        },
    )
}

@Composable
fun CouiSwitchRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val dark = couiDark()
    CouiSettingRow(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                dark = dark,
            )
        },
    )
}

@Composable
fun CouiSliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    val dark = couiDark()
    val colors = couiPageColors()
    Column(Modifier.fillMaxWidth()) {
        Item(
            modifier = Modifier.fillMaxWidth(),
            enabled = false,
            dark = dark,
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.title,
                )
            },
        )
        Slider(
            modifier = Modifier.fillMaxWidth(),
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            dark = dark,
            onValueChangeFinished = onFinished,
        )
    }
}

@Composable
fun CouiValueRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val colors = couiPageColors()
    Item(
        modifier = Modifier.fillMaxWidth(),
        trailing = {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.summary,
            )
        },
        onClick = onClick,
        dark = couiDark(),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.title,
            )
        },
    )
}
