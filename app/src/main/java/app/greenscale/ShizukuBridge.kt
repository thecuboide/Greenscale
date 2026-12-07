package app.greenscale

import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Envoie la matrice de couleur à SurfaceFlinger avec les droits "shell" de Shizuku.
 * Équivalent de : service call SurfaceFlinger 1015 i32 1 f ... (16 valeurs)
 */
object ShizukuBridge {

    private const val SF_TRANSACTION_COLOR_MATRIX = 1015
    private const val SF_DESCRIPTOR = "android.ui.ISurfaceComposer"

    enum class State { NOT_RUNNING, NO_PERMISSION, UNSUPPORTED, READY }

    fun state(): State = try {
        when {
            !Shizuku.pingBinder() -> State.NOT_RUNNING
            Shizuku.isPreV11() -> State.UNSUPPORTED
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> State.READY
            else -> State.NO_PERMISSION
        }
    } catch (e: Throwable) {
        State.NOT_RUNNING
    }

    /** @param m 16 valeurs, ou null pour retirer le filtre. Lève une exception en cas d'échec. */
    fun setColorMatrix(m: FloatArray?) {
        require(m == null || m.size == 16)
        val raw = SystemServiceHelper.getSystemService("SurfaceFlinger")
            ?: throw IllegalStateException("service SurfaceFlinger introuvable")
        val binder = ShizukuBinderWrapper(raw)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SF_DESCRIPTOR)
            if (m != null) {
                data.writeInt(1)
                for (v in m) data.writeFloat(v)
            } else {
                data.writeInt(0)
            }
            val ok = binder.transact(SF_TRANSACTION_COLOR_MATRIX, data, reply, 0)
            if (!ok) throw IllegalStateException("SurfaceFlinger a refusé la transaction 1015")
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** Attend que le binder Shizuku arrive (au lancement de l'app il met parfois un instant). */
    fun whenReady(timeoutMs: Long, callback: (Boolean) -> Unit) {
        if (Shizuku.pingBinder()) {
            callback(true)
            return
        }
        val main = Handler(Looper.getMainLooper())
        var done = false
        var listener: Shizuku.OnBinderReceivedListener? = null
        val finish = { ok: Boolean ->
            if (!done) {
                done = true
                listener?.let { Shizuku.removeBinderReceivedListener(it) }
                callback(ok)
            }
        }
        val l = Shizuku.OnBinderReceivedListener { main.post { finish(true) } }
        listener = l
        Shizuku.addBinderReceivedListenerSticky(l)
        main.postDelayed({ finish(false) }, timeoutMs)
    }
}
