package app.greenscale

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.Random
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Calques posés au-dessus de tout (barres système comprises), AVANT le gris et l'ambre d'Android :
 * - calque fixe : luminosité, lueur des noirs, lignes de balayage ;
 * - bande de balayage : une fine fenêtre qui descend l'écran en boucle (seule sa position change) ;
 * - scintillement : un voile noir dont l'opacité varie très légèrement.
 * L'animation tourne à ~30 images/s et s'arrête quand l'écran est éteint.
 * Protection OLED : les lignes de balayage se décalent d'un pixel toutes les 15 s, pour que
 * chaque rangée de pixels soit assombrie le même temps que les autres (usure uniforme).
 */
class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set

        private const val FRAME_NS = 33_000_000L // ~30 images par seconde
        private const val SHIFT_MS = 15_000L // décalage anti-marquage des lignes
    }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    private var overlay: CrtView? = null
    private var band: View? = null
    private var bandLp: WindowManager.LayoutParams? = null
    private var flicker: View? = null

    private var side = 0
    private var animating = false
    private var screenOn = true
    private var startTime = 0L
    private var lastFrame = 0L
    private var rollPeriodNs = 8_000_000_000L
    private var flickerMax = 0f
    private val random = Random()
    private val handler = Handler(Looper.getMainLooper())
    private var shifting = false

    private val shiftTask = object : Runnable {
        override fun run() {
            if (!shifting) return
            overlay?.shift()
            handler.postDelayed(this, SHIFT_MS)
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!animating) return
            if (frameTimeNanos - lastFrame >= FRAME_NS) {
                lastFrame = frameTimeNanos
                step(frameTimeNanos)
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOn = intent.action != Intent.ACTION_SCREEN_OFF
            updateAnimation()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
        runCatching { Filter.applySystem(this) }
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        removeAll()
        runCatching { unregisterReceiver(screenReceiver) }
        instance = null
    }

    /** Applique l'état et les réglages courants. */
    fun refresh() {
        if (!Prefs.isActive(this)) {
            removeAll()
            return
        }
        side = screenSide()
        val view = overlay ?: CrtView(this).also {
            overlay = it
            wm.addView(it, params(side, side))
        }
        view.configure(
            white = Prefs.white(this) / 100f,
            black = Prefs.black(this) / 100f,
            scanlines = Prefs.scanlines(this) / 100f
        )
        updateAnimation()
    }

    // ---------- Animation ----------

    private fun updateAnimation() {
        val active = Prefs.isActive(this)
        val wantBand = active && Prefs.roll(this) && Prefs.rollIntensity(this) > 0
        val wantFlicker = active && Prefs.flicker(this) > 0

        if (wantBand) {
            val h = max(2, (side * Prefs.rollSize(this) / 100f).roundToInt())
            val a = (Prefs.rollIntensity(this) / 100f * 255).roundToInt()
            val glow = Color.argb(a, 255, 255, 255)
            val drawable = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, glow, Color.TRANSPARENT)
            )
            if (band == null) {
                val lp = params(side, h).apply { y = -h }
                val v = View(this)
                band = v
                bandLp = lp
                wm.addView(v, lp)
            } else {
                bandLp?.let { lp ->
                    if (lp.height != h || lp.width != side) {
                        lp.width = side
                        lp.height = h
                        band?.let { b -> runCatching { wm.updateViewLayout(b, lp) } }
                    }
                }
            }
            band?.background = drawable
        } else {
            removeBand()
        }

        if (wantFlicker) {
            if (flicker == null) {
                val v = View(this).apply {
                    setBackgroundColor(Color.BLACK)
                    alpha = 0f
                }
                flicker = v
                wm.addView(v, params(side, side))
            }
        } else {
            removeFlicker()
        }

        rollPeriodNs = Prefs.rollSpeed(this) * 1_000_000_000L
        flickerMax = Prefs.flicker(this) / 100f

        val shouldRun = (wantBand || wantFlicker) && screenOn
        if (shouldRun && !animating) {
            animating = true
            if (startTime == 0L) startTime = System.nanoTime()
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else if (!shouldRun) {
            animating = false
        }

        val shouldShift = active && screenOn && Prefs.scanlines(this) > 0
        if (shouldShift && !shifting) {
            shifting = true
            handler.postDelayed(shiftTask, SHIFT_MS)
        } else if (!shouldShift && shifting) {
            shifting = false
            handler.removeCallbacks(shiftTask)
        }
    }

    private fun step(now: Long) {
        val b = band
        val lp = bandLp
        if (b != null && lp != null && rollPeriodNs > 0) {
            val travel = side + lp.height
            val phase = ((now - startTime) % rollPeriodNs).toFloat() / rollPeriodNs
            lp.y = (phase * travel).toInt() - lp.height
            runCatching { wm.updateViewLayout(b, lp) }
        }
        flicker?.alpha = random.nextFloat() * flickerMax
    }

    // ---------- Fenêtres ----------

    private fun removeBand() {
        band?.let { runCatching { wm.removeView(it) } }
        band = null
        bandLp = null
    }

    private fun removeFlicker() {
        flicker?.let { runCatching { wm.removeView(it) } }
        flicker = null
    }

    private fun removeAll() {
        animating = false
        shifting = false
        handler.removeCallbacks(shiftTask)
        removeBand()
        removeFlicker()
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
    }

    private fun params(width: Int, height: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            width,
            height,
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

    /** Plus grand côté de l'écran : les calques carrés couvrent aussi le mode paysage. */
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
    private val step = lineHeight * 3
    private var offset = 0

    /** Décale le motif d'un pixel ; après « step » décalages, chaque rangée a été sombre autant que les autres. */
    fun shift() {
        offset = (offset + 1) % step
        invalidate()
    }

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
            val w = width.toFloat()
            var y = offset - step
            while (y < height) {
                canvas.drawRect(0f, y.toFloat(), w, (y + lineHeight).toFloat(), paint)
                y += step
            }
        }
    }
}
