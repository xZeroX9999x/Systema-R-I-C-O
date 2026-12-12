package cl.rico.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import cl.rico.app.ui.tema.RicoAmarillo
import cl.rico.app.ui.tema.RicoRojo
import cl.rico.app.ui.tema.RicoVerde
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

/** Color de la acción ATR: SALIR rojo, VENDER ámbar, MANTENER verde. */
fun colorAccionAtr(accion: String?): Color = when {
    accion == null -> Color.Gray
    accion.startsWith("SALIR") -> RicoRojo
    accion.startsWith("VENDER") -> RicoAmarillo
    else -> RicoVerde
}

private fun simbolos() = DecimalFormatSymbols(Locale.US).apply {
    groupingSeparator = '.'
    decimalSeparator = ','
}

private fun patron(decimales: Int) =
    "#,##0" + if (decimales > 0) "." + "0".repeat(decimales) else ""

/** Número con separador de miles "." y coma decimal; "—" si es nulo o no finito. */
fun formatoNumero(v: Double?, decimales: Int = 2): String {
    if (v == null || !v.isFinite()) return "—"
    return DecimalFormat(patron(decimales), simbolos()).format(v)
}

/** CLP sin decimales: "$12.500" (negativos "-$12.500"). */
fun formatoClp(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    val redondeado = Math.round(v)
    val texto = DecimalFormat("#,##0", simbolos()).format(abs(redondeado))
    return (if (redondeado < 0) "-" else "") + "\$" + texto
}

fun formatoClp(v: Int): String = formatoClp(v.toDouble())

/** USD con 2 decimales: "US$1.234,56". */
fun formatoUsd(v: Double?, decimales: Int = 2): String {
    if (v == null || !v.isFinite()) return "—"
    val texto = DecimalFormat(patron(decimales), simbolos()).format(abs(v))
    return (if (v < 0) "-" else "") + "US\$" + texto
}

/** Porcentaje con signo explícito: "+1,5%". */
fun formatoPct(v: Double?, decimales: Int = 1, conSigno: Boolean = true): String {
    if (v == null || !v.isFinite()) return "—"
    val texto = DecimalFormat(patron(decimales), simbolos()).format(v)
    return (if (conSigno && v > 0) "+" else "") + texto + "%"
}

/** Precio con la moneda del instrumento. */
fun formatoPrecio(v: Double?, moneda: String = "USD"): String =
    if (moneda.equals("USD", ignoreCase = true)) formatoUsd(v) else formatoNumero(v, 2) + " " + moneda

/** Días transcurridos desde un instante ISO 8601 (null si no se puede interpretar). */
fun diasDesde(iso: String): Long? =
    try {
        Duration.between(Instant.parse(iso), Instant.now()).toDays()
    } catch (e: Exception) {
        null
    }

fun etiquetaOrigen(origen: cl.rico.app.datos.Origen): String =
    if (origen == cl.rico.app.datos.Origen.RED) "RED" else "CACHÉ"

@Composable
fun colorSigno(v: Double?): Color = when {
    v == null || !v.isFinite() -> MaterialTheme.colorScheme.onSurfaceVariant
    v > 0.0 -> RicoVerde
    v < 0.0 -> RicoRojo
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

fun colorSenal(senal: String): Color = when (senal.uppercase()) {
    "COMPRAR", "DCA MENSUAL" -> RicoVerde
    "VENDER", "TRAILING STOP", "PAUSAR DCA" -> RicoRojo
    else -> RicoAmarillo
}

fun colorRegimen(estado: String): Color = when (estado.uppercase()) {
    "NORMAL" -> RicoVerde
    "CAUTELA" -> RicoAmarillo
    else -> RicoRojo
}

// --- ayudas para JSON libre (backtest, comparacion_vt) -------------------------------------

fun JsonElement?.comoObjeto(): JsonObject? = this as? JsonObject

fun JsonObject?.numero(clave: String): Double? =
    (this?.get(clave) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull

fun JsonObject?.texto(clave: String): String? =
    (this?.get(clave) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
