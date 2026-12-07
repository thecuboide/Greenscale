package app.greenscale

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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

    private lateinit var status: TextView
    private lateinit var authButton: TextView
    private lateinit var toggleButton: TextView
    private lateinit var gainLabel: TextView
    private lateinit var liftLabel: TextView
    private lateinit var log: TextView
    private val presetViews = mutableMapOf<String, TextView>()

    private val onBinder = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val onBinderDead = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, result ->
        runOnUiThread {
            say(
                if (result == PackageManager.PERMISSION_GRANTED) "Permission Shizuku accordée."
                else "Permission Shizuku refusée."
            )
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

    private fun requestShizuku() {
        if (ShizukuBridge.state() == ShizukuBridge.State.NOT_RUNNING) {
            say("Shizuku n'est pas lancé.")
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            say("Permission refusée définitivement : autorise Greenscale dans l'app Shizuku.")
        } else {
            Shizuku.requestPermission(REQ_SHIZUKU)
        }
    }

    private fun toggle() {
        if (ShizukuBridge.state() != ShizukuBridge.State.READY) {
            say("Shizuku n'est pas prêt.")
            refresh()
            return
        }
        val wasActive = Prefs.isActive(this)
        runCatching { if (wasActive) Filter.disable(this) else Filter.enable(this) }
            .onSuccess { say(if (wasActive) "Filtre désactivé." else "Filtre activé.") }
            .onFailure { say("Erreur : ${it.javaClass.simpleName} : ${it.message}") }
        refresh()
    }

    /** Réglage modifié alors que le filtre est actif : on le réapplique tout de suite. */
    private fun applyLive() {
        if (!Prefs.isActive(this)) return
        if (ShizukuBridge.state() != ShizukuBridge.State.READY) return
        runCatching { Filter.enable(this) }
            .onFailure { say("Erreur : ${it.javaClass.simpleName} : ${it.message}") }
    }

    // ---------- Affichage ----------

    private fun refresh() {
        val st = ShizukuBridge.state()
        status.text = when (st) {
            ShizukuBridge.State.READY -> "SHIZUKU ........ OK"
            ShizukuBridge.State.NO_PERMISSION -> "SHIZUKU ........ AUTORISATION REQUISE"
            ShizukuBridge.State.UNSUPPORTED -> "SHIZUKU ........ VERSION TROP ANCIENNE"
            ShizukuBridge.State.NOT_RUNNING ->
                "SHIZUKU ........ NON LANCÉ\nOuvre Shizuku et démarre-le\n(débogage sans fil)."
        }
        authButton.visibility = if (st == ShizukuBridge.State.NO_PERMISSION) View.VISIBLE else View.GONE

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
        gainLabel.text = "LUMINOSITÉ DU BLANC .. ${Prefs.gain(this)} %"
        liftLabel.text = "ÉCLAT DES NOIRS ...... ${Prefs.lift(this)} %"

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

        authButton = button("[ AUTORISER VIA SHIZUKU ]") { requestShizuku() }
        col.addView(authButton, block(top = 10))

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

        gainLabel = text("", 14f)
        col.addView(gainLabel, block(top = 26))
        col.addView(slider(50, 100, Prefs.gain(this)) {
            Prefs.setGain(this, it); applyLive(); refresh()
        }, block(top = 6))

        liftLabel = text("", 14f)
        col.addView(liftLabel, block(top = 18))
        col.addView(slider(0, 15, Prefs.lift(this)) {
            Prefs.setLift(this, it); applyLive(); refresh()
        }, block(top = 6))

        toggleButton = button("") { toggle() }.apply { textSize = 18f }
        col.addView(toggleButton, block(top = 28))

        log = text("> prêt.", 13f)
        col.addView(log, block(top = 16))

        col.addView(
            text(
                "Astuces\n" +
                    "• Ajoute la tuile « Greenscale » dans les Réglages rapides.\n" +
                    "• Après un redémarrage, relance Shizuku puis touche la tuile.\n" +
                    "• Coupe l'Éclairage nocturne : il remplace le filtre quand il s'active.",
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
