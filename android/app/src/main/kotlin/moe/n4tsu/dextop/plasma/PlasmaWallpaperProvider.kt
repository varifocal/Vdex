package moe.n4tsu.dextop.plasma

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import moe.n4tsu.dextop.RootSuBridge
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Loads, downsamples, caches, and observes the device's actual user-set wallpaper
 * natively for Plasma surfaces.
 *
 * Resolution order:
 * 1. Standard AOSP `WallpaperManager` (`getWallpaperFile(FLAG_SYSTEM)` / `getDrawable()`)
 * 2. Root (`uid 0`) direct copy of `/data/system/users/<uid>/wallpaper` (+ `wallpaper_orig` / lock fallback)
 * 3. Optional privileged `IWallpaperManager` binder fallback (Shizuku non-root mode)
 * 4. Material You tonal gradient derived from `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)`
 */
internal object PlasmaWallpaperProvider {
    private const val TAG = "VdexWallpaper"
    private const val CACHE_FILE_NAME = "plasma_system_wallpaper.bin"
    private const val META_FILE_NAME = "plasma_system_wallpaper.meta"

    enum class Source {
        WALLPAPER_MANAGER,
        ROOT_SYSTEM_FILE,
        PRIVILEGED_BINDER,
        WALLPAPER_COLORS_GRADIENT,
    }

