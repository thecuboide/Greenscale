package app.greenscale

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/** Couleur du voile posé par-dessus l'écran en niveaux de gris. */
data class Preset(val id: String, val label: String, val color: Int)

/**
 * Mode sans root :
 * 1. niveaux de gris d'Android (correction des couleurs, mode monochromie) ;
 * 2. voile coloré semi-transparent affiché par le service d'accessibilité.
 */
object Filter {

    val PRESETS = listOf(
        Preset("launcher", "Vert launcher", 0xFF1FA544.toInt()),
        Preset("p1", "Vert phosphore P1", 0xFF00C83C.toInt()),
        Preset("amber", "Ambre P3", 0xFFFF9A00.toInt()),
    )

    private const val DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
    private const val DALTONIZER_MODE = "accessibility_display_daltonizer"
    private const val MODE_MONOCHROMACY = 0

    fun hasPermission(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun enable(c: Context) {
        val r = c.contentResolver
        Settings.Secure.putInt(r, DALTONIZER_MODE, MODE_MONOCHROMACY)
        Settings.Secure.putInt(r, DALTONIZER_ENABLED, 1)
        ensureOverlayServiceEnabled(c)
        Prefs.setActive(c, true)
        OverlayService.instance?.refresh()
    }

    fun disable(c: Context) {
        Settings.Secure.putInt(c.contentResolver, DALTONIZER_ENABLED, 0)
        Prefs.setActive(c, false)
        OverlayService.instance?.refresh()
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
    private fun sp(c: Context) = c.getSharedPreferences("greenscale", Context.MODE_PRIVATE)

    fun preset(c: Context): Preset {
        val id = sp(c).getString("preset", "launcher")
        return Filter.PRESETS.firstOrNull { it.id == id } ?: Filter.PRESETS[0]
    }

    fun setPreset(c: Context, id: String) = sp(c).edit().putString("preset", id).apply()

    /** Opacité du voile, en %. */
    fun intensity(c: Context) = sp(c).getInt("intensity", 40)
    fun setIntensity(c: Context, v: Int) = sp(c).edit().putInt("intensity", v).apply()

    fun isActive(c: Context) = sp(c).getBoolean("active", false)
    fun setActive(c: Context, v: Boolean) = sp(c).edit().putBoolean("active", v).apply()
}
