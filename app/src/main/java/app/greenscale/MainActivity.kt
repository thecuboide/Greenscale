package app.greenscale

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private companion object {
        val BG = 0xFF07140B.toInt()
        val FG = 0xFF6FE08A.toInt()
        val DIM = 0xFF2C6B3C.toInt()
        const val REQ_SHIZUKU = 42
    }

    private val main = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var grantButton: TextView
    private lateinit var toggleButton: TextView
    private lateinit var intensityLabel: TextView
    private lateinit var log: TextView
    private val presetViews = mutableMapOf<String, TextView>()

    private val onBinder = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val onBinderDead = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, result ->
        runOnUiThread {
            if (result == PackageManager.PERMISSION_GRANTED) {
                say("Shizuku autorisé.")
                grantSecureSettings()
            } else {
                say("Shizuku refusé.")
            }
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = BG
        setContentView(buildUi())
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onBinderDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(onBinder)
        Shizuku.removeBinderDeadListener(onBinderDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
        super.onDestroy()
    }

    // ---------- Actions ----------

    /** Étape unique : obtenir WRITE_SECURE_SETTINGS via Shizuku. */
    private fun grantSecureSettings() {
        when (ShizukuBridge.state()) {
            ShizukuBridge.State.NOT_RUNNING -> {
                say("Shizuku n'est pas lancé. Démarre-le puis réessaie.")
                return
            }
            ShizukuBridge.State.UNSUPPORTED -> {
                say("Version de Shizuku trop ancienne.")
                return
            }
            ShizukuBridge.State.NO_PERMISSION -> {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    say("Shizuku refusé définitivement : autorise Greenscale dans l'app Shizuku.")
                } else {
                    Shizuku.requestPermission(REQ_SHIZUKU)
                }
                return
            }
            ShizukuBridge.State.READY -> Unit
        }
        say("Attribution de la permission…")
        Thread {
            val result = runCatching { ShizukuBridge.grantSecureSettings(packageName) }
            main.post {
                result
                    .onSuccess { (code, out) ->
                        if (Filter.hasPermission(this)) say("Permission accordée. Shizuku n'est plus nécessaire.")
                        else say("Échec (code $code) : $out")
                    }
                    .onFailure { say("Erreur : ${it.javaClass.simpleName} : ${it.message}") }
                refresh()
            }
        }.start()
    }

    private fun toggle() {
        if (!Filter.hasPermission(this)) {
            say("Accorde d'abord la permission.")
            return
        }
        val wasActive = Prefs.isActive(this)
        runCatching { if (wasActive) Filter.disable(this) else Filter.enable(this) }
            .onSuccess { say(if (wasActive) "Filtre désactivé." else "Filtre activé.") }
            .onFailure { say("Erreur : ${it.javaClass.simpleName} : ${it.message}") }
        refresh()
        // Le service d'accessibilité met un instant à démarrer la première fois.
        if (!wasActive) main.postDelayed({ checkOverlay() }, 1500)
    }

    private fun checkOverlay() {
        if (Prefs.isActive(this) && OverlayService.instance == null) {
            say(
                "Niveaux de gris actifs, mais le voile vert n'apparaît pas : " +
                    "active « Greenscale (voile vert) » dans Paramètres → Accessibilité."
            )
        }
        refresh()
    }

    private fun applyLive() {
        OverlayService.instance?.refresh()
    }

    // ---------- Affichage ----------

    private fun refresh() {
        val granted = Filter.hasPermission(this)
        status.text = if (granted) {
            "PERMISSION ..... OK"
        } else {
            val sh = when (ShizukuBridge.state()) {
                ShizukuBridge.State.READY -> "prêt"
                ShizukuBridge.State.NO_PERMISSION -> "à autoriser"
                ShizukuBridge.State.UNSUPPORTED -> "trop ancien"
                ShizukuBridge.State.NOT_RUNNING -> "non lancé"
            }
            "PERMISSION ..... À ACCORDER\nShizuku : $sh\n(une seule fois, ensuite Shizuku\nn'est plus nécessaire)"
        }
        grantButton.visibility = if (granted) View.GONE else View.VISIBLE

        val active = Prefs.isActive(this)
        toggleButton.text = if (active) "[ DÉSACTIVER LE FILTRE ]" else "[ ACTIVER LE FILTRE ]"
        style(toggleButton, inverted = active)

        val current = Prefs.preset(this).id
        for ((id, view) in presetViews) {
            val p = Filter.PRESETS.first { it.id == id }
            val selected = id == current
            view.text = (if (selected) "(•) " else "( ) ") + p.label
            style(view, inverted = selected)
        }
        intensityLabel.text = "INTENSITÉ DU VOILE .. ${Prefs.intensity(this)} %"

        runCatching {
            TileService.requestListeningState(this, ComponentName(this, FilterTileService::class.java))
        }
    }

    private fun say(msg: String) {
        log.text = "> $msg"
    }

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(36), dp(22), dp(36))
        }

        col.addView(text("GREENSCALE", 30f).apply { letterSpacing = 0.15f })
        col.addView(text("filtre d'écran terminal", 13f, DIM))

        status = text("", 15f).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = border()
        }
        col.addView(status, block(top = 22))

        grantButton = button("[ ACCORDER LA PERMISSION ]") { grantSecureSettings() }
        col.addView(grantButton, block(top = 10))

        col.addView(text("TEINTE", 13f, DIM), block(top = 26))
        for (p in Filter.PRESETS) {
            val v = button(p.label) {
                Prefs.setPreset(this, p.id)
                applyLive()
                refresh()
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            presetViews[p.id] = v
            col.addView(v, block(top = 8))
        }

        intensityLabel = text("", 14f)
        col.addView(intensityLabel, block(top = 26))
        col.addView(slider(10, 80, Prefs.intensity(this)) {
            Prefs.setIntensity(this, it); applyLive(); refresh()
        }, block(top = 6))

        toggleButton = button("") { toggle() }.apply { textSize = 18f }
        col.addView(toggleButton, block(top = 28))

        log = text("> prêt.", 13f)
        col.addView(log, block(top = 16))

        col.addView(
            text(
                "Astuces\n" +
                    "• Ajoute la tuile « Greenscale » dans les Réglages rapides.\n" +
                    "• Le filtre reste actif après un redémarrage.\n" +
                    "• Intensité basse = plus de contraste, haute = plus de vert.",
                12f, DIM
            ),
            block(top = 28)
        )

        return ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(col)
        }
    }

    // ---------- Petits outils d'interface ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun block(top: Int) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, size: Float, color: Int = FG) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = Typeface.MONOSPACE
    }

    private fun border() = GradientDrawable().apply {
        setColor(BG)
        setStroke(dp(2), FG)
    }

    private fun style(v: TextView, inverted: Boolean) {
        v.background = GradientDrawable().apply {
            setColor(if (inverted) FG else BG)
            setStroke(dp(2), FG)
        }
        v.setTextColor(if (inverted) BG else FG)
    }

    private fun button(label: String, onClick: () -> Unit) = text(label, 15f).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = border()
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun slider(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max - min
        progress = value - min
        progressTintList = ColorStateList.valueOf(FG)
        thumbTintList = ColorStateList.valueOf(FG)
        progressBackgroundTintList = ColorStateList.valueOf(DIM)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) onChange(p + min)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }
}
