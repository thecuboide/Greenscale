package app.greenscale

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Affiche le voile coloré au-dessus de tout (barre d'état et barre de navigation comprises).
 * Une fenêtre d'accessibilité laisse passer les appuis et redémarre seule après un reboot.
 */
class OverlayService : AccessibilityService() {

    companion object {
        var instance: OverlayService? = null
            private set
    }

    private var overlay: View? = null
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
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

    /** Applique l'état et les réglages courants. */
    fun refresh() {
        if (!Prefs.isActive(this)) {
            removeOverlay()
            return
        }
        val view = overlay ?: View(this).also {
            overlay = it
            wm.addView(it, params())
        }
        view.setBackgroundColor(Prefs.preset(this).color)
        wm.updateViewLayout(view, params())
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
    }

    private fun params(): WindowManager.LayoutParams {
        // Carré du plus grand côté de l'écran : couvre aussi l'écran en mode paysage.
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
        lp.alpha = Prefs.intensity(this) / 100f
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
        return maxOf(size.x, size.y)
    }
}
