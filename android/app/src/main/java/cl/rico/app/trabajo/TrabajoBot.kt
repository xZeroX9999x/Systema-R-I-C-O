package cl.rico.app.trabajo

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cl.rico.app.BuildConfig
import cl.rico.app.RicoApp
import cl.rico.app.datos.DecisionActivo
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Cada 12 h: refresca estado.json (compra del mes) y consulta si hay una versión nueva de la app. */
class TrabajoBot(contexto: Context, parametros: WorkerParameters) : CoroutineWorker(contexto, parametros) {

    private val es = Locale.forLanguageTag("es-CL")

    override suspend fun doWork(): Result {
        val contenedor = (applicationContext as RicoApp).contenedor
        val prefs = contenedor.preferencias
        val avisos = prefs.avisosActuales()
        if (!avisos.compraMes && !avisos.nuevaVersion) return Result.success()
        var fallo = false

        if (avisos.compraMes) {
            try {
                val r = contenedor.repositorio.cargarEstado(forzar = true)
                val d = r.estado.decision
                if (debeAvisarCompra(d, r.fecha, prefs.ultimaCompraAvisada())) {
                    Notificaciones.notificar(
                        applicationContext, Notificaciones.CANAL_RECOMENDACIONES, Notificaciones.ID_COMPRA,
                        "Compra del mes", textoCompra(d.etf, d.acciones, r.fecha), "inicio",
                    )
                    prefs.guardarCompraAvisada(r.fecha)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallo = true
            }
        }

        if (avisos.nuevaVersion) {
            try {
                val release = contenedor.github.ultimaRelease()
                val tag = release?.tag
                if (tag != null && hayVersionNueva(tag, BuildConfig.VERSION_NAME, prefs.ultimoTagAvisado())) {
                    Notificaciones.notificar(
                        applicationContext, Notificaciones.CANAL_ACTUALIZACIONES, Notificaciones.ID_VERSION,
                        "Nueva versión $tag", "Hay una actualización de R-I-C-O disponible.", "ajustes",
                    )
                    prefs.guardarTagAvisado(tag)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallo = true
            }
        }
        return if (fallo && runAttemptCount < 3) Result.retry() else Result.success()
    }

    private fun textoCompra(etf: DecisionActivo?, acciones: List<DecisionActivo>, fecha: String): String {
        val mes = runCatching { LocalDate.parse(fecha.take(10)).month.getDisplayName(TextStyle.FULL, es) }
            .getOrDefault("este mes")
        val partes = mutableListOf<String>()
        if (etf != null && etf.monto > 0) partes.add("${etf.simbolo ?: "ETF"} ${clp(etf.monto)}")
        val accs = acciones.filter { it.monto > 0 }.joinToString(", ") { "${it.simbolo ?: "?"} ${clp(it.monto)}" }
        if (accs.isNotEmpty()) partes.add(accs)
        return "Recomendación de compra de $mes: ${partes.joinToString(", ")}"
    }

    private fun clp(monto: Double): String = "$" + String.format(es, "%,.0f", monto)
}
