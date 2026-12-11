package cl.rico.app.dominio

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Posición de compra conocida (de operaciones.csv / estado.json "posiciones"). */
data class Compra(val precioCompra: Double, val fechaCompra: LocalDate?)

/** Alerta de venta por fases de RSI. */
@Serializable
data class AlertaVenta(
    val fase: String,
    @SerialName("pct_vender") val pctVender: Int,
    val etiqueta: String,
    val rsi: Double,
)

/** Resultado de analizar un activo; mismas claves que "activos" de estado.json. */
@Serializable
data class ResultadoActivo(
    val simbolo: String = "",
    val tipo: String = "",
    val precio: Double = 0.0,
    val rsi: Double = 0.0,
    @SerialName("rsi_semanal") val rsiSemanal: Double = 0.0,
    @SerialName("rsi_mensual") val rsiMensual: Double = 0.0,
    @SerialName("momentum_3m") val momentum3m: Double? = null,
    @SerialName("momentum_6m") val momentum6m: Double? = null,
    @SerialName("momentum_12m") val momentum12m: Double? = null,
    val ma20: Double? = null,
    val ma50: Double? = null,
    val ma200: Double? = null,
    val volatilidad: Double = 0.0,
    @SerialName("vol_ratio") val volRatio: Double = 1.0,
    val tendencia: String = "SIN DATOS",
    @SerialName("max_52") val max52: Double = 0.0,
    @SerialName("distancia_max") val distanciaMax: Double = 0.0,
    @SerialName("distancia_ma200") val distanciaMa200: Double = 0.0,
    @SerialName("surge_semanal") val surgeSemanal: Double = 0.0,
    val score: Double = 0.0,
    val senal: String = "",
    val razon: String = "",
    @SerialName("circuit_breaker") val circuitBreaker: Boolean = false,
    @SerialName("alerta_venta") val alertaVenta: AlertaVenta? = null,
    @SerialName("trailing_stop") val trailingStop: Boolean = false,
    @SerialName("caida_desde_compra") val caidaDesdeCompra: Double? = null,
)

/** Datos limpios (sin NaN en cierres) listos para calcular. */
private class DatosLimpios(val fechas: List<LocalDate>, val precios: DoubleArray, val volumenes: DoubleArray)

private fun limpiar(serie: SerieDiaria): DatosLimpios {
    val idx = serie.cierres.indices.filter { !serie.cierres[it].isNaN() }
    return DatosLimpios(
        idx.map { serie.fechas[it] },
        DoubleArray(idx.size) { serie.cierres[idx[it]] },
        DoubleArray(idx.size) { serie.volumenes[idx[it]] },
    )
}

/** ETF diversificado: no genera VENTA por RSI. Requiere ≥252 datos (recorte previo de 2 años). */
fun analizarEtf(simbolo: String, serie: SerieDiaria, cfg: ConfigRico): ResultadoActivo? {
    if (serie.tamano == 0 || serie.tamano < 252) return null
    val d = limpiar(serie)
    if (d.precios.isEmpty()) return null
    val precios = d.precios
    val precioActual = redondearPy(precios.last(), 2)
    if (precioActual.isNaN()) return null

    val rsiDiario = calcularRsi(precios, 14)
    val rsiSemanal = calcularRsiSemanal(precios, d.fechas, 14)
    val rsiMensual = calcularRsiMensual(precios, d.fechas, 14)

    val mom6 = calcularMomentum(precios, cfg.etfMomentumCortoMeses)
    val mom12 = calcularMomentum(precios, cfg.etfMomentumLargoMeses)

    val ma20 = calcularMa(precios, 20)
    val ma50 = calcularMa(precios, 50)
    val ma200 = calcularMa(precios, 200)

    val volatilidad = calcularVolatilidad(precios, 30)
    val volRatio = calcularVolumenRatio(d.volumenes, 20)
    val max52 = calcularMax52Semanas(precios)
    val distMax = calcularDistanciaMax(precioActual, max52)
    val distMa200 = distanciaSobreMa200(precioActual, ma200)

    val tendencia = calcularTendencia(precioActual, ma200)

    val scoreMomentum = 0.6 * mom6 + 0.4 * mom12
    val bonus = when (tendencia) {
        "ALCISTA" -> 5
        "BAJISTA" -> -5
        else -> 0
    }
    val score = redondearPy(scoreMomentum + bonus, 2)

    val circuitBreaker = rsiMensual >= cfg.etfPausaRsiMensual && distMa200 >= cfg.etfPausaDistMa200Pct

    val senal: String
    val razon: String
    if (circuitBreaker) {
        senal = "PAUSAR DCA"
        razon = "Burbuja: RSI mensual ${pyStr(rsiMensual)} + ${pyStr(distMa200)}% sobre MA200"
    } else {
        senal = "DCA MENSUAL"
        razon = "Mom 6m: ${pyStr(mom6)}% | Mom 12m: ${pyStr(mom12)}% | $tendencia"
    }

    return ResultadoActivo(
        simbolo = simbolo, tipo = "ETF", precio = precioActual,
        rsi = rsiDiario, rsiSemanal = rsiSemanal, rsiMensual = rsiMensual,
        momentum6m = mom6, momentum12m = mom12,
        ma20 = ma20, ma50 = ma50, ma200 = ma200,
        volatilidad = volatilidad, volRatio = volRatio, tendencia = tendencia,
        max52 = max52, distanciaMax = distMax, distanciaMa200 = distMa200,
        surgeSemanal = detectarSurgeSemanal(precios),
        score = score, senal = senal, razon = razon,
        circuitBreaker = circuitBreaker, alertaVenta = null, trailingStop = false,
    )
}

