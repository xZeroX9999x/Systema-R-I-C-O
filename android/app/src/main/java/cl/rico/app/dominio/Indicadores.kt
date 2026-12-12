package cl.rico.app.dominio

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

// ---------------------------------------------------------------------------
//  Utilidades de paridad con Python
// ---------------------------------------------------------------------------

/**
 * Equivalente a round(x, n) de Python: redondeo half-even sobre el valor binario exacto del float.
 */
fun redondearPy(x: Double, n: Int = 2): Double {
    if (x.isNaN() || x.isInfinite()) return x
    return BigDecimal(x).setScale(n, RoundingMode.HALF_EVEN).toDouble()
}

/** Equivalente a str(float) de Python (repr más corta; científica fuera de 1e-4..1e16). */
fun pyStr(x: Double): String {
    if (x.isNaN()) return "nan"
    if (x.isInfinite()) return if (x > 0) "inf" else "-inf"
    if (x == 0.0) return if (1.0 / x < 0) "-0.0" else "0.0"
    val bd = BigDecimal(x.toString()).stripTrailingZeros()
    val digitos = bd.unscaledValue().abs().toString()
    val decpt = digitos.length - bd.scale() // valor = 0.digitos × 10^decpt
    val e = decpt - 1
    val signo = if (x < 0) "-" else ""
    val cuerpo = if (e in -4..15) {
        when {
            decpt <= 0 -> "0." + "0".repeat(-decpt) + digitos
            decpt >= digitos.length -> digitos + "0".repeat(decpt - digitos.length) + ".0"
            else -> digitos.substring(0, decpt) + "." + digitos.substring(decpt)
        }
    } else {
        val mantisa = digitos.substring(0, 1) + if (digitos.length > 1) "." + digitos.substring(1) else ""
        val absE = abs(e).toString().padStart(2, '0')
        mantisa + "e" + (if (e < 0) "-" else "+") + absE
    }
    return signo + cuerpo
}

/** str() de un float opcional: None → "None". */
fun pyStr(x: Double?): String = if (x == null) "None" else pyStr(x)

/** Suma por pares idéntica al algoritmo de numpy (add.reduce contiguo). */
private fun sumaPares(a: DoubleArray, desde: Int, n: Int): Double {
    if (n < 8) {
        var res = 0.0
        for (i in 0 until n) res += a[desde + i]
        return res
    } else if (n <= 128) {
        val r = DoubleArray(8) { a[desde + it] }
        var i = 8
        while (i < n - (n % 8)) {
            for (j in 0 until 8) r[j] += a[desde + i + j]
            i += 8
        }
        var res = ((r[0] + r[1]) + (r[2] + r[3])) + ((r[4] + r[5]) + (r[6] + r[7]))
        while (i < n) {
            res += a[desde + i]
            i++
        }
        return res
    } else {
        var n2 = n / 2
        n2 -= n2 % 8
        return sumaPares(a, desde, n2) + sumaPares(a, desde + n2, n - n2)
    }
}

/** np.mean de a[desde, desde+n). */
private fun mediaNp(a: DoubleArray, desde: Int, n: Int): Double = sumaPares(a, desde, n) / n

// ---------------------------------------------------------------------------
//  Indicadores (modules/technical.py)
// ---------------------------------------------------------------------------

/** RSI con el suavizado tal como está codificado en el bot (media simple inicial y luego Wilder). */
fun calcularRsi(precios: DoubleArray, periodo: Int = 14): Double {
    if (precios.size < periodo + 1) return 50.0
    val n = precios.size - 1
    val ganancia = DoubleArray(n)
    val perdida = DoubleArray(n)
    for (i in 0 until n) {
        val d = precios[i + 1] - precios[i]
        ganancia[i] = if (d > 0) d else 0.0
        perdida[i] = if (d < 0) -d else 0.0
    }
    var avgGain = mediaNp(ganancia, 0, periodo)
    var avgLoss = mediaNp(perdida, 0, periodo)
    for (i in periodo until n) {
        avgGain = (avgGain * (periodo - 1) + ganancia[i]) / periodo
        avgLoss = (avgLoss * (periodo - 1) + perdida[i]) / periodo
    }
    if (avgLoss == 0.0) return 100.0
    val rs = avgGain / avgLoss
    return redondearPy(100 - (100 / (1 + rs)), 2)
}

/** Último cierre por clave de período, en orden de aparición (equivale a resample().last().dropna()). */
private fun ultimoPorPeriodo(precios: DoubleArray, fechas: List<LocalDate>, clave: (LocalDate) -> Long): DoubleArray {
    val mapa = LinkedHashMap<Long, Double>()
    for (i in precios.indices) {
        val v = precios[i]
        if (!v.isNaN()) mapa[clave(fechas[i])] = v
    }
    return mapa.values.toDoubleArray()
}

/** Fin de semana 'W-FRI': viernes igual o posterior a la fecha. */
private fun claveSemanaViernes(f: LocalDate): Long {
    val dow = f.dayOfWeek.value - 1 // lunes = 0
    val desplazamiento = Math.floorMod(DayOfWeek.FRIDAY.value - 1 - dow, 7)
    return f.plusDays(desplazamiento.toLong()).toEpochDay()
}

private fun claveMes(f: LocalDate): Long = f.year * 12L + f.monthValue

