package cl.rico.app.dominio

import java.math.BigDecimal
import java.time.LocalDate

/** Tipo de operación registrada en operaciones.csv. */
enum class TipoOperacion { COMPRA, VENTA }

/** Una fila de operaciones.csv (precio por unidad en la moneda del instrumento). */
data class Operacion(
    val fecha: LocalDate,
    val ticker: String,
    val tipo: TipoOperacion,
    val montoClp: Double,
    val precio: Double,
    val usdClp: Double,
    val nota: String = "",
)

/** Posición abierta (espejo de "posiciones" de estado.json). */
data class Posicion(
    val precioCompra: Double,
    val fechaCompra: LocalDate?,
    val unidades: Double,
    val invertidoUsd: Double,
    val origen: String,
)

const val CABECERA_OPERACIONES = "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota"

/** Número sin notación científica; los enteros sin ".0" (como los escribe state.py con ints). */
fun formatearNumero(valor: Double): String {
    if (valor == Math.floor(valor) && Math.abs(valor) < 1e15) return valor.toLong().toString()
    return BigDecimal(valor.toString()).stripTrailingZeros().toPlainString()
}

/** Parser CSV mínimo (RFC 4180): comillas dobles, comas y saltos de línea dentro de campos entrecomillados. */
internal fun parsearCsv(texto: String): List<List<String>> {
    val t = texto.removePrefix("﻿")
    val filas = mutableListOf<List<String>>()
    var fila = mutableListOf<String>()
    val sb = StringBuilder()
    var enComillas = false
    var hayContenido = false
    var i = 0
    while (i < t.length) {
        val c = t[i]
        if (enComillas) {
            if (c == '"') {
                if (i + 1 < t.length && t[i + 1] == '"') {
                    sb.append('"'); i++
                } else {
                    enComillas = false
                }
            } else {
                sb.append(c)
            }
        } else {
            when (c) {
                '"' -> { enComillas = true; hayContenido = true }
                ',' -> { fila.add(sb.toString()); sb.setLength(0); hayContenido = true }
                '\r' -> {}
                '\n' -> {
                    if (hayContenido || sb.isNotEmpty()) {
                        fila.add(sb.toString()); filas.add(fila)
                    }
                    fila = mutableListOf(); sb.setLength(0); hayContenido = false
                }
                else -> { sb.append(c); hayContenido = true }
            }
        }
        i++
    }
    if (hayContenido || sb.isNotEmpty()) {
        fila.add(sb.toString()); filas.add(fila)
    }
    return filas
}

private fun campoCsv(valor: String): String =
    if (valor.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
        "\"" + valor.replace("\"", "\"\"") + "\""
    } else {
        valor
    }

/** Línea CSV de una operación, sin salto de línea final. */
fun lineaCsv(op: Operacion): String = listOf(
    op.fecha.toString(), op.ticker, op.tipo.name,
    formatearNumero(op.montoClp), formatearNumero(op.precio), formatearNumero(op.usdClp),
    op.nota,
).joinToString(",") { campoCsv(it) }

/** CSV completo (cabecera + filas, cada línea con salto final). */
fun serializarOperaciones(ops: List<Operacion>): String =
    buildString {
        append(CABECERA_OPERACIONES).append('\n')
        ops.forEach { append(lineaCsv(it)).append('\n') }
    }

/**
 * Lee operaciones.csv conservando el orden del archivo; ignora filas inválidas
 * (igual que state.cargar_operaciones).
 */
fun parsearOperaciones(texto: String): List<Operacion> {
    val filas = parsearCsv(texto)
    if (filas.isEmpty()) return emptyList()
    val indice = filas[0].mapIndexed { i, n -> n.trim().lowercase() to i }.toMap()
    fun campo(f: List<String>, nombre: String): String =
        indice[nombre]?.let { f.getOrNull(it) } ?: ""

    val ops = mutableListOf<Operacion>()
    for (f in filas.drop(1)) {
        val fecha = try {
            LocalDate.parse(campo(f, "fecha").trim())
        } catch (e: Exception) {
            continue
        }
        val ticker = campo(f, "ticker").trim()
        val tipo = when (campo(f, "tipo").trim().uppercase()) {
            "COMPRA" -> TipoOperacion.COMPRA
            "VENTA" -> TipoOperacion.VENTA
            else -> continue
        }
        fun num(n: String): Double {
            val s = campo(f, n).trim()
            return if (s.isEmpty()) 0.0 else s.toDoubleOrNull() ?: Double.NaN
        }
        val monto = num("monto_clp")
        val precio = num("precio")
        val usd = num("usd_clp")
        if (ticker.isEmpty() || !(monto > 0 && precio > 0 && usd > 0) ||
            !monto.isFinite() || !precio.isFinite() || !usd.isFinite()
        ) continue
        ops.add(Operacion(fecha, ticker, tipo, monto, precio, usd, campo(f, "nota").trim()))
    }
    return ops
}

private class Abierta(var unidades: Double, var costo: Double, val fechaCompra: LocalDate)

/**
 * Port de modules/state.py posiciones_desde_operaciones: costo medio; una venta reduce
 * unidades al costo medio; con unidades <= 1e-9 se cierra y una compra posterior reabre.
 */
fun posicionesDesdeOperaciones(operaciones: List<Operacion>): Map<String, Posicion> {
    val eps = 1e-9
    val abiertas = LinkedHashMap<String, Abierta>()
    for (op in operaciones.sortedBy { it.fecha }) {   // sortedBy es estable
        val t = op.ticker
        val unidadesOp = op.montoClp / op.usdClp / op.precio
        if (op.tipo == TipoOperacion.COMPRA) {
            val p = abiertas[t]
            if (p == null) {
                abiertas[t] = Abierta(unidadesOp, unidadesOp * op.precio, op.fecha)
            } else {
                p.unidades += unidadesOp
                p.costo += unidadesOp * op.precio
            }
        } else {
            val p = abiertas[t] ?: continue
            var vendidas = unidadesOp
            if (vendidas > p.unidades + eps) vendidas = p.unidades
            val medio = p.costo / p.unidades
            p.unidades -= vendidas
            p.costo -= vendidas * medio
            if (p.unidades <= eps) abiertas.remove(t)
        }
    }
    return abiertas.mapValues { (_, p) ->
        Posicion(
            precioCompra = redondearPy(p.costo / p.unidades, 4),
            fechaCompra = p.fechaCompra,
            unidades = p.unidades,
            invertidoUsd = p.costo,
            origen = "operaciones",
        )
    }
}
