package moe.n4tsu.dextop.plasma

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-threaded asset pre-compilation cache for Vdex.
 *
 * Pre-parses all Material Symbols SVG paths once off the UI thread and
 * rasterizes Android Drawables (including heavy AdaptiveIconDrawables) into
 * GPU-prepared ImageBitmaps on background worker threads so Compose draws
 * icons as a single GPU texture blit instead of re-rasterizing every frame.
 */
internal object VdexAssetCache {
    private val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    private val threadIdx = AtomicInteger(1)
    private val pool = Executors.newFixedThreadPool(workerCount) { r ->
        Thread(r, "VdexAsset-${threadIdx.getAndIncrement()}").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val symbolsPrewarmed = AtomicBoolean(false)

    // Keyed by (identityHashCode(drawable) << 16) | clampedSizePx
    private val iconCache = object : LruCache<Long, ImageBitmap>(256) {}
    private val inFlight = ConcurrentHashMap<Long, Boolean>()

    fun prewarmSymbols() {
        if (!symbolsPrewarmed.compareAndSet(false, true)) return
        val names = MaterialSymbols.allNames().toList()
        if (names.isEmpty()) return
        val chunkSize = ((names.size + workerCount - 1) / workerCount).coerceAtLeast(1)
        names.chunked(chunkSize).forEach { chunk ->
            pool.execute {
                for (name in chunk) {
                    GlyphPainter.symbolPath(name, filled = false)
                    GlyphPainter.symbolPath(name, filled = true)
                }
            }
        }
    }

    fun cacheKey(drawable: Drawable, sizePx: Int): Long {
        val bucket = sizePx.coerceIn(16, 256)
        return (System.identityHashCode(drawable).toLong() shl 16) or (bucket.toLong() and 0xFFFFL)
    }

    fun getCachedIcon(drawable: Drawable, sizePx: Int): ImageBitmap? {
        return iconCache.get(cacheKey(drawable, sizePx))
    }

    fun requestCompileIcon(drawable: Drawable, sizePx: Int, onReady: (() -> Unit)? = null) {
        val bucket = sizePx.coerceIn(16, 256)
        val key = cacheKey(drawable, bucket)
        if (iconCache.get(key) != null) return
        if (inFlight.putIfAbsent(key, true) != null) return
        // Clone constant state when available so background thread never races UI bounds/alpha.
        val workDrawable = runCatching { drawable.constantState?.newDrawable()?.mutate() }.getOrNull() ?: drawable
        pool.execute {
            try {
                val iw = workDrawable.intrinsicWidth
                val ih = workDrawable.intrinsicHeight
                val w: Int
                val h: Int
                if (iw > 0 && ih > 0 && iw != ih) {
                    val scale = minOf(bucket.toFloat() / iw, bucket.toFloat() / ih)
                    w = (iw * scale).toInt().coerceIn(1, bucket)
                    h = (ih * scale).toInt().coerceIn(1, bucket)
                } else {
                    w = bucket
                    h = bucket
                }
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                workDrawable.setBounds(0, 0, w, h)
                workDrawable.alpha = 255
                workDrawable.draw(canvas)
                bmp.prepareToDraw()
                iconCache.put(key, bmp.asImageBitmap())
                if (onReady != null) mainHandler.post(onReady)
            } catch (_: Throwable) {
            } finally {
                inFlight.remove(key)
            }
        }
    }

    fun prewarmDrawables(drawables: List<Drawable?>, sizePx: Int = 96) {
        for (d in drawables) {
            if (d != null) requestCompileIcon(d, sizePx, null)
        }
    }

    fun clearIcons() {
        iconCache.evictAll()
    }
}
