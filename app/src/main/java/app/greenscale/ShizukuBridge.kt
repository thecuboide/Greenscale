package app.greenscale

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Shizuku ne sert qu'une fois : accorder à l'app la permission WRITE_SECURE_SETTINGS
 * (équivalent de « adb shell pm grant app.greenscale android.permission.WRITE_SECURE_SETTINGS »).
 */
object ShizukuBridge {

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

    /** Lance une commande avec les droits shell. Bloquant : à appeler hors du thread principal. */
    fun exec(vararg cmd: String): Pair<Int, String> {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        val process = method.invoke(null, arrayOf(*cmd), null, null) as Process
        val out = process.inputStream.bufferedReader().readText()
        val err = process.errorStream.bufferedReader().readText()
        val code = process.waitFor()
        return code to (out + err).trim()
    }

    fun grantSecureSettings(packageName: String): Pair<Int, String> =
        exec("pm", "grant", packageName, "android.permission.WRITE_SECURE_SETTINGS")
}
