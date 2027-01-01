@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.n4tsu.dextop.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.n4tsu.dextop.HyperGameModeController
import moe.n4tsu.dextop.plasma.Sym

/**
 * Standalone Root-only Hyper Game Mode section rendered inside Extras when SU mode is active.
 */
@Composable
internal fun HyperGameModeSection(
    context: Context,
    onStatusMessage: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }
    var launching by remember { mutableStateOf(false) }
    var pendingApp by remember { mutableStateOf<HyperGameModeController.LaunchableApp?>(null) }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Sym("sports_esports", colors.onPrimaryContainer, 22.dp, filled = true)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hyper Game Mode",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Root-only single-app lockdown for peak game performance",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceContainer)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BulletSpec("Culls all desktop and SystemUI chrome (zero overlays, zero bars, zero blur)")
                BulletSpec("Blocks calls, rings, and heads-up banners while keeping audio, networking, and Google Sign-In active")
                BulletSpec("Stops Play Store and background apps, drops kernel caches, and locks CPU/GPU/Hz for performance")
                BulletSpec("Direct touch-only fullscreen launch; exit exclusively via Power + Vol Up + Vol Down x3")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (launching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Optimizing and launching...",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    Button(
                        onClick = { showPicker = true },
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Sym("play_arrow", colors.onPrimary, 18.dp, filled = true)
                        Spacer(Modifier.width(8.dp))
                        Text("Pick Game / App")
                    }
                }
            }
        }
    }

    if (showPicker) {
        HyperGamePickerDialog(
            context = context,
            onDismiss = { showPicker = false },
            onSelect = { chosen ->
                showPicker = false
                pendingApp = chosen
            },
        )
    }

    val confirmTarget = pendingApp
    if (confirmTarget != null) {
        AlertDialog(
            onDismissRequest = { if (!launching) pendingApp = null },
            title = { Text("Launch ${confirmTarget.label}?") },
            text = {
                Text(
                    "Vdex will stop background apps (including Play Store), mute calls and alerts, " +
                        "cull all Android UI, boost CPU/GPU/refresh rate, and launch only ${confirmTarget.label} " +
                        "fullscreen.\n\nTo exit and restore Android UI, press Power + Volume Up + Volume Down 3 times.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingApp = null
                        launching = true
                        onStatusMessage("Arming exit daemon and optimizing system for ${confirmTarget.label}...")
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                HyperGameModeController.engage(
                                    context = context,
                                    targetPackage = confirmTarget.packageName,
                                    component = confirmTarget.component,
                                )
                            }
                            launching = false
                            onStatusMessage(result.message)
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text("Launch")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingApp = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun BulletSpec(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun HyperGamePickerDialog(
    context: Context,
    onDismiss: () -> Unit,
    onSelect: (HyperGameModeController.LaunchableApp) -> Unit,
) {
    var apps by remember { mutableStateOf<List<HyperGameModeController.LaunchableApp>?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            HyperGameModeController.loadLaunchableApps(context)
        }
    }

    val filtered = remember(apps, query) {
        val list = apps.orEmpty()
        val q = query.trim().lowercase()
        if (q.isEmpty()) list
        else list.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose one app to launch") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search games or apps") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
                if (apps == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No matching apps found",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(filtered, key = { it.packageName }) { app ->
                            HyperGameAppRow(app = app, onClick = { onSelect(app) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(18.dp)) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun HyperGameAppRow(
    app: HyperGameModeController.LaunchableApp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val iconBitmap = remember(app.packageName) {
        app.icon?.let { drawableToBitmap(it, 72) }?.asImageBitmap()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap,
                contentDescription = app.label,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Sym("apps", colors.onSurfaceVariant, 20.dp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (app.isGame) {
                    Text(
                        text = "GAME",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.primaryContainer)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? = runCatching {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    bmp
}.getOrNull()
