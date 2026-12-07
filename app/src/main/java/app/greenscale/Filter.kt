package app.greenscale

import android.content.Context
import android.provider.Settings

/** Une teinte d'écran : couleur du "phosphore" quand le pixel est blanc. */
data class Preset(val id: String, val label: String, val r: Float, val g: Float, val b: Float)

object Filter {

    val PRESETS = listOf(
        Preset("launcher", "Vert launcher", 0.42f, 0.88f, 0.54f),
        Preset("p1", "Vert phosphore P1", 0.20f, 1.00f, 0.30f),
        Preset("amber", "Ambre P3", 1.00f, 0.69f, 0.00f),
        Preset("mono", "Noir et blanc", 1.00f, 1.00f, 1.00f),
    )

    // Luminance perçue (Rec. 709), comme le mode niveaux de gris d'Android.
    private val LUM = floatArrayOf(0.2126f, 0.7152f, 0.0722f)

    /**
     * Matrice 4x4 en ordre colonne (format attendu par SurfaceFlinger, transaction 1015).
     * sortie = teinte * (noirs + luminance * (max - noirs))
     *
     * @param gainPct luminosité du blanc, 50..100 %
     * @param liftPct éclat des noirs, 0..15 %
     */
    fun matrix(p: Preset, gainPct: Int, liftPct: Int): FloatArray {
        val gain = gainPct / 100f
        val lift = liftPct / 100f
        val tint = floatArrayOf(p.r, p.g, p.b)
        val m = FloatArray(16)
        for (col in 0..2) {
            for (row in 0..2) {
                m[col * 4 + row] = LUM[col] * tint[row] * (gain - lift)
            }
        }
        // Colonne 4 : décalage constant (noirs légèrement teintés), alpha = 1.
        m[12] = tint[0] * lift
        m[13] = tint[1] * lift
        m[14] = tint[2] * lift
        m[15] = 1f
        return m
    }

    fun enable(c: Context) {
        ShizukuBridge.setColorMatrix(matrix(Prefs.preset(c), Prefs.gain(c), Prefs.lift(c)))
        Prefs.setActive(c, true)
    }

    fun disable(c: Context) {
        ShizukuBridge.setColorMatrix(null)
        Prefs.setActive(c, false)
    }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("greenscale", Context.MODE_PRIVATE)

    fun preset(c: Context): Preset {
        val id = sp(c).getString("preset", "launcher")
        return Filter.PRESETS.firstOrNull { it.id == id } ?: Filter.PRESETS[0]
    }

    fun setPreset(c: Context, id: String) = sp(c).edit().putString("preset", id).apply()

    fun gain(c: Context) = sp(c).getInt("gain", 96)
    fun setGain(c: Context, v: Int) = sp(c).edit().putInt("gain", v).apply()

    fun lift(c: Context) = sp(c).getInt("lift", 5)
    fun setLift(c: Context, v: Int) = sp(c).edit().putInt("lift", v).apply()

    /** Le filtre disparaît au redémarrage : on mémorise le numéro de démarrage où il a été posé. */
    fun isActive(c: Context): Boolean {
        val s = sp(c)
        return s.getBoolean("active", false) && s.getInt("boot", -2) == bootCount(c)
    }

    fun setActive(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("active", v).putInt("boot", bootCount(c)).apply()
    }

    private fun bootCount(c: Context): Int =
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
}
