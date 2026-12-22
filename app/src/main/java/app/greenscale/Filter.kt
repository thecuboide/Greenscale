package app.greenscale

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import org.json.JSONObject
import java.util.Calendar

/**
 * Couleur, sans root, par réglages système :
 * 1. correction des couleurs d'Android (monochrome ou tritan/deutan/protan) ;
 * 2. Éclairage nocturne, appliqué APRÈS la correction : il teinte l'image en ambre.
 * Les effets (lignes, bande…) sont dessinés à part par OverlayService.
 */
object Filter {

    private const val DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
    private const val DALTONIZER_MODE = "accessibility_display_daltonizer"

    /** Modes de « Correction des couleurs » d'Android (valeurs de AccessibilityManager). */
    data class Mode(val value: Int, val label: String)

    val MODES = listOf(
        Mode(0, "Monochrome"),
        Mode(13, "Tritanomalie (bleu-jaune)"),
        Mode(12, "Deutéranomalie (vert-rouge)"),
        Mode(11, "Protanomalie (rouge-vert)"),
    )

    private const val NIGHT_ACTIVATED = "night_display_activated"
    private const val NIGHT_TEMPERATURE = "night_display_color_temperature"
    private const val NIGHT_AUTO_MODE = "night_display_auto_mode"

    const val TEMP_MIN = 1800
    const val TEMP_MAX = 4200

    /** Vrai si la couleur doit être appliquée maintenant (interrupteur, plage horaire, exceptions). */
    fun colorWanted(c: Context) = Prefs.color(c) && inSchedule(c) && !colorSuspended

    /**
     * Éclairage nocturne (ambre) : suit le filtre de couleur, ou reste allumé en permanence
     * (« toujours ») tant que Greenscale est actif. Les exceptions par app le coupent dans tous les cas.
     */
    fun nightWanted(c: Context) =
        Prefs.amber(c) && !colorSuspended && (Prefs.amberAlways(c) || colorWanted(c))

    /** Plage horaire de la couleur. Gère les plages qui passent minuit (ex. 21:00 → 07:00). */
    fun inSchedule(c: Context): Boolean {
        if (!Prefs.schedule(c)) return true
        val now = Calendar.getInstance()
        val minutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val start = Prefs.scheduleStart(c)
        val end = Prefs.scheduleEnd(c)
        return when {
            start == end -> true
            start < end -> minutes in start until end
            else -> minutes >= start || minutes < end
        }
    }

    /** Vrai quand l'app au premier plan est une exception : couleurs normales, effets conservés. */
    @Volatile
    var colorSuspended = false
        private set

    fun hasPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun enable(c: Context) {
        saveNightLightOnce(c)
        Prefs.setActive(c, true)
        applySystem(c)
        ensureOverlayServiceEnabled(c)
        OverlayService.instance?.refresh()
    }

    fun disable(c: Context) {
        Settings.Secure.putInt(c.contentResolver, DALTONIZER_ENABLED, 0)
        restoreNightLight(c)
        Prefs.setActive(c, false)
        OverlayService.instance?.refresh()
    }

    /** (Ré)applique la couleur selon les réglages. Appelé aussi au démarrage du service. */
    fun applySystem(c: Context) {
        if (!Prefs.isActive(c) || !hasPermission(c)) return
        val r = c.contentResolver
        if (colorWanted(c)) {
            Settings.Secure.putInt(r, DALTONIZER_MODE, Prefs.mode(c))
            Settings.Secure.putInt(r, DALTONIZER_ENABLED, 1)
        } else {
            Settings.Secure.putInt(r, DALTONIZER_ENABLED, 0)
        }
        if (nightWanted(c)) {
            Settings.Secure.putInt(r, NIGHT_AUTO_MODE, 0) // pas de programmation : reste allumé
            Settings.Secure.putInt(r, NIGHT_TEMPERATURE, Prefs.temperature(c))
            Settings.Secure.putInt(r, NIGHT_ACTIVATED, 1)
        } else {
            Settings.Secure.putInt(r, NIGHT_ACTIVATED, 0)
        }
    }

