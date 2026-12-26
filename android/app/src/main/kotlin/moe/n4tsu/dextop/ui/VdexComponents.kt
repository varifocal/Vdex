@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import moe.n4tsu.dextop.R
import moe.n4tsu.dextop.plasma.BookGroup
import moe.n4tsu.dextop.plasma.BookListItem
import moe.n4tsu.dextop.plasma.BookSwitchItem
import moe.n4tsu.dextop.plasma.M3ExpressiveMotion
import moe.n4tsu.dextop.plasma.Sym

internal fun SharedPreferences.editBool(key: String, value: Boolean) {
    edit().putBoolean(key, value).apply()
}

internal fun SharedPreferences.editInt(key: String, value: Int) {
    edit().putInt(key, value).apply()
}

internal fun SharedPreferences.editLong(key: String, value: Long) {
    edit().putLong(key, value).apply()
}

internal fun SharedPreferences.editString(key: String, value: String) {
    edit().putString(key, value).apply()
}

internal fun SharedPreferences.getIntClamped(key: String, default: Int, range: IntRange): Int =
    getInt(key, default).coerceIn(range.first, range.last)

internal fun Context.isPackageInstalled(packageName: String): Boolean =
    runCatching { packageManager.getPackageInfo(packageName, 0); true }.getOrDefault(false)

internal fun Context.hasGrantedPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Explicit session state model replacing chained boolean flags. */
internal enum class DesktopSessionState {
    MissingPermissions,
    Starting,
    Stopping,
    PausedForAndroid,
    Running,
    Stopped,
}

/** Declarative DSL scope for grouped Material 3 settings sections. */
internal class SettingsGroupScope {
    internal val rows = mutableListOf<@Composable (Shape) -> Unit>()

    fun row(content: @Composable (Shape) -> Unit) {
        rows += content
    }

    fun switchRow(
        title: String,
        summary: String,
        symbol: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        row { shape ->
            BookSwitchItem(
                title = title,
                summary = summary,
                symbol = symbol,
                checked = checked,
                onChange = onCheckedChange,
                shape = shape,
            )
        }
    }

    fun actionRow(
        title: String,
        summary: String,
        symbol: String,
        onClick: () -> Unit,
    ) {
        row { shape ->
            BookListItem(
                title = title,
                summary = summary,
                symbol = symbol,
                shape = shape,
                onClick = onClick,
            ) {}
        }
    }

    fun <T> segmentedRow(
        title: String,
        options: List<Pair<T, String>>,
        selected: T,
        onSelect: (T) -> Unit,
        symbol: String? = null,
        caption: String? = null,
    ) {
        row { shape ->
            SegmentedChoiceCard(
                title = title,
                options = options,
                selected = selected,
                onSelect = onSelect,
                shape = shape,
                symbol = symbol,
                caption = caption,
            )
        }
    }

    fun sliderRow(
        title: String,
        valueLabel: String,
        value: Float,
        valueRange: ClosedFloatingPointRange<Float>,
        onValueChange: (Float) -> Unit,
        onValueChangeFinished: () -> Unit,
        symbol: String? = null,
        enabled: Boolean = true,
    ) {
        row { shape ->
            LabeledSliderCard(
                title = title,
                valueLabel = valueLabel,
                value = value,
                valueRange = valueRange,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                shape = shape,
                symbol = symbol,
                enabled = enabled,
            )
        }
    }

    fun checklistRow(
        title: String,
        summary: String,
        symbol: String,
        done: Boolean,
        actionLabel: String,
        onClick: () -> Unit,
    ) {
        row { shape ->
            SetupChecklistRow(
                title = title,
                summary = summary,
                symbol = symbol,
                done = done,
                actionLabel = actionLabel,
                shape = shape,
                onClick = onClick,
            )
        }
    }
}

@Composable
internal fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: SettingsGroupScope.() -> Unit,
) {
    val scope = SettingsGroupScope().apply(content)
    BookGroup(title = title, rows = scope.rows, modifier = modifier)
}

@Composable
internal fun VdexLogo(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    Icon(
        painter = painterResource(R.drawable.ic_launcher_monochrome),
        contentDescription = "Vdex",
        tint = tint,
        modifier = modifier.size(size),
    )
}

