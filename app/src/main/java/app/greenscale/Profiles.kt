package app.greenscale

import android.content.Context
import org.json.JSONObject

/** Profils : instantanés nommés de tous les réglages (sauf les exceptions par app). */
object Profiles {

    private const val KEY = "profiles"
    private const val CURRENT = "current_profile"

    fun all(c: Context): LinkedHashMap<String, JSONObject> {
        ensureDefaults(c)
        val json = runCatching { JSONObject(Prefs.sp(c).getString(KEY, "{}") ?: "{}") }
            .getOrElse { JSONObject() }
        val map = LinkedHashMap<String, JSONObject>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            json.optJSONObject(k)?.let { map[k] = it }
        }
        return map
    }

    fun save(c: Context, name: String) {
        val map = all(c)
        map[name] = Prefs.snapshot(c)
        write(c, map)
        setCurrent(c, name)
    }

    fun delete(c: Context, name: String) {
        val map = all(c)
        map.remove(name)
        write(c, map)
        if (current(c) == name) setCurrent(c, null)
    }

    /** Charge un profil et l'applique immédiatement (couleur + effets). */
    fun load(c: Context, name: String): Boolean {
        val o = all(c)[name] ?: return false
        Prefs.restore(c, o)
        setCurrent(c, name)
        runCatching { Filter.applySystem(c) }
        OverlayService.instance?.refresh()
        return true
    }

    /** Passe au profil suivant (tuile « Profil »). */
    fun next(c: Context): String? {
        val names = all(c).keys.toList()
        if (names.isEmpty()) return null
        val i = names.indexOf(current(c))
        val name = names[(i + 1) % names.size]
        load(c, name)
        return name
    }

    fun current(c: Context): String? = Prefs.sp(c).getString(CURRENT, null)

    fun setCurrent(c: Context, name: String?) = Prefs.sp(c).edit().putString(CURRENT, name).apply()

    private fun write(c: Context, map: Map<String, JSONObject>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        Prefs.sp(c).edit().putString(KEY, o.toString()).apply()
    }

    /** Trois profils de départ, créés au premier lancement. */
    private fun ensureDefaults(c: Context) {
        val sp = Prefs.sp(c)
        if (sp.contains(KEY)) return
        val d = JSONObject()
        d.put(
            "Ambre P3",
            JSONObject().put("mode", 0).put("amber", true).put("temperature", 2400)
                .put("scanlines", 20).put("roll", true).put("vignette", 30).put("crt_on", true)
        )
        d.put(
            "Gris sobre",
            JSONObject().put("mode", 0).put("amber", false).put("scanlines", 0).put("roll", false)
        )
        d.put(
            "Tritan rétro",
            JSONObject().put("mode", 13).put("amber", false).put("scanlines", 25).put("roll", true)
                .put("vignette", 25).put("mask", 15)
        )
        sp.edit().putString(KEY, d.toString()).apply()
    }
}