    /** Exceptions par app : coupe ou rétablit la couleur sans toucher aux effets. */
    fun setColorSuspended(c: Context, suspended: Boolean) {
        if (colorSuspended == suspended) return
        colorSuspended = suspended
        runCatching { applySystem(c) }
    }

    // --- Sauvegarde / restauration des réglages Éclairage nocturne de l'utilisateur ---

    private fun saveNightLightOnce(c: Context) {
        val sp = Prefs.sp(c)
        if (sp.getBoolean("night_saved", false)) return
        val r = c.contentResolver
        sp.edit()
            .putBoolean("night_saved", true)
            .putInt("night_activated", Settings.Secure.getInt(r, NIGHT_ACTIVATED, 0))
            .putInt("night_temperature", Settings.Secure.getInt(r, NIGHT_TEMPERATURE, -1))
            .putInt("night_auto", Settings.Secure.getInt(r, NIGHT_AUTO_MODE, 0))
            .apply()
    }

    private fun restoreNightLight(c: Context) {
        val sp = Prefs.sp(c)
        val r = c.contentResolver
        if (!sp.getBoolean("night_saved", false)) {
            Settings.Secure.putInt(r, NIGHT_ACTIVATED, 0)
            return
        }
        val temp = sp.getInt("night_temperature", -1)
        if (temp > 0) Settings.Secure.putInt(r, NIGHT_TEMPERATURE, temp)
        Settings.Secure.putInt(r, NIGHT_AUTO_MODE, sp.getInt("night_auto", 0))
        Settings.Secure.putInt(r, NIGHT_ACTIVATED, sp.getInt("night_activated", 0))
        sp.edit().putBoolean("night_saved", false).apply()
    }

    /** Active notre service d'accessibilité (inutile de passer par les réglages d'Android). */
    private fun ensureOverlayServiceEnabled(c: Context) {
        val r = c.contentResolver
        val cn = ComponentName(c, OverlayService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        val current = Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val list = current.split(':').filter { it.isNotBlank() }
        if (list.none { it.equals(full, true) || it.equals(short, true) }) {
            Settings.Secure.putString(
                r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + full).joinToString(":")
            )
        }
        Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }
}