@Composable
internal fun StatusBanner(
    message: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.secondaryContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Sym("info", colors.onSecondaryContainer, 18.dp, filled = true)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSecondaryContainer,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun <T> SegmentedChoiceCard(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    caption: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (symbol != null) {
                Sym(symbol, colors.primary, 20.dp)
            }
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { idx, (key, label) ->
                SegmentedButton(
                    selected = selected == key,
                    onClick = { onSelect(key) },
                    shape = SegmentedButtonDefaults.itemShape(idx, options.size),
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun LabeledSliderCard(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (symbol != null) {
                Sym(symbol, colors.primary, 20.dp)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = colors.primary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
        )
    }
}

@Composable
internal fun SetupStepHeader(
    symbol: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Sym(symbol, colors.onPrimaryContainer, 30.dp, filled = true)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SetupChecklistRow(
    title: String,
    summary: String,
    symbol: String,
    done: Boolean,
    actionLabel: String,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    BookListItem(
        title = title,
        summary = summary,
        symbol = symbol,
        shape = shape,
        onClick = onClick,
        modifier = modifier,
    ) {
        if (done) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Sym("check", colors.onPrimaryContainer, 18.dp, filled = true)
            }
        } else {
            FilledTonalButton(onClick = onClick, shape = RoundedCornerShape(16.dp)) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun SetupIntroSplash(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var iconMovedUp by remember { mutableStateOf(false) }
    var showTitle by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(420L)
        iconMovedUp = true
        delay(260L)
        showTitle = true
        delay(1050L)
        onFinished()
    }

    val iconOffsetY by animateDpAsState(
        targetValue = if (iconMovedUp) (-28).dp else 0.dp,
        animationSpec = spring(
            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
        ),
        label = "vdex-intro-icon-y",
    )

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            VdexLogo(
                size = 84.dp,
                tint = colors.primary,
                modifier = Modifier.offset(y = iconOffsetY),
            )
            AnimatedVisibility(
                visible = showTitle,
                enter = fadeIn() + slideInVertically { it / 2 },
            ) {
                Text(
                    text = "Vdex",
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.onSurface,
                    modifier = Modifier.offset(y = (-8).dp),
                )
            }
        }
    }
}

@Composable
internal fun HeroSessionCard(
    state: DesktopSessionState,
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isActive = state == DesktopSessionState.Running || state == DesktopSessionState.PausedForAndroid
    val isBusy = state == DesktopSessionState.Starting || state == DesktopSessionState.Stopping

    val cardBg by animateColorAsState(
        targetValue = when (state) {
            DesktopSessionState.MissingPermissions -> colors.errorContainer.copy(alpha = 0.55f)
            DesktopSessionState.Running, DesktopSessionState.PausedForAndroid -> colors.primaryContainer
            else -> colors.surfaceContainerHigh
        },
        animationSpec = spring(
            dampingRatio = M3ExpressiveMotion.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3ExpressiveMotion.DEFAULT_SPATIAL_STIFFNESS,
        ),
        label = "vdex-hero-bg",
    )
    val fgColor = when (state) {
        DesktopSessionState.MissingPermissions -> colors.onErrorContainer
        DesktopSessionState.Running, DesktopSessionState.PausedForAndroid -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    val subColor = fgColor.copy(alpha = 0.8f)

    val iconSymbol = when (state) {
        DesktopSessionState.MissingPermissions -> "gpp_maybe"
        DesktopSessionState.Starting, DesktopSessionState.Stopping -> "sync"
        DesktopSessionState.PausedForAndroid -> "pause_circle"
        DesktopSessionState.Running -> "desktop_windows"
        DesktopSessionState.Stopped -> "power_settings_new"
    }
    val iconBg by animateColorAsState(
        targetValue = when (state) {
            DesktopSessionState.MissingPermissions -> colors.error
            DesktopSessionState.Starting, DesktopSessionState.Stopping -> colors.tertiaryContainer
            DesktopSessionState.PausedForAndroid -> colors.secondaryContainer
            DesktopSessionState.Running -> colors.primary
            DesktopSessionState.Stopped -> colors.surfaceContainerHighest
        },
        label = "vdex-hero-icon-bg",
    )
    val iconFg by animateColorAsState(
        targetValue = when (state) {
            DesktopSessionState.MissingPermissions -> colors.onError
            DesktopSessionState.Starting, DesktopSessionState.Stopping -> colors.onTertiaryContainer
            DesktopSessionState.PausedForAndroid -> colors.onSecondaryContainer
            DesktopSessionState.Running -> colors.onPrimary
            DesktopSessionState.Stopped -> colors.onSurfaceVariant
        },
        label = "vdex-hero-icon-fg",
    )

    @Composable
    fun StateBadge() {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Sym(iconSymbol, iconFg, 28.dp, filled = isActive || state == DesktopSessionState.MissingPermissions)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .background(cardBg)
            .padding(22.dp),
    ) {
        if (maxWidth >= 520.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                StateBadge()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = fgColor)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = subColor)
                    if (isBusy) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
                    }
                }
                actions()
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StateBadge()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, color = fgColor)
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = subColor)
                    }
                }
                actions()
            }
        }
    }
}

@Composable
internal fun ReturnToVdexView(
    detail: String,
    onResume: () -> Unit,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(colors.surfaceContainer)
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VdexLogo(size = 68.dp, tint = colors.primary)
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.primaryContainer)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Sym("bolt", colors.onPrimaryContainer, 16.dp, filled = true)
                Text("Still running in the back", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
            }
            Text("Head back to Vdex", style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
            Text(
                text = detail.ifBlank {
                    "Android popped a dialog up front. Your desktop is still waiting right where you left it."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onResume,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = CircleShape,
            ) {
                Sym("desktop_windows", colors.onPrimary, 20.dp, filled = true)
                Spacer(Modifier.width(10.dp))
                Text("Jump back in", style = MaterialTheme.typography.titleSmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = CircleShape,
                ) {
                    Sym("settings", colors.onSecondaryContainer, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Settings", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = CircleShape,
                ) {
                    Sym("power_settings_new", colors.error, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Stop Vdex", color = colors.error, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun ExperimentalNativeDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Sym("auto_awesome", MaterialTheme.colorScheme.primary, 28.dp, filled = true) },
        title = { Text("Native mode is a bit wild") },
        text = {
            Text(
                "This hands windowing over to Android's own freeform mode. " +
                    "Some apps and popups might act funny compared to regular Vbook."
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text("Try it anyway") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Never mind") }
        },
    )
}