/** RSI sobre cierres semanales (semanas terminadas en viernes), con fechas reales. */
fun calcularRsiSemanal(precios: DoubleArray, fechas: List<LocalDate>, periodo: Int = 14): Double {
    if (precios.size < 75) return 50.0
    if (fechas.size != precios.size) return 50.0
    val semanal = ultimoPorPeriodo(precios, fechas, ::claveSemanaViernes)
    if (semanal.size < periodo + 1) return 50.0
    return calcularRsi(semanal, periodo)
}

/** RSI sobre cierres mensuales (fin de mes 'ME'), con fechas reales. */
fun calcularRsiMensual(precios: DoubleArray, fechas: List<LocalDate>, periodo: Int = 14): Double {
    if (precios.size < 252) return 50.0
    if (fechas.size != precios.size) return 50.0
    val mensual = ultimoPorPeriodo(precios, fechas, ::claveMes)
    if (mensual.size < periodo + 1) return 50.0
    return calcularRsi(mensual, periodo)
}

/** Momentum = retorno total en N meses (21 días hábiles por mes). */
fun calcularMomentum(precios: DoubleArray, meses: Int): Double {
    val dias = (meses * 21)
    if (precios.size <= dias) return 0.0
    val antes = precios[precios.size - dias - 1]
    val actual = precios[precios.size - 1]
    if (antes <= 0 || antes.isNaN() || actual.isNaN()) return 0.0
    return redondearPy(((actual - antes) / antes) * 100, 2)
}

/** Volatilidad anualizada con desviación muestral (ddof=1) de log-retornos. */
fun calcularVolatilidad(precios: DoubleArray, periodo: Int = 30): Double {
    if (precios.size < periodo + 1) return 0.0
    val desde = precios.size - periodo - 1
    val logs = DoubleArray(periodo + 1) { ln(precios[desde + it]) }
    val ret = DoubleArray(periodo) { logs[it + 1] - logs[it] }
    val media = mediaNp(ret, 0, periodo)
    val cuad = DoubleArray(periodo) { val d = ret[it] - media; d * d }
    val varianza = sumaPares(cuad, 0, periodo) / (periodo - 1)
    val desv = sqrt(varianza)
    return redondearPy(desv * sqrt(252.0) * 100, 2)
}

fun calcularMa(precios: DoubleArray, periodo: Int): Double? {
    if (precios.size < periodo) return null
    return redondearPy(mediaNp(precios, precios.size - periodo, periodo), 2)
}

/** Volumen de hoy / media de los 20 días previos (excluye hoy). */
fun calcularVolumenRatio(volumenes: DoubleArray, periodo: Int = 20): Double {
    if (volumenes.size < periodo + 1) return 1.0
    val promedio = mediaNp(volumenes, volumenes.size - periodo - 1, periodo)
    val actual = volumenes[volumenes.size - 1]
    if (promedio == 0.0 || promedio.isNaN()) return 1.0
    return redondearPy(actual / promedio, 2)
}

/** Subida de los últimos 5 días (%). */
fun detectarSurgeSemanal(precios: DoubleArray): Double {
    if (precios.size < 6) return 0.0
    val hace5 = precios[precios.size - 6]
    val actual = precios[precios.size - 1]
    if (hace5 == 0.0 || hace5.isNaN()) return 0.0
    return redondearPy(((actual - hace5) / hace5) * 100, 2)
}

fun calcularMax52Semanas(precios: DoubleArray): Double {
    if (precios.isEmpty()) return 0.0
    val desde = if (precios.size >= 252) precios.size - 252 else 0
    var m = precios[desde]
    for (i in desde until precios.size) m = max(m, precios[i])
    return redondearPy(m, 2)
}

fun calcularDistanciaMax(precioActual: Double, max52: Double): Double {
    if (max52 == 0.0 || max52.isNaN()) return 0.0
    return redondearPy(((max52 - precioActual) / max52) * 100, 2)
}

fun distanciaSobreMa200(precio: Double, ma200: Double?): Double {
    if (ma200 == null || ma200 == 0.0 || ma200.isNaN()) return 0.0
    return redondearPy(((precio - ma200) / ma200) * 100, 2)
}

/** Tendencia respecto a MA200 con banda ±2 %. */
fun calcularTendencia(precio: Double, ma200: Double?): String = when {
    ma200 == null -> "SIN DATOS"
    precio > ma200 * 1.02 -> "ALCISTA"
    precio < ma200 * 0.98 -> "BAJISTA"
    else -> "NEUTRAL"
}

/**
 * ATR de Wilder (port de calcular_atr). TR = max(H-L, |H-Cprev|, |L-Cprev|); semilla = media simple
 * de los primeros `periodo` TR. Sin máximos/mínimos: TR = |C - Cprev|. null si < periodo+1 cierres.
 */
fun calcularAtr(maximos: DoubleArray?, minimos: DoubleArray?, cierres: DoubleArray, periodo: Int = 14): Double? {
    if (periodo < 1 || cierres.size < periodo + 1) return null
    val n = cierres.size - 1
    val tr = DoubleArray(n)
    if (maximos == null || minimos == null) {
        for (i in 0 until n) tr[i] = abs(cierres[i + 1] - cierres[i])
    } else {
        if (maximos.size != cierres.size || minimos.size != cierres.size) return null
        for (i in 0 until n) {
            val h = maximos[i + 1]
            val l = minimos[i + 1]
            tr[i] = max(h - l, max(abs(h - cierres[i]), abs(l - cierres[i])))
        }
    }
    var atr = mediaNp(tr, 0, periodo)
    for (i in periodo until n) atr = (atr * (periodo - 1) + tr[i]) / periodo
    if (atr.isNaN()) return null
    return redondearPy(atr, 4)
}
