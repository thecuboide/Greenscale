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
        val BG = 0xFF140C00.toInt()
        val FG = 0xFFFFB000.toInt()
        val DIM = 0xFF7A5200.toInt()
        const val REQ_SHIZUKU = 42
    }

    private val main = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var grantButton: TextView
    private lateinit var toggleButton: TextView
    private lateinit var tempLabel: TextView
    private lateinit var whiteLabel: TextView
    private lateinit var blackLabel: TextView
    private lateinit var scanLabel: TextView
    private lateinit var log: TextView
    private val sliderSyncs = mutableListOf<() -> Unit>()
    private val modeViews = mutableMapOf<Int, TextView>()
    private lateinit var amberButton: TextView
    private lateinit var rollButton: TextView
    private lateinit var speedLabel: TextView
    private lateinit var rollLabel: TextView
    private lateinit var sizeLabel: TextView
    private lateinit var flickerLabel: TextView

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
                "Gris et ambre actifs, mais les effets (luminosité, lignes) sont absents : " +
                    "active « Greenscale (effets écran) » dans Paramètres → Accessibilité."
            )
        }
        refresh()
    }

    private fun applyLive() {
        OverlayService.instance?.refresh()
    }

    private fun resetSettings() {
        Prefs.setMode(this, 0)
        Prefs.setAmber(this, true)
        Prefs.setTemperature(this, 2400)
        Prefs.setWhite(this, 100)
        Prefs.setBlack(this, 4)
        Prefs.setScanlines(this, 15)
        Prefs.setRoll(this, true)
        Prefs.setRollSpeed(this, 8)
        Prefs.setRollIntensity(this, 10)
        Prefs.setRollSize(this, 3)
        Prefs.setFlicker(this, 0)
        runCatching { Filter.applySystem(this) }
        applyLive()
        refresh()
        say("Réglages par défaut.")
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

        val mode = Prefs.mode(this)
        for ((value, view) in modeViews) {
            val m = Filter.MODES.first { it.value == value }
            view.text = (if (value == mode) "(•) " else "( ) ") + m.label
            style(view, inverted = value == mode)
        }
        val amber = Prefs.amber(this)
        amberButton.text = (if (amber) "[x] " else "[ ] ") + "Teinte ambre (Éclairage nocturne)"
        style(amberButton, inverted = amber)

        tempLabel.text = "TEINTE .............. ${Prefs.temperature(this)} K"
        whiteLabel.text = "LUMINOSITÉ .......... ${Prefs.white(this)} %"
        blackLabel.text = "LUEUR DES NOIRS ..... ${Prefs.black(this)} %"
        scanLabel.text = "LIGNES DE BALAYAGE .. ${Prefs.scanlines(this)} %"
        val roll = Prefs.roll(this)
        rollButton.text = (if (roll) "[x] " else "[ ] ") + "Bande de balayage animée"
        style(rollButton, inverted = roll)
        speedLabel.text = "VITESSE ............. ${Prefs.rollSpeed(this)} s / passage"
        rollLabel.text = "ÉCLAT DE LA BANDE ... ${Prefs.rollIntensity(this)} %"
        sizeLabel.text = "ÉPAISSEUR ........... ${Prefs.rollSize(this)} %"
        flickerLabel.text = "SCINTILLEMENT ....... ${Prefs.flicker(this)} %"
        sliderSyncs.forEach { it() }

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
        col.addView(text("terminal rétro · filtre d'écran", 13f, DIM))

        status = text("", 15f).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = border()
        }
        col.addView(status, block(top = 22))

        grantButton = button("[ ACCORDER LA PERMISSION ]") { grantSecureSettings() }
        col.addView(grantButton, block(top = 10))

        col.addView(text("CORRECTION DES COULEURS", 13f, DIM), block(top = 26))
        for (m in Filter.MODES) {
            val v = button(m.label) {
                Prefs.setMode(this, m.value)
                runCatching { Filter.applySystem(this) }
                refresh()
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            modeViews[m.value] = v
            col.addView(v, block(top = 8))
        }

        amberButton = button("") {
            Prefs.setAmber(this, !Prefs.amber(this))
            runCatching { Filter.applySystem(this) }
            refresh()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        col.addView(amberButton, block(top = 14))

        tempLabel = text("", 14f)
        col.addView(tempLabel, block(top = 26))
        col.addView(text("orange profond  <->  jaune pâle", 11f, DIM))
        col.addView(slider(Filter.TEMP_MIN, Filter.TEMP_MAX, 50, { Prefs.temperature(this) }) {
            Prefs.setTemperature(this, it); runCatching { Filter.applyTemperature(this) }; refresh()
        }, block(top = 6))

        whiteLabel = text("", 14f)
        col.addView(whiteLabel, block(top = 18))
        col.addView(slider(30, 100, 1, { Prefs.white(this) }) {
            Prefs.setWhite(this, it); applyLive(); refresh()
        }, block(top = 6))

        blackLabel = text("", 14f)
        col.addView(blackLabel, block(top = 18))
        col.addView(text("contraste fort  <->  noirs qui brillent", 11f, DIM))
        col.addView(slider(0, 25, 1, { Prefs.black(this) }) {
            Prefs.setBlack(this, it); applyLive(); refresh()
        }, block(top = 6))

        scanLabel = text("", 14f)
        col.addView(scanLabel, block(top = 18))
        col.addView(slider(0, 60, 1, { Prefs.scanlines(this) }) {
            Prefs.setScanlines(this, it); applyLive(); refresh()
        }, block(top = 6))

        col.addView(text("ANIMATION", 13f, DIM), block(top = 26))
        rollButton = button("") {
            Prefs.setRoll(this, !Prefs.roll(this)); applyLive(); refresh()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        col.addView(rollButton, block(top = 8))

        speedLabel = text("", 14f)
        col.addView(speedLabel, block(top = 18))
        col.addView(text("rapide  <->  lent", 11f, DIM))
        col.addView(slider(2, 20, 1, { Prefs.rollSpeed(this) }) {
            Prefs.setRollSpeed(this, it); applyLive(); refresh()
        }, block(top = 6))

        rollLabel = text("", 14f)
        col.addView(rollLabel, block(top = 18))
        col.addView(slider(0, 30, 1, { Prefs.rollIntensity(this) }) {
            Prefs.setRollIntensity(this, it); applyLive(); refresh()
        }, block(top = 6))

        sizeLabel = text("", 14f)
        col.addView(sizeLabel, block(top = 18))
        col.addView(text("fine  <->  large", 11f, DIM))
        col.addView(slider(1, 10, 1, { Prefs.rollSize(this) }) {
            Prefs.setRollSize(this, it); applyLive(); refresh()
        }, block(top = 6))

        flickerLabel = text("", 14f)
        col.addView(flickerLabel, block(top = 18))
        col.addView(slider(0, 10, 1, { Prefs.flicker(this) }) {
            Prefs.setFlicker(this, it); applyLive(); refresh()
        }, block(top = 6))

        col.addView(button("[ RÉGLAGES PAR DÉFAUT ]") { resetSettings() }, block(top = 18))

        toggleButton = button("") { toggle() }.apply { textSize = 18f }
        col.addView(toggleButton, block(top = 28))

        log = text("> prêt.", 13f)
        col.addView(log, block(top = 16))

        col.addView(
            text(
                "Astuces\n" +
                    "• Ajoute la tuile « Greenscale » dans les Réglages rapides.\n" +
                    "• Le filtre reste actif après un redémarrage.\n" +
                    "• L'Éclairage nocturne est utilisé pour l'ambre : tes réglages\n" +
                    "  habituels sont restaurés quand tu désactives le filtre.\n" +
                    "• L'intensité de la correction se règle dans Paramètres →\n" +
                    "  Accessibilité → Correction des couleurs.\n" +
                    "• L'animation consomme de la batterie : elle s'arrête écran\n" +
                    "  éteint, et tu peux la couper avec la case ci-dessus.\n" +
                    "• Protection OLED : les lignes de balayage se décalent d'un\n" +
                    "  pixel toutes les 15 s, pour une usure uniforme de l'écran.",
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

    private fun slider(
        min: Int,
        max: Int,
        step: Int,
        current: () -> Int,
        onChange: (Int) -> Unit
    ) = SeekBar(this).apply {
        this.max = (max - min) / step
        progress = (current() - min) / step
        progressTintList = ColorStateList.valueOf(FG)
        thumbTintList = ColorStateList.valueOf(FG)
        progressBackgroundTintList = ColorStateList.valueOf(DIM)
        // Utilisé par refresh() pour recaler le curseur (ex. après « Réglages par défaut »).
        val bar = this
        sliderSyncs += { bar.progress = (current() - min) / step }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) onChange(min + p * step)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }
}