/** Réglages. Tout ce qui est dans INTS / BOOLS fait partie d'un profil. */
object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("greenscale", Context.MODE_PRIVATE)

    private val INTS = linkedMapOf(
        "mode" to 0,            // correction des couleurs
        "temperature" to 2400,  // Éclairage nocturne (K)
        "white" to 100,         // luminosité du blanc (%)
        "black" to 4,           // lueur des noirs (%)
        "scanlines" to 15,      // lignes de balayage (%)
        "mask" to 0,            // masque de phosphore (%)
        "vignette" to 0,        // vignettage (%)
        "grain" to 0,           // grain (%)
        "roll_speed" to 8,      // durée d'un passage de la bande (s)
        "roll_intensity" to 10, // éclat de la bande (%)
        "roll_size" to 3,       // épaisseur de la bande (% de l'écran)
        "flicker" to 0,         // scintillement (%)
    )
    private val BOOLS = linkedMapOf(
        "color" to true,  // filtre de couleur (sinon : effets seuls)
        "amber" to true,  // teinte ambre
        "amber_always" to false, // ambre permanent, indépendant du filtre de couleur
        "roll" to true,   // bande de balayage animée
        "crt_on" to false // animation d'allumage
    )

    private fun i(c: Context, k: String) = sp(c).getInt(k, INTS.getValue(k))
    private fun b(c: Context, k: String) = sp(c).getBoolean(k, BOOLS.getValue(k))
    private fun setI(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    private fun setB(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()

    fun mode(c: Context) = i(c, "mode")
    fun setMode(c: Context, v: Int) = setI(c, "mode", v)
    fun temperature(c: Context) = i(c, "temperature")
    fun setTemperature(c: Context, v: Int) = setI(c, "temperature", v)
    fun white(c: Context) = i(c, "white")
    fun setWhite(c: Context, v: Int) = setI(c, "white", v)
    fun black(c: Context) = i(c, "black")
    fun setBlack(c: Context, v: Int) = setI(c, "black", v)
    fun scanlines(c: Context) = i(c, "scanlines")
    fun setScanlines(c: Context, v: Int) = setI(c, "scanlines", v)
    fun mask(c: Context) = i(c, "mask")
    fun setMask(c: Context, v: Int) = setI(c, "mask", v)
    fun vignette(c: Context) = i(c, "vignette")
    fun setVignette(c: Context, v: Int) = setI(c, "vignette", v)
    fun grain(c: Context) = i(c, "grain")
    fun setGrain(c: Context, v: Int) = setI(c, "grain", v)
    fun rollSpeed(c: Context) = i(c, "roll_speed")
    fun setRollSpeed(c: Context, v: Int) = setI(c, "roll_speed", v)
    fun rollIntensity(c: Context) = i(c, "roll_intensity")
    fun setRollIntensity(c: Context, v: Int) = setI(c, "roll_intensity", v)
    fun rollSize(c: Context) = i(c, "roll_size")
    fun setRollSize(c: Context, v: Int) = setI(c, "roll_size", v)
    fun flicker(c: Context) = i(c, "flicker")
    fun setFlicker(c: Context, v: Int) = setI(c, "flicker", v)

    fun color(c: Context) = b(c, "color")
    fun setColor(c: Context, v: Boolean) = setB(c, "color", v)
    fun amberAlways(c: Context) = b(c, "amber_always")
    fun setAmberAlways(c: Context, v: Boolean) = setB(c, "amber_always", v)
    fun amber(c: Context) = b(c, "amber")
    fun setAmber(c: Context, v: Boolean) = setB(c, "amber", v)
    fun roll(c: Context) = b(c, "roll")
    fun setRoll(c: Context, v: Boolean) = setB(c, "roll", v)
    fun crtOn(c: Context) = b(c, "crt_on")
    fun setCrtOn(c: Context, v: Boolean) = setB(c, "crt_on", v)

    // Plage horaire de la couleur (réglage global, hors profils). Heures en minutes depuis minuit.
    fun schedule(c: Context) = sp(c).getBoolean("schedule", false)
    fun setSchedule(c: Context, v: Boolean) = sp(c).edit().putBoolean("schedule", v).apply()
    fun scheduleStart(c: Context) = sp(c).getInt("schedule_start", 21 * 60)
    fun setScheduleStart(c: Context, v: Int) = sp(c).edit().putInt("schedule_start", v).apply()
    fun scheduleEnd(c: Context) = sp(c).getInt("schedule_end", 7 * 60)
    fun setScheduleEnd(c: Context, v: Int) = sp(c).edit().putInt("schedule_end", v).apply()

    fun isActive(c: Context) = sp(c).getBoolean("active", false)
    fun setActive(c: Context, v: Boolean) = sp(c).edit().putBoolean("active", v).apply()

    /** Paquets des apps où la couleur est coupée. */
    fun exceptions(c: Context): Set<String> =
        sp(c).getStringSet("exceptions", emptySet())?.toSet() ?: emptySet()

    fun setExceptions(c: Context, s: Set<String>) =
        sp(c).edit().putStringSet("exceptions", HashSet(s)).apply()

    fun snapshot(c: Context): JSONObject {
        val o = JSONObject()
        INTS.keys.forEach { o.put(it, i(c, it)) }
        BOOLS.keys.forEach { o.put(it, b(c, it)) }
        return o
    }

    /** Applique un profil ; les clés absentes reprennent leur valeur par défaut. */
    fun restore(c: Context, o: JSONObject) {
        val e = sp(c).edit()
        INTS.forEach { (k, d) -> e.putInt(k, o.optInt(k, d)) }
        BOOLS.forEach { (k, d) -> e.putBoolean(k, o.optBoolean(k, d)) }
        e.apply()
    }

    fun resetDefaults(c: Context) = restore(c, JSONObject())
}
