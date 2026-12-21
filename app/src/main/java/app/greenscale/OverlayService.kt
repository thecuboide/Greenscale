package app.greenscale

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RadialGradient
import android.graphics.Shader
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Service d'accessibilité de Greenscale :
 * - calques posés au-dessus de tout, AVANT la couleur d'Android : luminosité, noirs, lignes,
 *   masque de phosphore, vignettage, grain, bande de balayage, scintillement, allumage CRT ;
 * - exceptions par app : il voit l'app au premier plan et coupe la couleur si besoin.
 * Les animations s'arrêtent écran éteint. Les lignes se décalent d'un pixel toutes les 15 s
 * (usure uniforme des pixels).
 */
class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set

        private const val FRAME_NS = 33_000_000L // ~30 images par seconde
        private const val SHIFT_MS = 15_000L     // décalage des lignes
        private const val GRAIN_MS = 200L        // renouvellement du grain
        private const val CRT_ON_MS = 450L       // durée de l'allumage CRT
    }

    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val handler = Handler(Looper.getMainLooper())
    private val random = Random()

    private var overlay: CrtView? = null
    private var grain: GrainView? = null
    private var band: View? = null
    private var bandLp: WindowManager.LayoutParams? = null
    private var flicker: View? = null
    private var crtOn: CrtOnView? = null
    private var crtAnimator: ValueAnimator? = null

    private var side = 0
    private var screenW = 0
    private var screenH = 0
    private var animating = false
    private var screenOn = true
    private var startTime = 0L
    private var lastFrame = 0L
    private var rollPeriodNs = 8_000_000_000L
    private var flickerMax = 0f
    private var shifting = false
    private var graining = false
    private var foregroundPkg: String? = null
    private var lastInSchedule: Boolean? = null

    private val shiftTask = object : Runnable {
        override fun run() {
            if (!shifting) return
            overlay?.shift()
            handler.postDelayed(this, SHIFT_MS)
        }
    }

    private val grainTask = object : Runnable {
        override fun run() {
            if (!graining) return
            grain?.jitter()
            handler.postDelayed(this, GRAIN_MS)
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
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    updateAnimation()
                    prepareCrtOn()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    checkSchedule(force = true)
                    updateAnimation()
                    playCrtOn()
                }
                Intent.ACTION_USER_PRESENT -> playCrtOn() // filet de sécurité
                // Chaque minute (écran allumé) et à chaque changement d'heure : plage horaire.
                Intent.ACTION_TIME_TICK -> checkSchedule(force = false)
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> checkSchedule(force = true)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
        runCatching { Filter.applySystem(this) }
        refresh()
    }

    // ---------- Exceptions par app ----------

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // Filet de sécurité : si l'écran noir d'allumage est resté en place, on le lance.
        if (crtOn != null && crtAnimator == null && screenOn) playCrtOn()
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (pkg == foregroundPkg) return
        // On ne retient que les vraies activités (pas les claviers, menus, notifications…).
        if (!isActivity(pkg, cls)) return
        foregroundPkg = pkg
        recheckException()
    }

    private fun isActivity(pkg: String, cls: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
        true
    }.getOrDefault(false)

    fun recheckException() {
        val pkg = foregroundPkg
        val suspend = Prefs.isActive(this) && pkg != null && pkg in Prefs.exceptions(this)
        Filter.setColorSuspended(this, suspend)
    }

    /** Plage horaire : on ne réécrit les réglages qu'au moment où on entre ou sort de la plage. */
    private fun checkSchedule(force: Boolean) {
        if (!Prefs.isActive(this)) return
        val inside = Filter.inSchedule(this)
        if (force || inside != lastInSchedule) {
            lastInSchedule = inside
            runCatching { Filter.applySystem(this) }
        }
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Prefs.isActive(this)) refresh() // rotation : on recentre le vignettage
    }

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

    // ---------- Calques ----------

    /** Applique l'état et les réglages courants. */
    fun refresh() {
        if (!Prefs.isActive(this)) {
            removeAll()
            return
        }
        computeScreen()

        val view = overlay ?: CrtView(this).also {
            overlay = it
            wm.addView(it, params(side, side))
        }
        view.configure(
            white = Prefs.white(this) / 100f,
            black = Prefs.black(this) / 100f,
            scanlines = Prefs.scanlines(this) / 100f,
            mask = Prefs.mask(this) / 100f,
            vignette = Prefs.vignette(this) / 100f,
            screenW = screenW,
            screenH = screenH
        )

        val g = Prefs.grain(this)
        if (g > 0) {
            val gv = grain ?: GrainView(this).also {
                grain = it
                wm.addView(it, params(side, side))
            }
            gv.configure(g / 100f)
        } else {
            removeGrain()
        }

        updateAnimation()
        recheckException()
    }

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

        val shouldShift = active && screenOn && (Prefs.scanlines(this) > 0 || Prefs.mask(this) > 0)
        if (shouldShift && !shifting) {
            shifting = true
            handler.postDelayed(shiftTask, SHIFT_MS)
        } else if (!shouldShift && shifting) {
            shifting = false
            handler.removeCallbacks(shiftTask)
        }

        val shouldGrain = active && screenOn && grain != null
        if (shouldGrain && !graining) {
            graining = true
            handler.postDelayed(grainTask, GRAIN_MS)
        } else if (!shouldGrain && graining) {
            graining = false
            handler.removeCallbacks(grainTask)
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

    // ---------- Allumage CRT ----------

    /** Écran éteint : on pose un écran noir, pour que rien n'apparaisse avant l'animation. */
    private fun prepareCrtOn() {
        if (!Prefs.isActive(this) || !Prefs.crtOn(this) || crtOn != null) return
        computeScreen()
        val v = CrtOnView(this).apply {
            progress = 0f
            screenW = this@OverlayService.screenW
            screenH = this@OverlayService.screenH
        }
        crtOn = v
        runCatching { wm.addView(v, params(side, side)) }.onFailure { crtOn = null }
    }

    private fun playCrtOn() {
        val v = crtOn ?: return
        if (crtAnimator != null) return
        val anim = ValueAnimator.ofFloat(0f, 1f).setDuration(CRT_ON_MS)
        anim.addUpdateListener {
            v.progress = it.animatedValue as Float
            v.invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                removeCrtOn()
            }
        })
        crtAnimator = anim
        anim.start()
    }

    private fun removeCrtOn() {
        val a = crtAnimator
        crtAnimator = null
        a?.removeAllListeners()
        a?.cancel()
        crtOn?.let { runCatching { wm.removeView(it) } }
        crtOn = null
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

    private fun removeGrain() {
        graining = false
        handler.removeCallbacks(grainTask)
        grain?.let { runCatching { wm.removeView(it) } }
        grain = null
    }

    private fun removeAll() {
        animating = false
        shifting = false
        handler.removeCallbacks(shiftTask)
        removeCrtOn()
        removeBand()
        removeFlicker()
        removeGrain()
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        Filter.setColorSuspended(this, false)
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

    /** Taille réelle de l'écran dans l'orientation courante ; les calques sont des carrés de « side ». */
    private fun computeScreen() {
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
        val small = min(size.x, size.y)
        val large = max(size.x, size.y)
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        screenW = if (landscape) large else small
        screenH = if (landscape) small else large
        side = large
    }
}

/**
 * Calque fixe.
 * Voile gris de niveau v et d'opacité a : chaque pixel x devient (1 - a)·x + a·v.
 * Pour noir → B et blanc → W : a = 1 - (W - B), v = B / a.
 * Lignes + masque : un petit motif répété (BitmapShader), décalé d'un pixel toutes les 15 s.
 */
class CrtView(context: Context) : View(context) {

    private var fill = Color.TRANSPARENT
    private val unit = max(1, context.resources.displayMetrics.density.roundToInt())
    private val period = unit * 3
    private var offset = 0
    private var scan = -1f
    private var mask = -1f
    private var patternShader: BitmapShader? = null
    private val patternPaint = Paint()
    private val vignettePaint = Paint()
    private val m = Matrix()

    fun configure(
        white: Float,
        black: Float,
        scanlines: Float,
        mask: Float,
        vignette: Float,
        screenW: Int,
        screenH: Int
    ) {
        val w = white.coerceIn(0.1f, 1f)
        val b = black.coerceIn(0f, w - 0.05f)
        val a = (1f - (w - b)).coerceIn(0f, 1f)
        val v = if (a > 0f) (b / a).coerceIn(0f, 1f) else 0f
        val g = (v * 255).roundToInt()
        fill = Color.argb((a * 255).roundToInt(), g, g, g)

        if (scanlines != scan || mask != this.mask) {
            scan = scanlines
            this.mask = mask
            buildPattern()
        }

        vignettePaint.shader = if (vignette > 0f && screenW > 0 && screenH > 0) {
            val cx = screenW / 2f
            val cy = screenH / 2f
            RadialGradient(
                cx, cy, hypot(cx, cy),
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    Color.argb((vignette.coerceIn(0f, 1f) * 255).roundToInt(), 0, 0, 0)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            null
        }
        invalidate()
    }

    private fun buildPattern() {
        if (scan <= 0f && mask <= 0f) {
            patternShader = null
            return
        }
        val pixels = IntArray(period * period) { idx ->
            val x = idx % period
            val y = idx / period
            val a1 = if (y < unit) scan else 0f
            val a2 = if (x < unit) mask else 0f
            val a = 1f - (1f - a1) * (1f - a2)
            Color.argb((a.coerceIn(0f, 1f) * 255).roundToInt(), 0, 0, 0)
        }
        val bmp = Bitmap.createBitmap(pixels, period, period, Bitmap.Config.ARGB_8888)
        patternShader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    /** Décale le motif d'un pixel ; après « period » décalages, chaque rangée a été sombre autant que les autres. */
    fun shift() {
        offset = (offset + 1) % period
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(fill)
        val w = width.toFloat()
        val h = height.toFloat()
        patternShader?.let { s ->
            m.setTranslate(offset.toFloat(), offset.toFloat())
            s.setLocalMatrix(m)
            patternPaint.shader = s
            canvas.drawRect(0f, 0f, w, h, patternPaint)
        }
        if (vignettePaint.shader != null) canvas.drawRect(0f, 0f, w, h, vignettePaint)
    }
}

/** Grain : petite texture de bruit répétée, déplacée au hasard 5 fois par seconde. */
class GrainView(context: Context) : View(context) {

    private val size = 96
    private val px = max(1, context.resources.displayMetrics.density.roundToInt())
    private val paint = Paint()
    private val m = Matrix()
    private val random = Random()
    private var shader: BitmapShader? = null

    fun configure(amount: Float) {
        val pixels = IntArray(size * size) {
            val v = random.nextInt(256)
            val a = (random.nextFloat() * amount * 255).roundToInt().coerceIn(0, 255)
            Color.argb(a, v, v, v)
        }
        val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        paint.shader = shader
        invalidate()
    }

    fun jitter() = invalidate()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = shader ?: return
        m.setScale(px.toFloat(), px.toFloat())
        m.postTranslate(random.nextInt(size * px).toFloat(), random.nextInt(size * px).toFloat())
        s.setLocalMatrix(m)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/**
 * Allumage CRT : écran noir, une ligne lumineuse s'étire au centre,
 * puis l'image s'ouvre verticalement depuis cette ligne.
 */
class CrtOnView(context: Context) : View(context) {

    var progress = 0f
    var screenW = 0
    var screenH = 0
    private val black = Paint().apply { color = Color.BLACK }
    private val glow = Paint().apply { color = Color.WHITE }
    private val lineH = max(2f, context.resources.displayMetrics.density * 1.5f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val sw = if (screenW > 0) screenW.toFloat() else w
        val sh = if (screenH > 0) screenH.toFloat() else h
        val cx = sw / 2f
        val cy = sh / 2f
        if (progress < 0.35f) {
            val t = progress / 0.35f
            canvas.drawRect(0f, 0f, w, h, black)
            val half = cx * t
            glow.alpha = 255
            canvas.drawRect(cx - half, cy - lineH, cx + half, cy + lineH, glow)
        } else {
            val t = (progress - 0.35f) / 0.65f
            val eased = 1f - (1f - t) * (1f - t)
            val open = cy * eased
            canvas.drawRect(0f, 0f, w, cy - open, black)
            canvas.drawRect(0f, cy + open, w, h, black)
            glow.alpha = ((1f - t) * 255).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, cy - open - lineH, sw, cy - open, glow)
            canvas.drawRect(0f, cy + open, sw, cy + open + lineH, glow)
        }
    }
}
