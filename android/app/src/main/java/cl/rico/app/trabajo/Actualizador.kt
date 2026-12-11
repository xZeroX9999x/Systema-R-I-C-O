package cl.rico.app.trabajo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import cl.rico.app.RicoApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object Actualizador {
    private const val PAQUETE = "cl.rico.app"
    private const val AUTORIDAD = "cl.rico.app.archivos"
    private const val MIME_APK = "application/vnd.android.package-archive"

    suspend fun descargarEInstalar(context: Context, urlApk: String, version: String): Result<Unit> {
        val app = context.applicationContext
        val preparado: Result<File> = withContext(Dispatchers.IO) {
            try {
                Result.success(descargar(app, urlApk, version))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        val apk = preparado.getOrElse { return Result.failure(it) }

        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            val ajustes = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return abrir(app, ajustes, "Permite instalar apps de esta fuente y vuelve a intentar")
        }
        val uri = FileProvider.getUriForFile(app, AUTORIDAD, apk)
        val instalar = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MIME_APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return abrir(app, instalar, null)
    }

    /** Lanza el intent en el hilo principal. Si [mensajeFallo] no es null, el resultado es siempre un fallo con ese mensaje. */
    private suspend fun abrir(app: Context, intent: Intent, mensajeFallo: String?): Result<Unit> =
        withContext(Dispatchers.Main) {
            try {
                app.startActivity(intent)
                if (mensajeFallo != null) Result.failure(Exception(mensajeFallo)) else Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(Exception(mensajeFallo ?: "No se pudo abrir el instalador de paquetes.", e))
            }
        }

    private fun descargar(app: Context, urlApk: String, version: String): File {
        if (!urlApk.startsWith("https://")) throw IOException("La URL de descarga no es segura (https).")
        val dir = File(app.cacheDir, "actualizaciones").apply { mkdirs() }
        val segura = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destino = File(dir, "rico-$segura.apk")
        dir.listFiles()?.forEach { it.delete() }

        val cliente = (app as RicoApp).contenedor.clienteHttp.newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val parcial = File(dir, "rico-$segura.apk.part")
        try {
            cliente.newCall(Request.Builder().url(urlApk).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("La descarga falló (HTTP ${r.code}).")
                r.body.byteStream().use { entrada -> parcial.outputStream().use { entrada.copyTo(it) } }
            }
            if (parcial.length() == 0L) throw IOException("El archivo descargado está vacío.")
            if (!parcial.renameTo(destino)) throw IOException("No se pudo guardar el APK descargado.")
        } catch (e: IOException) {
            parcial.delete()
            throw IOException(e.message ?: "Sin conexión o descarga interrumpida.", e)
        }

        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageArchiveInfo(destino.absolutePath, 0)
        if (info == null || info.packageName != PAQUETE) {
            destino.delete()
            throw IOException("El archivo descargado no es un APK válido de R-I-C-O.")
        }
        return destino
    }
}
