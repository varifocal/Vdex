package moe.n4tsu.dextop

import android.content.Context
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Fullscreen black cleaning splash shown during Hyper Game Mode preparation.
 *
 * Displays `assets/levy_cleaning.gif` centered inside an 80% viewport box with
 * `"cleaning up unnecessary shit...."` near the bottom, then removes itself cleanly
 * as soon as cleanup completes and the target game launches.
 */
internal object HyperGameCleaningSplash {
    private const val TAG = "VdexHyperSplash"
    private const val ASSET_NAME = "levy_cleaning.gif"
    private const val CAPTION = "cleaning up unnecessary shit...."

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var rootView: View? = null

    @Volatile
    private var animatedDrawable: AnimatedImageDrawable? = null

    @Volatile
    private var wmRef: WindowManager? = null

    fun show(context: Context) {
        val appCtx = context.applicationContext
        mainHandler.post {
            if (rootView != null) return@post
            val wm = appCtx.getSystemService(WindowManager::class.java) ?: return@post
            val dm = appCtx.resources.displayMetrics
            val boxW = (dm.widthPixels * 0.80f).roundToInt().coerceAtLeast(1)
            val boxH = (dm.heightPixels * 0.80f).roundToInt().coerceAtLeast(1)

            val container = FrameLayout(appCtx).apply {
                setBackgroundColor(Color.BLACK)
                isClickable = true
                isFocusable = false
            }

            val gifView = ImageView(appCtx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            if (Build.VERSION.SDK_INT >= 28) {
                runCatching {
                    val source = ImageDecoder.createSource(appCtx.assets, ASSET_NAME)
                    val drawable = ImageDecoder.decodeDrawable(source)
                    gifView.setImageDrawable(drawable)
                    if (drawable is AnimatedImageDrawable) {
                        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        drawable.start()
                        animatedDrawable = drawable
                    }
                }.onFailure {
                    Log.w(TAG, "failed to decode $ASSET_NAME: ${it.message}")
                }
            }
            val gifLp = FrameLayout.LayoutParams(boxW, boxH, Gravity.CENTER)
            container.addView(gifView, gifLp)

            val caption = TextView(appCtx).apply {
                text = CAPTION
                setTextColor(Color.rgb(236, 240, 248))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                gravity = Gravity.CENTER
                letterSpacing = 0.03f
                setPadding(
                    (16f * dm.density).roundToInt(),
                    (8f * dm.density).roundToInt(),
                    (16f * dm.density).roundToInt(),
                    (8f * dm.density).roundToInt(),
                )
            }
            val captionLp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = (34f * dm.density).roundToInt()
            }
            container.addView(caption, captionLp)

            val type = if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                title = "VdexHyperCleaningSplash"
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }

            runCatching {
                wm.addView(container, params)
                if (Build.VERSION.SDK_INT >= 30) {
                    container.windowInsetsController?.let { ctrl ->
                        ctrl.systemBarsBehavior =
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    }
                }
                rootView = container
                wmRef = wm
            }.onFailure {
                animatedDrawable?.stop()
                animatedDrawable = null
                Log.w(TAG, "failed to show cleaning splash: ${it.message}")
            }
        }
    }

    fun dismiss() {
        mainHandler.post {
            val view = rootView ?: return@post
            rootView = null
            val wm = wmRef
            wmRef = null
            runCatching { animatedDrawable?.stop() }
            animatedDrawable = null
            if (wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
        }
    }
}