    @Immutable
    data class WallpaperSnapshot(
        val bitmap: Bitmap,
        val imageBitmap: ImageBitmap,
        val source: Source,
        val sourceDetail: String,
        val width: Int,
        val height: Int,
        val generation: Int,
    )

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "VdexWallpaperIO").apply { isDaemon = true }
    }

    private val generation = AtomicInteger(1)
    private val receiverRegistered = AtomicBoolean(false)
    @Volatile private var registeredAppContext: Context? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val cacheLock = Any()
    private var cachedSnapshot: WallpaperSnapshot? = null
    private var cachedWidth = 0
    private var cachedHeight = 0
    private var cachedGen = 0

    @Suppress("DEPRECATION")
    private val wallpaperChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_WALLPAPER_CHANGED) return
            invalidate()
            moe.n4tsu.dextop.plasma.root.RootPlasmaTheme.invalidateCache()
            listeners.forEach { listener -> runCatching { listener() } }
        }
    }

    @Suppress("DEPRECATION")
    fun registerChangeObserver(context: Context, onChanged: () -> Unit) {
        if (!listeners.contains(onChanged)) {
            listeners.add(onChanged)
        }
        if (receiverRegistered.compareAndSet(false, true)) {
            val appCtx = context.applicationContext
            val filter = IntentFilter(Intent.ACTION_WALLPAPER_CHANGED)
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(wallpaperChangedReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    appCtx.registerReceiver(wallpaperChangedReceiver, filter)
                }
                registeredAppContext = appCtx
            }.onFailure {
                receiverRegistered.set(false)
                Log.w(TAG, "failed to register ACTION_WALLPAPER_CHANGED receiver: ${it.message}")
            }
        }
    }

    fun unregisterChangeObserver(onChanged: () -> Unit) {
        listeners.remove(onChanged)
        if (listeners.isEmpty() && receiverRegistered.compareAndSet(true, false)) {
            registeredAppContext?.let { ctx ->
                runCatching { ctx.unregisterReceiver(wallpaperChangedReceiver) }
            }
            registeredAppContext = null
        }
    }

    /** Bumps generation so the next load refreshes from disk/system. */
    fun invalidate() {
        generation.incrementAndGet()
        synchronized(cacheLock) {
            cachedGen = 0
        }
    }

    /** Returns an already-cached snapshot matching [targetWidth] x [targetHeight], or null. */
    fun peekCached(targetWidth: Int, targetHeight: Int): WallpaperSnapshot? {
        val gen = generation.get()
        synchronized(cacheLock) {
            val snap = cachedSnapshot
            if (snap != null && !snap.bitmap.isRecycled &&
                cachedGen == gen && cachedWidth == targetWidth && cachedHeight == targetHeight
            ) {
                return snap
            }
        }
        return null
    }

    /** Loads the wallpaper asynchronously off the main thread and delivers it via [onReady]. */
    fun loadAsync(
        context: Context,
        targetWidth: Int,
        targetHeight: Int,
        privilegedService: ((String, String) -> Any)? = null,
        onReady: (WallpaperSnapshot) -> Unit,
    ) {
        val w = targetWidth.coerceAtLeast(64)
        val h = targetHeight.coerceAtLeast(64)
        peekCached(w, h)?.let { cached ->
            onReady(cached)
            return
        }
        val appCtx = context.applicationContext
        ioExecutor.execute {
            runCatching {
                val snapshot = loadBlocking(appCtx, w, h, privilegedService)
                onReady(snapshot)
            }.onFailure {
                Log.w(TAG, "wallpaper async load failed: ${it.message}")
            }
        }
    }

    /** Synchronous off-main-thread decode + center-crop + cache update. */
    fun loadBlocking(
        context: Context,
        targetWidth: Int,
        targetHeight: Int,
        privilegedService: ((String, String) -> Any)? = null,
    ): WallpaperSnapshot {
        val w = targetWidth.coerceAtLeast(64)
        val h = targetHeight.coerceAtLeast(64)
        peekCached(w, h)?.let { return it }

        val gen = generation.get()
        val appCtx = context.applicationContext

        val decoded: Triple<Bitmap, Source, String>? =
            tryLoadFromWallpaperManager(appCtx, w, h)
                ?: tryLoadViaRoot(appCtx, w, h)
                ?: tryLoadViaPrivilegedBinder(privilegedService, w, h)

        val (finalBitmap, source, detail) = if (decoded != null) {
            val cropped = centerCropExact(decoded.first, w, h)
            if (cropped !== decoded.first && !decoded.first.isRecycled) {
                decoded.first.recycle()
            }
            Triple(promoteHardwareBitmap(cropped), decoded.second, decoded.third)
        } else {
            val gradient = renderMaterialYouFallback(appCtx, w, h)
            Triple(promoteHardwareBitmap(gradient), Source.WALLPAPER_COLORS_GRADIENT, "WallpaperColors")
        }

        val snapshot = WallpaperSnapshot(
            bitmap = finalBitmap,
            imageBitmap = finalBitmap.asImageBitmap(),
            source = source,
            sourceDetail = detail,
            width = finalBitmap.width,
            height = finalBitmap.height,
            generation = gen,
        )

        synchronized(cacheLock) {
            cachedSnapshot = snapshot
            cachedWidth = w
            cachedHeight = h
            cachedGen = gen
        }
        return snapshot
    }

    /** Power-of-two downsampling factor keeping decoded size >= requested bounds. */
    internal fun computeInSampleSize(srcWidth: Int, srcHeight: Int, reqWidth: Int, reqHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var sample = 1
        while ((srcWidth / (sample * 2)) >= reqWidth && (srcHeight / (sample * 2)) >= reqHeight) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    /** Scales and center-crops [source] to exact [targetWidth] x [targetHeight] in one pass. */
    internal fun centerCropExact(source: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        if (source.width == targetWidth && source.height == targetHeight) return source
        val scale = maxOf(targetWidth / source.width.toFloat(), targetHeight / source.height.toFloat())
        val cropW = (targetWidth / scale).roundToInt().coerceIn(1, source.width)
        val cropH = (targetHeight / scale).roundToInt().coerceIn(1, source.height)
        val left = ((source.width - cropW) / 2).coerceAtLeast(0)
        val top = ((source.height - cropH) / 2).coerceAtLeast(0)
        val out = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(
            source,
            Rect(left, top, left + cropW, top + cropH),
            Rect(0, 0, targetWidth, targetHeight),
            paint,
        )
        return out
    }

    /** Moves immutable wallpaper bitmaps into GPU hardware memory on API 28+ to drop CPU heap copy. */
    private fun promoteHardwareBitmap(bitmap: Bitmap): Bitmap {
        if (Build.VERSION.SDK_INT < 28 || bitmap.config == Bitmap.Config.HARDWARE) return bitmap
        val hw = runCatching { bitmap.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return bitmap
        if (hw !== bitmap && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return hw
    }

    private fun decodeFileSampled(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun decodeBytesSampled(bytes: ByteArray, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    @Suppress("MissingPermission")
    private fun tryLoadFromWallpaperManager(
        context: Context,
        reqWidth: Int,
        reqHeight: Int,
    ): Triple<Bitmap, Source, String>? = runCatching {
        val wm = WallpaperManager.getInstance(context)
        // Skip static file read if a live wallpaper service is actively set.
        if (wm.wallpaperInfo != null) return@runCatching null

        wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)?.use { pfd ->
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            decodeBytesSampled(bytes, reqWidth, reqHeight)?.let { bmp ->
                return@runCatching Triple(bmp, Source.WALLPAPER_MANAGER, "WallpaperManager.getWallpaperFile")
            }
        }

        val drawable = wm.drawable
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            val copy = drawable.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            return@runCatching Triple(copy, Source.WALLPAPER_MANAGER, "WallpaperManager.getDrawable")
        }
        null
    }.getOrNull()

    private fun tryLoadViaRoot(
        context: Context,
        reqWidth: Int,
        reqHeight: Int,
    ): Triple<Bitmap, Source, String>? {
        if (!RootSuBridge.isRootGranted() && !RootSuBridge.isSuModeEnabled(context)) {
            return null
        }
        val userId = Process.myUid() / 100_000
        val uid = Process.myUid()
        val cacheFile = File(context.noBackupFilesDir, CACHE_FILE_NAME)
        val metaFile = File(context.noBackupFilesDir, META_FILE_NAME)
        val prevMeta = runCatching { metaFile.readText().trim() }.getOrDefault("")

        val candidates = listOf(
            "/data/system/users/$userId/wallpaper",
            "/data/system/users/$userId/wallpaper_orig",
            "/data/system/users/$userId/wallpaper_lock_images/wallpaper_lock",
        )
        val qDest = RootSuBridge.shellQuote(cacheFile.absolutePath)
        val qPrev = RootSuBridge.shellQuote(prevMeta)

        // Single su invocation: pick first non-empty wallpaper file, compare mtime+size, copy only if changed.
        val script = buildString {
            appendLine("src=''")
            for (c in candidates) {
                appendLine("if [ -z \"\$src\" ] && [ -s '$c' ]; then src='$c'; fi")
            }
            appendLine("if [ -z \"\$src\" ]; then echo 'NONE'; exit 0; fi")
            appendLine("sig=\"\$(stat -c '%s:%Y' \"\$src\" 2>/dev/null || ls -l \"\$src\"):\$src\"")
            appendLine("if [ \"\$sig\" != $qPrev ] || [ ! -s $qDest ]; then")
            appendLine("  cp -f \"\$src\" $qDest.tmp && chown $uid:$uid $qDest.tmp && chmod 600 $qDest.tmp && mv -f $qDest.tmp $qDest")
            appendLine("fi")
            appendLine("printf 'OK|%s|%s\\n' \"\$src\" \"\$sig\"")
        }

        val res = RootSuBridge.executeScript(script, timeoutSeconds = 6L)
        if (res.succeeded) {
            val line = res.output.lineSequence().firstOrNull { it.startsWith("OK|") }
            if (line != null) {
                val parts = line.split('|', limit = 3)
                val srcPath = parts.getOrNull(1).orEmpty()
                val sig = parts.getOrNull(2).orEmpty()
                if (sig.isNotEmpty() && sig != prevMeta) {
                    runCatching { metaFile.writeText(sig) }
                }
                val bmp = decodeFileSampled(cacheFile, reqWidth, reqHeight)
                if (bmp != null) {
                    return Triple(bmp, Source.ROOT_SYSTEM_FILE, srcPath)
                }
            }
        }

        // Reuse previously synced private cache when root IPC is temporarily unavailable.
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            val bmp = decodeFileSampled(cacheFile, reqWidth, reqHeight)
            if (bmp != null) {
                val cachedSource = prevMeta.substringAfterLast(':', cacheFile.name)
                return Triple(bmp, Source.ROOT_SYSTEM_FILE, cachedSource)
            }
        }
        return null
    }

    private fun tryLoadViaPrivilegedBinder(
        privilegedService: ((String, String) -> Any)?,
        reqWidth: Int,
        reqHeight: Int,
    ): Triple<Bitmap, Source, String>? {
        if (privilegedService == null) return null
        return runCatching {
            val service = privilegedService("wallpaper", "android.app.IWallpaperManager")
            val method = service.javaClass.methods.firstOrNull { it.name == "getWallpaperWithFeature" }
                ?: service.javaClass.methods.first { it.name == "getWallpaper" }
            var strings = 0
            var ints = 0
            val userId = Process.myUserHandle().hashCode()
            val args = method.parameterTypes.map { type ->
                when (type) {
                    String::class.java -> if (strings++ == 0) "com.android.shell" else null
                    Int::class.javaPrimitiveType -> if (ints++ == 0) WallpaperManager.FLAG_SYSTEM else userId
                    Boolean::class.javaPrimitiveType -> true
                    android.os.Bundle::class.java -> android.os.Bundle()
                    else -> null
                }
            }
            val pfd = method.invoke(service, *args.toTypedArray()) as? ParcelFileDescriptor ?: return@runCatching null
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            val bmp = decodeBytesSampled(bytes, reqWidth, reqHeight) ?: return@runCatching null
            Triple(bmp, Source.PRIVILEGED_BINDER, "IWallpaperManager")
        }.getOrNull()
    }

    private fun renderMaterialYouFallback(context: Context, width: Int, height: Int): Bitmap {
        val colors: WallpaperColors? = runCatching {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        }.getOrNull()

        val c0 = colors?.primaryColor?.toArgb() ?: 0xFF1A2233.toInt()
        val c1 = colors?.secondaryColor?.toArgb() ?: 0xFF111827.toInt()
        val c2 = colors?.tertiaryColor?.toArgb() ?: 0xFF0B1020.toInt()

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(c0, c1, c2),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bmp
    }
}
