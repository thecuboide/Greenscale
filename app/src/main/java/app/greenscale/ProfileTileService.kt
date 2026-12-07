package app.greenscale

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Tuile « Profil » : chaque appui passe au profil suivant. */
class ProfileTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        Profiles.next(this)
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        tile.label = "Profil"
        tile.state = if (Prefs.isActive(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = Profiles.current(this) ?: "Personnalisé"
        }
        tile.updateTile()
    }
}
