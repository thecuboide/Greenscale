package app.greenscale

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Intent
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
import android.widget.EditText
import android.widget.FrameLayout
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
    private lateinit var log: TextView
    private lateinit var profilesBox: LinearLayout
    private lateinit var exceptionsButton: TextView

    /** Mises à jour des libellés, curseurs et cases, rejouées à chaque refresh(). */
    private val syncs = mutableListOf<() -> Unit>()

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

    // ---------- Permission et activation ----------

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
                "Couleur active, mais les effets sont absents : active " +
                    "« Greenscale (effets écran) » dans Paramètres → Accessibilité."
            )
        }
        refresh()
    }

    /** Un réglage a changé : on l'applique tout de suite. */
    private fun live(system: Boolean) {
        if (system) runCatching { Filter.applySystem(this) }
        OverlayService.instance?.refresh()
        refresh()
    }

    private fun resetSettings() {
        Prefs.resetDefaults(this)
        Profiles.setCurrent(this, null)
        live(system = true)
        say("Réglages par défaut.")
    }

    // ---------- Profils ----------

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun askProfileName() {
        val input = EditText(this).apply {
            hint = "Nom du profil"
            setSingleLine()
            Profiles.current(this@MainActivity)?.let { setText(it) }
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        dialog()
            .setTitle("Enregistrer les réglages")
            .setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    Profiles.save(this, name)
                    say("Profil « $name » enregistré.")
                    refresh()
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun confirmDelete(name: String) {
        dialog()
            .setTitle("Supprimer « $name » ?")
            .setPositiveButton("Supprimer") { _, _ ->
                Profiles.delete(this, name)
                say("Profil « $name » supprimé.")
                refresh()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun rebuildProfiles() {
        profilesBox.removeAllViews()
        val current = Profiles.current(this)
        for (name in Profiles.all(this).keys) {
            val selected = name == current
            val b = button((if (selected) "(•) " else "( ) ") + name) {
                Profiles.load(this, name)
                say("Profil « $name » appliqué.")
                refresh()
            }
            b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            style(b, selected)
            b.setOnLongClickListener {
                confirmDelete(name)
                true
            }
            profilesBox.addView(b, block(top = 8))
        }
    }

    // ---------- Exceptions ----------

    private fun pickExceptions() {
        say("Chargement des apps…")
        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val apps = pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { it.first != packageName }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
            main.post { showExceptionDialog(apps) }
        }.start()
    }

    private fun showExceptionDialog(apps: List<Pair<String, String>>) {
        val selected = Prefs.exceptions(this).toMutableSet()
        val labels = apps.map { it.second }.toTypedArray()
        val checked = apps.map { it.first in selected }.toBooleanArray()
        dialog()
            .setTitle("Couleurs normales dans…")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].first
                if (isChecked) {
                    selected.add(pkg)
                } else {
                    selected.remove(pkg)
                }
            }
            .setPositiveButton("OK") { _, _ ->
                Prefs.setExceptions(this, selected)
                OverlayService.instance?.recheckException()
                say("${selected.size} app(s) en exception.")
                refresh()
            }
            .setNegativeButton("Annuler", null)
            .show()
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

        syncs.forEach { it() }
        rebuildProfiles()
        exceptionsButton.text = "[ CHOISIR LES APPS (${Prefs.exceptions(this).size}) ]"

        for (tile in listOf(FilterTileService::class.java, ProfileTileService::class.java)) {
            runCatching { TileService.requestListeningState(this, ComponentName(this, tile)) }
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

        toggleButton = button("") { toggle() }.apply { textSize = 18f }
        col.addView(toggleButton, block(top = 14))

        log = text("> prêt.", 13f)
        col.addView(log, block(top = 10))

        // --- Profils ---
        section(col, "PROFILS")
        col.addView(text("appui long sur un profil pour le supprimer", 11f, DIM))
        profilesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(profilesBox, block(top = 0))
        col.addView(button("[ + ENREGISTRER LES RÉGLAGES ACTUELS ]") { askProfileName() }, block(top = 10))

        // --- Couleur ---
        section(col, "COULEUR")
        addToggle(col, "Filtre de couleur (décoché : effets seuls)", { Prefs.color(this) }, { Prefs.setColor(this, it) }, system = true)
        for (m in Filter.MODES) {
            val b = button(m.label) {
                Prefs.setMode(this, m.value)
                live(system = true)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            col.addView(b, block(top = 8))
            syncs += {
                val on = Prefs.mode(this) == m.value
                b.text = (if (on) "(•) " else "( ) ") + m.label
                style(b, on)
            }
        }
        addToggle(col, "Teinte ambre (Éclairage nocturne)", { Prefs.amber(this) }, { Prefs.setAmber(this, it) }, system = true)
        addToggle(col, "Ambre permanent (même sans filtre de couleur ni plage horaire)", { Prefs.amberAlways(this) }, { Prefs.setAmberAlways(this, it) }, system = true)
        addSlider(col, "TEINTE", " K", Filter.TEMP_MIN, Filter.TEMP_MAX, 50, "orange profond  <->  jaune pâle",
            { Prefs.temperature(this) }, { Prefs.setTemperature(this, it) }, system = true)

        // --- Plage horaire ---
        section(col, "PLAGE HORAIRE")
        col.addView(text("La couleur ne s'applique que pendant cette plage. Les effets restent toute la journée.", 12f, DIM))
        addToggle(col, "Couleur seulement sur une plage horaire", { Prefs.schedule(this) }, { Prefs.setSchedule(this, it) }, system = true)
        val startButton = button("") {
            pickTime(Prefs.scheduleStart(this)) { Prefs.setScheduleStart(this, it) }
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        col.addView(startButton, block(top = 10))
        val endButton = button("") {
            pickTime(Prefs.scheduleEnd(this)) { Prefs.setScheduleEnd(this, it) }
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        col.addView(endButton, block(top = 8))
        val scheduleState = text("", 13f)
        col.addView(scheduleState, block(top = 8))
        syncs += {
            startButton.text = "DÉBUT ....... ${hhmm(Prefs.scheduleStart(this))}"
            endButton.text = "FIN ......... ${hhmm(Prefs.scheduleEnd(this))}"
            scheduleState.text = when {
                !Prefs.schedule(this) -> "> plage désactivée : couleur toute la journée"
                Filter.inSchedule(this) -> "> maintenant : dans la plage, couleur active"
                Filter.nightWanted(this) -> "> maintenant : hors plage, ambre + effets"
                else -> "> maintenant : hors plage, effets seuls"
            }
        }

        // --- Image ---
        section(col, "IMAGE")
        addSlider(col, "LUMINOSITÉ", " %", 30, 100, 1, null,
            { Prefs.white(this) }, { Prefs.setWhite(this, it) })
        addSlider(col, "LUEUR DES NOIRS", " %", 0, 25, 1, "contraste fort  <->  noirs qui brillent",
            { Prefs.black(this) }, { Prefs.setBlack(this, it) })
        addSlider(col, "LIGNES DE BALAYAGE", " %", 0, 60, 1, null,
            { Prefs.scanlines(this) }, { Prefs.setScanlines(this, it) })
        addSlider(col, "MASQUE DE PHOSPHORE", " %", 0, 40, 1, "trame verticale, façon Trinitron",
            { Prefs.mask(this) }, { Prefs.setMask(this, it) })
        addSlider(col, "VIGNETTAGE", " %", 0, 80, 1, "bords assombris, comme un tube bombé",
            { Prefs.vignette(this) }, { Prefs.setVignette(this, it) })
        addSlider(col, "GRAIN", " %", 0, 20, 1, "bruit léger, renouvelé 5 fois par seconde",
            { Prefs.grain(this) }, { Prefs.setGrain(this, it) })

        // --- Animation ---
        section(col, "ANIMATION")
        addToggle(col, "Bande de balayage animée", { Prefs.roll(this) }, { Prefs.setRoll(this, it) })
        addSlider(col, "VITESSE", " s", 2, 20, 1, "rapide  <->  lent",
            { Prefs.rollSpeed(this) }, { Prefs.setRollSpeed(this, it) })
        addSlider(col, "ÉCLAT DE LA BANDE", " %", 0, 30, 1, null,
            { Prefs.rollIntensity(this) }, { Prefs.setRollIntensity(this, it) })
        addSlider(col, "ÉPAISSEUR", " %", 1, 10, 1, "fine  <->  large",
            { Prefs.rollSize(this) }, { Prefs.setRollSize(this, it) })
        addSlider(col, "SCINTILLEMENT", " %", 0, 10, 1, null,
            { Prefs.flicker(this) }, { Prefs.setFlicker(this, it) })
        addToggle(col, "Allumage CRT quand l'écran s'allume", { Prefs.crtOn(this) }, { Prefs.setCrtOn(this, it) })

        // --- Exceptions ---
        section(col, "EXCEPTIONS")
        col.addView(text("Dans ces apps, les couleurs redeviennent normales. Les effets (lignes, bande…) restent.", 12f, DIM))
        exceptionsButton = button("") { pickExceptions() }
        col.addView(exceptionsButton, block(top = 10))

        col.addView(button("[ RÉGLAGES PAR DÉFAUT ]") { resetSettings() }, block(top = 30))

        col.addView(
            text(
                "Astuces\n" +
                    "• Ajoute les tuiles « Greenscale » (marche/arrêt) et « Profil »\n" +
                    "  (profil suivant) dans les Réglages rapides.\n" +
                    "• Le filtre reste actif après un redémarrage.\n" +
                    "• L'ambre utilise l'Éclairage nocturne : tes réglages habituels\n" +
                    "  sont restaurés quand tu désactives le filtre.\n" +
                    "• Bande, scintillement et grain consomment un peu de batterie ;\n" +
                    "  tout s'arrête écran éteint.\n" +
                    "• Les lignes et le masque se décalent d'un pixel toutes les 15 s.\n" +
                    "• La plage horaire est vérifiée chaque minute écran allumé,\n" +
                    "  et à chaque allumage de l'écran.",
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

    private fun section(col: LinearLayout, title: String) {
        col.addView(text(title, 13f, DIM).apply { letterSpacing = 0.1f }, block(top = 32))
    }

    private fun addSlider(
        col: LinearLayout,
        title: String,
        unit: String,
        min: Int,
        max: Int,
        step: Int,
        hint: String?,
        get: () -> Int,
        set: (Int) -> Unit,
        system: Boolean = false
    ) {
        val label = text("", 14f)
        col.addView(label, block(top = 18))
        if (hint != null) col.addView(text(hint, 11f, DIM))
        val bar = SeekBar(this).apply {
            this.max = (max - min) / step
            progressTintList = ColorStateList.valueOf(FG)
            thumbTintList = ColorStateList.valueOf(FG)
            progressBackgroundTintList = ColorStateList.valueOf(DIM)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    set(min + p * step)
                    live(system)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        col.addView(bar, block(top = 6))
        syncs += {
            val v = get()
            label.text = "$title ".padEnd(21, '.') + " $v$unit"
            bar.progress = (v - min) / step
        }
    }

    private fun addToggle(
        col: LinearLayout,
        label: String,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
        system: Boolean = false
    ) {
        val b = button("") {
            set(!get())
            live(system)
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        col.addView(b, block(top = 10))
        syncs += {
            val on = get()
            b.text = (if (on) "[x] " else "[ ] ") + label
            style(b, on)
        }
    }

    private fun pickTime(current: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(
            this,
            android.R.style.Theme_DeviceDefault_Dialog_Alert,
            { _, hour, minute ->
                onPicked(hour * 60 + minute)
                live(system = true)
            },
            current / 60,
            current % 60,
            true
        ).show()
    }

    private fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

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
}
