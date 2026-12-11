package cl.rico.app.trabajo

import cl.rico.app.datos.AlertaBot
import cl.rico.app.datos.AlertaStopsAvisada
import cl.rico.app.datos.DecisionBot
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Lógica pura (sin Android) de los avisos en segundo plano; se prueba en JVM. */

internal const val HORA_STOPS_UTC = 21
internal const val MINUTO_STOPS_UTC = 45

private fun esFinDeSemana(dia: DayOfWeek) = dia == DayOfWeek.SATURDAY || dia == DayOfWeek.SUNDAY

/** Tiempo hasta las 21:45 UTC del siguiente día hábil (lunes a viernes); si hoy es hábil y aún no pasa, es hoy. */
internal fun retrasoHastaStops(ahora: Instant): Duration {
    val utc = ahora.atZone(ZoneOffset.UTC)
    var objetivo = utc.toLocalDate().atTime(HORA_STOPS_UTC, MINUTO_STOPS_UTC).atZone(ZoneOffset.UTC)
    if (!objetivo.toInstant().isAfter(ahora)) objetivo = objetivo.plusDays(1)
    while (esFinDeSemana(objetivo.dayOfWeek)) objetivo = objetivo.plusDays(1)
    return Duration.between(ahora, objetivo.toInstant())
}

/**
 * ¿La ejecución corresponde a un día hábil? Se descuentan 2 h para que una ejecución de
 * viernes 21:45 retrasada pasada la medianoche UTC aún cuente como viernes.
 */
internal fun esDiaHabilStops(ahora: Instant): Boolean =
    !esFinDeSemana(ahora.minus(Duration.ofHours(2)).atZone(ZoneOffset.UTC).dayOfWeek)

/** Une alertas por símbolo; si un símbolo está en ambas listas manda la calculada en vivo. */
internal fun unirAlertas(vivas: List<AlertaBot>, delBot: List<AlertaBot>): List<AlertaBot> {
    val mapa = LinkedHashMap<String, AlertaBot>()
    for (a in delBot) mapa[a.simbolo.uppercase()] = a
    for (a in vivas) mapa[a.simbolo.uppercase()] = a
    return mapa.values.filter { it.simbolo.isNotBlank() }
}

/** Alertas aún no avisadas: si la fecha guardada es la de hoy, solo los tickers que faltan; otro día, todas. */
internal fun alertasNuevas(alertas: List<AlertaBot>, previa: AlertaStopsAvisada?, hoy: String): List<AlertaBot> {
    val yaAvisados = if (previa != null && previa.fecha == hoy) previa.tickers else emptySet()
    return alertas.filter { it.simbolo.uppercase() !in yaAvisados }
}

/** Normaliza un tag ("v1.0.12", "app-1.0.12") a su número de versión ("1.0.12"). */
internal fun normalizarVersion(tag: String): String {
    val t = tag.trim()
    return Regex("""\d+(\.\d+)+""").find(t)?.value ?: t.removePrefix("v").removePrefix("V")
}

/** Hay versión nueva si el tag difiere de la instalada y no se avisó ya de ese mismo tag. */
internal fun hayVersionNueva(tag: String?, instalada: String, ultimoTagAvisado: String?): Boolean {
    if (tag.isNullOrBlank()) return false
    if (normalizarVersion(tag) == normalizarVersion(instalada)) return false
    return tag != ultimoTagAvisado
}

/** Compra del mes pendiente de avisar: sin registrar, con montos > 0 y fecha de generación nueva. */
internal fun debeAvisarCompra(decision: DecisionBot, generadoEn: String, ultimaCompraAvisada: String?): Boolean {
    if (decision.compraMesRegistrada != null) return false
    val hayMontos = (decision.etf?.monto ?: 0.0) > 0.0 || decision.acciones.any { it.monto > 0.0 }
    if (!hayMontos) return false
    return generadoEn.isNotBlank() && generadoEn != ultimaCompraAvisada
}