/**
 * Acción individual: RSI + filtro de momentum + trailing stop (solo con posición).
 * Requiere ≥50 datos (recorte previo de 1 año).
 */
fun analizarAccion(
    simbolo: String,
    serie: SerieDiaria,
    historicoCompras: Map<String, Compra>?,
    cfg: ConfigRico,
): ResultadoActivo? {
    if (serie.tamano == 0 || serie.tamano < 50) return null
    val d = limpiar(serie)
    if (d.precios.isEmpty()) return null
    val precios = d.precios
    val precioActual = redondearPy(precios.last(), 2)
    if (precioActual.isNaN()) return null

    val rsiDiario = calcularRsi(precios, 14)
    val rsiSemanal = calcularRsiSemanal(precios, d.fechas, 14)

    val mom3 = calcularMomentum(precios, 3)
    val mom6 = calcularMomentum(precios, 6)
    val mom12 = calcularMomentum(precios, 12)

    val ma20 = calcularMa(precios, 20)
    val ma200 = calcularMa(precios, 200)

    val volatilidad = calcularVolatilidad(precios, 30)
    val volRatio = calcularVolumenRatio(d.volumenes, 20)
    val surge = detectarSurgeSemanal(precios)
    val max52 = calcularMax52Semanas(precios)
    val distMax = calcularDistanciaMax(precioActual, max52)

    // Python: `precio_actual > ma200 if ma200 else None` (None o 0 → None)
    val sobreMa200: Boolean? = if (ma200 != null && ma200 != 0.0) precioActual > ma200 else null

    val tendencia = calcularTendencia(precioActual, ma200)

    var score = 100 - rsiDiario
    if (sobreMa200 == true) score += 10 else if (sobreMa200 == false) score -= 15
    if (volRatio >= 1.2) score += 5 else if (volRatio < cfg.accionVolumenMinRatio) score -= 10
    if (volatilidad > 50) score -= 8
    if (mom3 < cfg.accionMomentumMin3m) score -= 15
    if (mom6 > 10) score += 5
    score = redondearPy(score, 2)

    val surgeActivo = surge >= cfg.accionSurgePctSemanal && rsiDiario >= cfg.accionSurgeRsiMin

    var alerta: AlertaVenta? = null
    if (surgeActivo || rsiDiario >= cfg.fase("FASE_1").rsi) {
        for (clave in listOf("FASE_3", "FASE_2", "FASE_1")) {
            val fase = cfg.fase(clave)
            if (rsiDiario >= fase.rsi) {
                alerta = AlertaVenta(clave, fase.venderPct, fase.etiqueta, rsiDiario)
                break
            }
        }
    }

    // Trailing stop: solo con posición abierta, desde la fecha de compra (fallback: últimos 126 datos).
    var trailing = false
    var caida = 0.0
    val compra = historicoCompras?.get(simbolo)
    if (compra != null) {
        var desdeCompra = precios.copyOfRange(precios.size - minOf(126, precios.size), precios.size)
        val fc = compra.fechaCompra
        if (fc != null) {
            val idx = d.fechas.indices.filter { !d.fechas[it].isBefore(fc) }
            if (idx.isNotEmpty()) desdeCompra = DoubleArray(idx.size) { precios[idx[it]] }
        }
        val maxDesdeCompra = desdeCompra.max()
        if (maxDesdeCompra > 0) {
            caida = redondearPy(((maxDesdeCompra - precioActual) / maxDesdeCompra) * 100, 2)
        }
        trailing = caida >= cfg.accionTrailingStopPct
    }

    var senal = "COMPRAR"
    var razon = ""
    if (rsiDiario > cfg.accionRsiMaxCompra) {
        senal = "ESPERAR"
        razon = "RSI alto (${pyStr(rsiDiario)})"
    } else if (mom3 < cfg.accionMomentumMin3m) {
        senal = "PRECAUCION"
        razon = "Momentum 3m negativo (${pyStr(mom3)}%) — no atrapar cuchillo"
    } else if (sobreMa200 == false) {
        senal = "PRECAUCION"
        razon = "Bajo MA200 — tendencia bajista"
    } else if (volRatio < cfg.accionVolumenMinRatio) {
        senal = "SENAL DEBIL"
        razon = "Volumen seco (ratio ${pyStr(volRatio)})"
    }

    if (alerta != null) {
        senal = "VENDER"
        razon = alerta.etiqueta
    }

    if (trailing) {
        senal = "TRAILING STOP"
        razon = "Caída de ${pyStr(caida)}% desde el máximo posterior a la compra"
    }

    return ResultadoActivo(
        simbolo = simbolo, tipo = "ACCION", precio = precioActual,
        rsi = rsiDiario, rsiSemanal = rsiSemanal, rsiMensual = 0.0,
        momentum3m = mom3, momentum6m = mom6, momentum12m = mom12,
        ma20 = ma20, ma50 = null, ma200 = ma200,
        volatilidad = volatilidad, volRatio = volRatio, tendencia = tendencia,
        max52 = max52, distanciaMax = distMax,
        distanciaMa200 = distanciaSobreMa200(precioActual, ma200),
        surgeSemanal = surge, score = score, senal = senal, razon = razon,
        circuitBreaker = false, alertaVenta = alerta, trailingStop = trailing,
        caidaDesdeCompra = caida,
    )
}
