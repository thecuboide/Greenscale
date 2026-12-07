package app.greenscale

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Calque posé au-dessus de tout (barres système comprises), AVANT le gris et l'ambre d'Android :
 * il règle la luminosité, la lueur des noirs et dessine les lignes de balayage.
 * Les appuis le traversent, et le service redémarre seul après un reboot.
 */
class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set
    }

    private var overlay: CrtView? = null
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching { Filter.applySystem(this) }
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlay()
        instance = null
        super.onDestroy()
    }

    fun refresh() {
        if (!Prefs.isActive(this)) {
            removeOverlay()
            return
        }
        val view = overlay ?: CrtView(this).also {
            overlay = it
            wm.addView(it, params())
        }
        view.configure(
            white = Prefs.white(this) / 100f,
            black = Prefs.black(this) / 100f,
            scanlines = Prefs.scanlines(this) / 100f
        )
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
    }

    private fun params(): WindowManager.LayoutParams {
        // Carré du plus grand côté de l'écran : couvre aussi le mode paysage.
        val side = screenSide()
        val lp = WindowManager.LayoutParams(
            side,
            side,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 0
        lp.y = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return lp
    }

    private fun screenSide(): Int {
        val size = Point()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            size.set(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            size.set(dm.widthPixels, dm.heightPixels)
        }
        return max(size.x, size.y)
    }
}

/**
 * Un voile gris uniforme de niveau v et d'opacité a transforme chaque pixel x en
 * (1 - a)·x + a·v. Pour obtenir noir → B et blanc → W : a = 1 - (W - B), v = B / a.
 */
class CrtView(context: Context) : View(context) {

    private var fill = Color.TRANSPARENT
    private var lineColor = Color.TRANSPARENT
    private val paint = Paint()
    private val lineHeight = max(1, context.resources.displayMetrics.density.roundToInt())

    fun configure(white: Float, black: Float, scanlines: Float) {
        val w = white.coerceIn(0.1f, 1f)
        val b = black.coerceIn(0f, w - 0.05f)
        val a = (1f - (w - b)).coerceIn(0f, 1f)
        val v = if (a > 0f) (b / a).coerceIn(0f, 1f) else 0f
        val g = (v * 255).roundToInt()
        fill = Color.argb((a * 255).roundToInt(), g, g, g)
        lineColor = Color.argb((scanlines.coerceIn(0f, 1f) * 255).roundToInt(), 0, 0, 0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(fill)
        if (Color.alpha(lineColor) > 0) {
            paint.color = lineColor
            val step = lineHeight * 3
            val w = width.toFloat()
            var y = 0
            while (y < height) {
                canvas.drawRect(0f, y.toFloat(), w, (y + lineHeight).toFloat(), paint)
                y += step
            }
        }
    }
}
