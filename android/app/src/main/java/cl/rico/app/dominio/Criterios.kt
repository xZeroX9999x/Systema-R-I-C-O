package cl.rico.app.dominio

import kotlin.math.min
import kotlin.math.max
import kotlin.math.sqrt

/** Criterio evaluado: cumple = null significa "no aplica" (sin posición). */
data class Criterio(val nombre: String, val detalle: String, val cumple: Boolean?)

/** Monto óptimo por volatilidad objetivo (modules/allocation.py). */
fun calcularMontoVolTarget(
    precio: Double,
    volAnualPct: Double,
    riesgoObjetivo: Double = 0.02,
    capital: Double = 50000.0,
): Double {
    var p = precio
    var vol = volAnualPct
    if (p <= 0) p = 100.0
    if (vol < 0.1 || vol > 100) vol = 30.0
    val volAnual = vol / 100
    val volDiaria = volAnual / sqrt(252.0)
    val montoRiesgo = capital * riesgoObjetivo
    val cantidadUsd = montoRiesgo / (volDiaria * p)
    val montoClp = cantidadUsd * p
    return max(0.0, min(montoClp, capital))
}

/** Lista de criterios (nombre, detalle "valor vs umbral", cumple) como modules/buscador.py. */
fun evaluarCriterios(
    r: ResultadoActivo,
    tipo: String,
    tienePosicion: Boolean,
    cfg: ConfigRico,
): List<Criterio> {
    val c = mutableListOf<Criterio>()

    if (tipo == "ACCION") {
        c.add(Criterio(
            "RSI diario permite comprar",
            "${pyStr(r.rsi)} vs ≤ ${cfg.accionRsiMaxCompra}",
            r.rsi <= cfg.accionRsiMaxCompra))

        val mom3 = r.momentum3m
        c.add(Criterio(
            "Momentum 3m no es cuchillo cayendo",
            "${pyStr(mom3)}% vs ≥ ${cfg.accionMomentumMin3m}%",
            mom3 != null && mom3 >= cfg.accionMomentumMin3m))

        c.add(Criterio(
            "Precio sobre MA200",
            "${pyStr(r.distanciaMa200)}% vs > 0%",
            r.distanciaMa200 > 0))

        c.add(Criterio(
            "Volumen suficiente",
            "${pyStr(r.volRatio)} vs ≥ ${pyStr(cfg.accionVolumenMinRatio)}",
            r.volRatio >= cfg.accionVolumenMinRatio))

        val rsiVenta = cfg.fase("FASE_1").rsi
        c.add(Criterio(
            "Sin alerta de venta (RSI)",
            "${pyStr(r.rsi)} vs < $rsiVenta",
            r.rsi < rsiVenta))

        c.add(Criterio(
            "Sin subida semanal excesiva",
            "${pyStr(r.surgeSemanal)}% vs < ${pyStr(cfg.accionSurgePctSemanal)}%",
            r.surgeSemanal < cfg.accionSurgePctSemanal))

        val caida = r.caidaDesdeCompra
        if (!tienePosicion || caida == null) {
            c.add(Criterio(
                "Trailing stop",
                "sin posición propia (umbral ${pyStr(cfg.accionTrailingStopPct)}%)",
                null))
        } else {
            c.add(Criterio(
                "Trailing stop",
                "caída ${pyStr(caida)}% vs ${pyStr(cfg.accionTrailingStopPct)}%",
                !r.trailingStop))
        }
    } else if (tipo == "ETF") {
        c.add(Criterio(
            "RSI mensual sin sobrecompra",
            "${pyStr(r.rsiMensual)} vs < ${cfg.etfPausaRsiMensual}",
            r.rsiMensual < cfg.etfPausaRsiMensual))

        c.add(Criterio(
            "Distancia a MA200 razonable",
            "${pyStr(r.distanciaMa200)}% vs < ${cfg.etfPausaDistMa200Pct}%",
            r.distanciaMa200 < cfg.etfPausaDistMa200Pct))

        c.add(Criterio(
            "Tendencia no bajista",
            "${r.tendencia} vs distinta de BAJISTA",
            r.tendencia != "BAJISTA"))

        for ((valor, etiqueta) in listOf(
            r.momentum6m to "Momentum 6m positivo",
            r.momentum12m to "Momentum 12m positivo",
        )) {
            c.add(Criterio(etiqueta, "${pyStr(valor)}% vs > 0%", valor != null && valor > 0))
        }
    }
    return c
}

/** Monto (CLP) que el bot sugeriría y su explicación. */
fun montoSugerido(
    r: ResultadoActivo,
    tipo: String,
    regimen: Regimen,
    cfg: ConfigRico,
): Pair<Int, String> {
    if (tipo == "ETF") {
        if (r.circuitBreaker) {
            return Pair(0, "Circuit breaker activo: el bot no compraría este ETF.")
        }
        return Pair(cfg.aporteEtfMensual,
            "Aporte mensual de ETF, si fuera el ETF con mejor score del mes.")
    }

    if (regimen.pausarAcciones) {
        return Pair(0, "Compras de acciones pausadas por el régimen de mercado" +
            (if (regimen.mensaje.isNotEmpty()) ": ${regimen.mensaje}" else ""))
    }
    if (r.senal != "COMPRAR") {
        return Pair(0, "La señal es ${r.senal} (no COMPRAR)" +
            (if (r.razon.isNotEmpty()) ": ${r.razon}" else ""))
    }

    val bruto = calcularMontoVolTarget(r.precio, r.volatilidad, cfg.riskTarget,
        cfg.aporteAccionesMensual.toDouble())
    val acotado = min(max(bruto, cfg.montoMinimoAccion.toDouble()), cfg.asignacionAcciones[0].toDouble())
    // round() de Python es half-even; Math.rint también.
    val monto = Math.rint(acotado).toInt()
    return Pair(monto, "Por volatilidad objetivo, como 1.ª prioridad del mes.")
}
