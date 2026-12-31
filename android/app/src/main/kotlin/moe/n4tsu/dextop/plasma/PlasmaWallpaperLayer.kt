package moe.n4tsu.dextop.plasma

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-bleed native Plasma wallpaper surface backed by [PlasmaWallpaperProvider].
 *
 * Decodes off the main thread at exact display bounds, reuses the cached GPU-backed
 * [androidx.compose.ui.graphics.ImageBitmap] across recompositions, and automatically
 * refreshes when `ACTION_WALLPAPER_CHANGED` fires.
 */
@Composable
internal fun PlasmaWallpaperLayer(
    modifier: Modifier = Modifier,
    dimAlpha: Float = 0f,
    fallbackColor: Color = Color(0xFF0E131D),
    privilegedService: ((String, String) -> Any)? = null,
    onSnapshotChanged: ((PlasmaWallpaperProvider.WallpaperSnapshot) -> Unit)? = null,
) {
    val context = LocalContext.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var changeTick by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<PlasmaWallpaperProvider.WallpaperSnapshot?>(null) }

    DisposableEffect(context) {
        val listener: () -> Unit = { changeTick++ }
        PlasmaWallpaperProvider.registerChangeObserver(context, listener)
        onDispose {
            PlasmaWallpaperProvider.unregisterChangeObserver(listener)
        }
    }

    LaunchedEffect(size, changeTick) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        val cached = PlasmaWallpaperProvider.peekCached(size.width, size.height)
        val loaded = cached ?: withContext(Dispatchers.IO) {
            PlasmaWallpaperProvider.loadBlocking(
                context = context,
                targetWidth = size.width,
                targetHeight = size.height,
                privilegedService = privilegedService,
            )
        }
        snapshot = loaded
        onSnapshotChanged?.invoke(loaded)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(fallbackColor)
            .onSizeChanged { measured ->
                if (measured.width > 0 && measured.height > 0 && measured != size) {
                    size = measured
                }
            },
    ) {
        val current = snapshot
        if (current != null && !current.bitmap.isRecycled) {
            Image(
                bitmap = current.imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {},
            )
        }
        if (dimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha.coerceIn(0f, 0.75f))),
            )
        }
    }
}
