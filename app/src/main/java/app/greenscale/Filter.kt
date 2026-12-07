package app.greenscale

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Mode ambre sans root, entièrement par réglages système :
 * 1. niveaux de gris (correction des couleurs, monochromie) ;
 * 2. Éclairage nocturne, appliqué par Android APRÈS le gris : il teinte l'image en ambre ;
 * 3. calque d'accessibilité (avant le gris) : luminosité, lueur des noirs, lignes de balayage.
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
        val r = c.contentResolver
        Settings.Secure.putInt(r, DALTONIZER_ENABLED, 0)
        restoreNightLight(c)
        Prefs.setActive(c, false)
        OverlayService.instance?.refresh()
    }

    /** (Ré)applique correction des couleurs + Éclairage nocturne. Appelé aussi au démarrage du service. */
    fun applySystem(c: Context) {
        if (!Prefs.isActive(c) || !hasPermission(c)) return
        val r = c.contentResolver
        Settings.Secure.putInt(r, DALTONIZER_MODE, Prefs.mode(c))
        Settings.Secure.putInt(r, DALTONIZER_ENABLED, 1)
        if (Prefs.amber(c)) {
            Settings.Secure.putInt(r, NIGHT_AUTO_MODE, 0) // pas de programmation : reste allumé
            Settings.Secure.putInt(r, NIGHT_TEMPERATURE, Prefs.temperature(c))
            Settings.Secure.putInt(r, NIGHT_ACTIVATED, 1)
        } else {
            Settings.Secure.putInt(r, NIGHT_ACTIVATED, 0)
        }
    }

    fun applyTemperature(c: Context) {
        if (!Prefs.isActive(c) || !hasPermission(c)) return
        Settings.Secure.putInt(c.contentResolver, NIGHT_TEMPERATURE, Prefs.temperature(c))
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

object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("greenscale", Context.MODE_PRIVATE)

    /** Mode de correction des couleurs (0 = monochrome, 11/12/13 = protan/deutan/tritan). */
    fun mode(c: Context) = sp(c).getInt("mode", 0)
    fun setMode(c: Context, v: Int) = sp(c).edit().putInt("mode", v).apply()

    /** Teinte ambre via l'Éclairage nocturne. */
    fun amber(c: Context) = sp(c).getBoolean("amber", true)
    fun setAmber(c: Context, v: Boolean) = sp(c).edit().putBoolean("amber", v).apply()

    /** Température de l'Éclairage nocturne (K) : bas = orange profond, haut = jaune pâle. */
    fun temperature(c: Context) = sp(c).getInt("temperature", 2400)
    fun setTemperature(c: Context, v: Int) = sp(c).edit().putInt("temperature", v).apply()

    /** Luminosité du blanc, en %. */
    fun white(c: Context) = sp(c).getInt("white", 100)
    fun setWhite(c: Context, v: Int) = sp(c).edit().putInt("white", v).apply()

    /** Lueur des noirs (le « noir » d'un vieux tube n'est jamais totalement noir), en %. */
    fun black(c: Context) = sp(c).getInt("black", 4)
    fun setBlack(c: Context, v: Int) = sp(c).edit().putInt("black", v).apply()

    /** Opacité des lignes de balayage, en %. */
    fun scanlines(c: Context) = sp(c).getInt("scanlines", 15)
    fun setScanlines(c: Context, v: Int) = sp(c).edit().putInt("scanlines", v).apply()

    /** Bande de balayage animée. */
    fun roll(c: Context) = sp(c).getBoolean("roll", true)
    fun setRoll(c: Context, v: Boolean) = sp(c).edit().putBoolean("roll", v).apply()

    /** Durée d'un passage de la bande, en secondes (petit = rapide). */
    fun rollSpeed(c: Context) = sp(c).getInt("roll_speed", 8)
    fun setRollSpeed(c: Context, v: Int) = sp(c).edit().putInt("roll_speed", v).apply()

    /** Éclat de la bande, en %. */
    fun rollIntensity(c: Context) = sp(c).getInt("roll_intensity", 10)
    fun setRollIntensity(c: Context, v: Int) = sp(c).edit().putInt("roll_intensity", v).apply()

    /** Épaisseur de la bande, en % de la hauteur d'écran. */
    fun rollSize(c: Context) = sp(c).getInt("roll_size", 3)
    fun setRollSize(c: Context, v: Int) = sp(c).edit().putInt("roll_size", v).apply()

    /** Amplitude du scintillement, en %. */
    fun flicker(c: Context) = sp(c).getInt("flicker", 0)
    fun setFlicker(c: Context, v: Int) = sp(c).edit().putInt("flicker", v).apply()

    fun isActive(c: Context) = sp(c).getBoolean("active", false)
    fun setActive(c: Context, v: Boolean) = sp(c).edit().putBoolean("active", v).apply()
}
