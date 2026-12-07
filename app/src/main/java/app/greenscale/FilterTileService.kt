package app.greenscale

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Tuile des Réglages rapides : un appui active ou coupe le filtre. */
class FilterTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val turnOn = !Prefs.isActive(this)
        ShizukuBridge.whenReady(1500) { ready ->
            if (!ready || ShizukuBridge.state() != ShizukuBridge.State.READY) {
                openApp()
                return@whenReady
            }
            val result = runCatching { if (turnOn) Filter.enable(this) else Filter.disable(this) }
            if (result.isFailure) openApp()
            updateTile()
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val active = Prefs.isActive(this)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Greenscale"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) Prefs.preset(this).label else "Désactivé"
        }
        tile.updateTile()
    }

    /** Shizuku pas prêt ou erreur : on ouvre l'app, qui affiche le diagnostic. */
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
