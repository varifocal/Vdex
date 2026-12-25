package moe.n4tsu.dextop.plasma

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import moe.n4tsu.dextop.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-threaded asset, animation-curve, and display-geometry pre-compilation cache for Vdex.
 *
 * Pre-compiles once on First-Time Setup (and automatically on Start if the target resolution
 * changed or hasn't been compiled yet):
 * - All 177 Material Symbols outline + filled SVG paths.
 * - All installed launcher app icons rasterized & GPU-uploaded (`prepareToDraw()`) for the
 *   exact display density.
 * - Pre-baked 256-sample easing LUTs (EmphasizedDecelerate / EmphasizedAccelerate / StandardDecelerate),
 *   pre-computed wave cosine LUT, and exact snap-zone geometry for the target display size.
 */
internal object VdexAssetCache {
    private const val PREFS = "vdex_precompile_cache"
    private const val KEY_SIGNATURE = "compiled_signature"

    internal data class CompiledDisplayProfile(
        val widthPx: Int,
        val heightPx: Int,
        val densityDpi: Int,
        val density: Float,
        val iconBucketPx: Int,
        val emphasizedDecelerateLut: FloatArray,
        val emphasizedAccelerateLut: FloatArray,
        val standardDecelerateLut: FloatArray,
        val waveCosLut: FloatArray,
        val leftHalf: Rect,
        val rightHalf: Rect,
        val topLeftQuad: Rect,
        val topRightQuad: Rect,
        val bottomLeftQuad: Rect,
        val bottomRightQuad: Rect,
    )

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
    // 16 MB byte-accounted icon cache (in KB) so large buckets cannot balloon RAM.
    private val iconCache = object : LruCache<Long, ImageBitmap>(16 * 1024) {
        override fun sizeOf(key: Long, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)
    }

    /** O(1) cosine lookup backed by the pre-compiled wave LUT (falls back to Math.cos before init). */
    fun lookupWaveCos(fraction: Float): Float {
        val lut = displayProfile?.waveCosLut ?: return kotlin.math.cos(fraction * (2.0 * kotlin.math.PI)).toFloat()
        val norm = ((fraction % 1f) + 1f) % 1f
        val idx = (norm * lut.size).toInt().coerceIn(0, lut.lastIndex)
        return lut[idx]
    }
    private val inFlight = ConcurrentHashMap<Long, Boolean>()

    @Volatile
    var displayProfile: CompiledDisplayProfile? = null
        private set

    @Volatile
    private var activeSignature: String? = null

    fun signatureFor(widthPx: Int, heightPx: Int, densityDpi: Int): String =
        "${BuildConfig.VERSION_CODE}:${widthPx}x${heightPx}@${densityDpi}"

    fun isCompiledFor(widthPx: Int, heightPx: Int, densityDpi: Int): Boolean {
        val sig = signatureFor(widthPx, heightPx, densityDpi)
        return activeSignature == sig && displayProfile != null && symbolsPrewarmed.get()
    }

    fun hasPersistedCompile(context: Context, widthPx: Int, heightPx: Int, densityDpi: Int): Boolean {
        val sig = signatureFor(widthPx, heightPx, densityDpi)
        val saved = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SIGNATURE, null)
        return saved == sig
    }

    /**
     * Pre-compiles all vector symbols, launcher icons, animation easing LUTs, and snap-zone
     * geometry for the exact target display size. Safe to call from a background thread (blocks
     * until parallel workers finish, capped at a tight timeout so startup never hangs).
     */
    fun precompileAllBlocking(
        context: Context,
        widthPx: Int,
        heightPx: Int,
        densityDpi: Int,
        onStatus: ((String) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val density = (densityDpi / 160f).coerceIn(0.75f, 4f)
        val iconBucket = (48f * density).toInt().coerceIn(48, 128)
        val sig = signatureFor(widthPx, heightPx, densityDpi)

        onStatus?.invoke("Pre-computing animation curves & geometry (${widthPx}x${heightPx})...")
        val lutSize = 256
        val emphDecel = FloatArray(lutSize + 1) { i -> AospEasings.EmphasizedDecelerate.transform(i / lutSize.toFloat()) }
        val emphAccel = FloatArray(lutSize + 1) { i -> AospEasings.EmphasizedAccelerate.transform(i / lutSize.toFloat()) }
        val stdDecel = FloatArray(lutSize + 1) { i -> AospEasings.StandardDecelerate.transform(i / lutSize.toFloat()) }
        val waveLut = FloatArray(256) { i -> kotlin.math.cos((i / 256.0) * 2.0 * kotlin.math.PI).toFloat() }

        val dockReservePx = (56f * density).toInt()
        val usableH = (heightPx - dockReservePx).coerceAtLeast(240)
        val halfW = widthPx / 2
        val halfH = usableH / 2
        displayProfile = CompiledDisplayProfile(
            widthPx = widthPx,
            heightPx = heightPx,
            densityDpi = densityDpi,
            density = density,
            iconBucketPx = iconBucket,
            emphasizedDecelerateLut = emphDecel,
            emphasizedAccelerateLut = emphAccel,
            standardDecelerateLut = stdDecel,
            waveCosLut = waveLut,
            leftHalf = Rect(0, 0, halfW, usableH),
            rightHalf = Rect(halfW, 0, widthPx, usableH),
            topLeftQuad = Rect(0, 0, halfW, halfH),
            topRightQuad = Rect(halfW, 0, widthPx, halfH),
            bottomLeftQuad = Rect(0, halfH, halfW, usableH),
            bottomRightQuad = Rect(halfW, halfH, widthPx, usableH),
        )

        onStatus?.invoke("Compiling Material Symbols & app icons...")
        val names = MaterialSymbols.allNames().toList()
        val symChunks = if (!symbolsPrewarmed.get() && names.isNotEmpty()) {
            val cs = ((names.size + workerCount - 1) / workerCount).coerceAtLeast(1)
            names.chunked(cs)
        } else emptyList()

        // Gather launcher app icons to pre-rasterize at the exact display icon bucket.
        val launcherDrawables = runCatching {
            val pm = appCtx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0).take(64).mapNotNull { ri ->
                runCatching { ri.loadIcon(pm) }.getOrNull()
            }
        }.getOrDefault(emptyList())
        val iconChunks = if (launcherDrawables.isNotEmpty()) {
            val cs = ((launcherDrawables.size + workerCount - 1) / workerCount).coerceAtLeast(1)
            launcherDrawables.chunked(cs)
        } else emptyList()

        val latch = CountDownLatch(symChunks.size + iconChunks.size)
        symChunks.forEach { chunk ->
            pool.execute {
                try {
                    for (name in chunk) {
                        GlyphPainter.symbolPath(name, filled = false)
                        GlyphPainter.symbolPath(name, filled = true)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        iconChunks.forEach { chunk ->
            pool.execute {
                try {
                    for (d in chunk) {
                        compileIconSync(d, iconBucket)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        runCatching { latch.await(4500L, TimeUnit.MILLISECONDS) }
        symbolsPrewarmed.set(true)
        activeSignature = sig
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SIGNATURE, sig).apply()
    }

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

    private fun compileIconSync(drawable: Drawable, sizePx: Int): Boolean {
        val bucket = sizePx.coerceIn(16, 256)
        val key = cacheKey(drawable, bucket)
        if (iconCache.get(key) != null) return true
        val workDrawable = runCatching { drawable.constantState?.newDrawable()?.mutate() }.getOrNull() ?: drawable
        return runCatching {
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
            true
        }.getOrDefault(false)
    }

    fun requestCompileIcon(drawable: Drawable, sizePx: Int, onReady: (() -> Unit)? = null) {
        val bucket = sizePx.coerceIn(16, 256)
        val key = cacheKey(drawable, bucket)
        if (iconCache.get(key) != null) return
        if (inFlight.putIfAbsent(key, true) != null) return
        pool.execute {
            try {
                if (compileIconSync(drawable, bucket) && onReady != null) {
                    mainHandler.post(onReady)
                }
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
