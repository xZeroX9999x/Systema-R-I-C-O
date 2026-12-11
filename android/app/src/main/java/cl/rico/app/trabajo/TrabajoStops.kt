package cl.rico.app.trabajo

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cl.rico.app.RicoApp
import cl.rico.app.datos.AlertaBot
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Revisa los stops tras el cierre de mercado (lunes a viernes) y avisa de las alertas nuevas. */
class TrabajoStops(contexto: Context, parametros: WorkerParameters) : CoroutineWorker(contexto, parametros) {

    override suspend fun doWork(): Result {
        val ahora = Instant.now()
        if (!esDiaHabilStops(ahora)) return Result.success()
        val contenedor = (applicationContext as RicoApp).contenedor
        val prefs = contenedor.preferencias
        if (!prefs.avisosActuales().stops) return Result.success()
        return try {
            val repo = contenedor.repositorio
            val hoy = ahora.atZone(ZoneOffset.UTC).toLocalDate()
            val vivas = repo.revisarStops()
            val stopsBot = repo.cargarStops()
            val delBot = if (stopsBot != null && esReciente(stopsBot.generadoEn, hoy)) stopsBot.alertas else emptyList()
            val todas = unirAlertas(vivas, delBot)
            val hoyTexto = hoy.toString()
            val previa = prefs.ultimaAlertaStopsAvisada()
            val nuevas = alertasNuevas(todas, previa, hoyTexto)
            if (nuevas.isNotEmpty()) {
                notificarAlertas(nuevas)
                val anteriores = if (previa != null && previa.fecha == hoyTexto) previa.tickers else emptySet()
                prefs.guardarAlertaStopsAvisada(hoyTexto, anteriores + nuevas.map { it.simbolo.uppercase() })
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount >= 3) Result.success() else Result.retry()
        }
    }

    /** El stops.json del bot solo cuenta si se generó hoy o en los 3 días previos (fin de semana). */
    private fun esReciente(generadoEn: String, hoy: LocalDate): Boolean {
        val f = runCatching { LocalDate.parse(generadoEn.take(10)) }.getOrNull() ?: return false
        return !f.isBefore(hoy.minusDays(3))
    }

    private fun accionSugerida(a: AlertaBot): String =
        if (a.tipo.contains("TRAILING", ignoreCase = true)) "Acción sugerida: vender (stop activado)."
        else "Acción sugerida: revisar y considerar vender."

    private fun notificarAlertas(nuevas: List<AlertaBot>) {
        if (nuevas.size > 3) {
            val lista = nuevas.joinToString(", ") { it.simbolo }
            Notificaciones.notificar(
                applicationContext, Notificaciones.CANAL_ALERTAS, Notificaciones.ID_RESUMEN_STOPS,
                "${nuevas.size} alertas de stops", "Activos con alerta: $lista. Revisa cada uno en la app.", "inicio",
            )
            return
        }
        for (a in nuevas) {
            val sim = a.simbolo.uppercase()
            Notificaciones.notificar(
                applicationContext, Notificaciones.CANAL_ALERTAS, 1000 + (sim.hashCode() and 0xFFFF),
                "${a.tipo}: $sim", "${a.detalle}. ${accionSugerida(a)}", "activo/$sim",
            )
        }
    }
}
