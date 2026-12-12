package cl.rico.app.dominio

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max

/** Compara el port Kotlin con lo que generó el bot en Python (paridad.json). */
class ParidadTest {

    private class Fallos {
        val lista = mutableListOf<String>()
        fun agregar(caso: String, campo: String, esperado: Any?, obtenido: Any?) {
            lista.add("[$caso] $campo: esperado=$esperado obtenido=$obtenido")
        }

        fun verificar(seccion: String) {
            if (lista.isNotEmpty()) {
                val muestra = lista.take(20).joinToString("\n")
                fail("Paridad $seccion: ${lista.size} fallo(s) (máx. 20 mostrados):\n$muestra")
            }
        }
    }

    private fun cargar(): JsonObject {
        val url = javaClass.classLoader?.getResource("paridad.json")
        if (url == null) {
            fail("No existe paridad.json en el classpath de test (src/test/resources). " +
                "CI debe generarlo con: python tests/generar_paridad.py android/app/src/test/resources/paridad.json")
            throw AssertionError("paridad.json ausente")
        }
        return jsonRico.parseToJsonElement(url.readText(Charsets.UTF_8)).jsonObject
    }

    private fun JsonElement?.nulo(): Boolean = this == null || this is JsonNull
    private fun JsonElement?.dbl(): Double? = if (nulo()) null else (this as JsonPrimitive).doubleOrNull
    private fun JsonElement?.txt(): String? = if (nulo()) null else (this as JsonPrimitive).contentOrNull
    private fun JsonElement?.bool(): Boolean? = if (nulo()) null else (this as JsonPrimitive).booleanOrNull

    private fun cfgDe(raiz: JsonObject): ConfigRico =
        jsonRico.decodeFromJsonElement(ConfigRico.serializer(), raiz["config"]!!)

    private fun activoDe(e: JsonElement?): ResultadoActivo? =
        if (e.nulo()) null else jsonRico.decodeFromJsonElement(ResultadoActivo.serializer(), e!!)

    // --- comparadores -------------------------------------------------------

    private fun cmpNum(f: Fallos, caso: String, campo: String, esp: Double?, obt: Double?) {
        if (esp == null && (obt == null || obt.isNaN())) return
        if (esp == null || obt == null) {
            f.agregar(caso, campo, esp, obt); return
        }
        val tol = max(0.011, 1e-6 * abs(esp))
        if (abs(esp - obt) > tol) f.agregar(caso, campo, esp, obt)
    }

    private fun cmpTxt(f: Fallos, caso: String, campo: String, esp: String?, obt: String?) {
        if (esp != obt) f.agregar(caso, campo, esp, obt)
    }

    private fun cmpBool(f: Fallos, caso: String, campo: String, esp: Boolean?, obt: Boolean?) {
        if (esp != obt) f.agregar(caso, campo, esp, obt)
    }

    private fun compararActivo(f: Fallos, caso: String, esp: JsonObject, obt: ResultadoActivo) {
        cmpTxt(f, caso, "simbolo", esp["simbolo"].txt(), obt.simbolo)
        cmpTxt(f, caso, "tipo", esp["tipo"].txt(), obt.tipo)
        cmpTxt(f, caso, "tendencia", esp["tendencia"].txt(), obt.tendencia)
        cmpTxt(f, caso, "senal", esp["senal"].txt(), obt.senal)
        cmpTxt(f, caso, "razon", esp["razon"].txt(), obt.razon)
        val numeros: List<Pair<String, Double?>> = listOf(
            "precio" to obt.precio, "rsi" to obt.rsi, "rsi_semanal" to obt.rsiSemanal,
            "rsi_mensual" to obt.rsiMensual, "momentum_3m" to obt.momentum3m,
            "momentum_6m" to obt.momentum6m, "momentum_12m" to obt.momentum12m,
            "ma20" to obt.ma20, "ma50" to obt.ma50, "ma200" to obt.ma200,
            "volatilidad" to obt.volatilidad, "vol_ratio" to obt.volRatio,
            "max_52" to obt.max52, "distancia_max" to obt.distanciaMax,
            "distancia_ma200" to obt.distanciaMa200, "surge_semanal" to obt.surgeSemanal,
            "score" to obt.score, "caida_desde_compra" to obt.caidaDesdeCompra,
        )
        for ((campo, valor) in numeros) cmpNum(f, caso, campo, esp[campo].dbl(), valor)
        cmpBool(f, caso, "circuit_breaker", esp["circuit_breaker"].bool() ?: false, obt.circuitBreaker)
        cmpBool(f, caso, "trailing_stop", esp["trailing_stop"].bool() ?: false, obt.trailingStop)

        val na = esp["niveles_atr"]
        val on = obt.nivelesAtr
        if (na.nulo() || on == null) {
            if (!(na.nulo() && on == null)) f.agregar(caso, "niveles_atr", na, on)
        } else {
            val o = na!!.jsonObject
            val nums: List<Pair<String, Double?>> = listOf(
                "atr_stop" to on.atrStop, "atr_trailing" to on.atrTrailing, "atr_pct" to on.atrPct,
                "stop_sugerido" to on.stopSugerido, "objetivo_sugerido" to on.objetivoSugerido,
                "precio_compra" to on.precioCompra, "stop_inicial" to on.stopInicial,
                "riesgo_r" to on.riesgoR, "objetivo_parcial" to on.objetivoParcial,
                "r_actual" to on.rActual, "stop_chandelier" to on.stopChandelier,
                "stop_vigente" to on.stopVigente,
            )
            for ((campo, valor) in nums) cmpNum(f, caso, "niveles_atr.$campo", o[campo].dbl(), valor)
            cmpBool(f, caso, "niveles_atr.atr_inicial_aproximado",
                o["atr_inicial_aproximado"].bool(), on.atrInicialAproximado)
            cmpTxt(f, caso, "niveles_atr.accion_atr", o["accion_atr"].txt(), on.accionAtr)
        }

        val av = esp["alerta_venta"]
        val oa = obt.alertaVenta
        if (av.nulo() || oa == null) {
            if (!(av.nulo() && oa == null)) f.agregar(caso, "alerta_venta", av, oa)
        } else {
            val o = av!!.jsonObject
            cmpTxt(f, caso, "alerta_venta.fase", o["fase"].txt(), oa.fase)
            cmpNum(f, caso, "alerta_venta.pct_vender", o["pct_vender"].dbl(), oa.pctVender.toDouble())
            cmpTxt(f, caso, "alerta_venta.etiqueta", o["etiqueta"].txt(), oa.etiqueta)
            cmpNum(f, caso, "alerta_venta.rsi", o["rsi"].dbl(), oa.rsi)
        }
    }

    private fun serieDe(caso: JsonObject, anos: Int): SerieDiaria {
        val fechas = caso["fechas"]!!.jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }
        val cierres = caso["cierres"]!!.jsonArray.map { it.dbl() ?: Double.NaN }.toDoubleArray()
        val vols = caso["volumenes"]!!.jsonArray.map { it.dbl() ?: Double.NaN }.toDoubleArray()
        fun opcional(clave: String): DoubleArray? {
            val a = caso[clave]
            if (a.nulo()) return null
            return (a as JsonArray).map { it.dbl() ?: Double.NaN }.toDoubleArray()
        }
        return SerieDiaria(fechas, cierres, vols, opcional("maximos"), opcional("minimos")).recorte(anos)
    }

    private fun comprasDe(e: JsonElement?): Map<String, Compra>? {
        if (e.nulo()) return null
        return e!!.jsonObject.mapValues { (_, v) ->
            val o = v.jsonObject
            val fecha = o["fecha_compra"].txt()
            Compra(o["precio_compra"].dbl() ?: 0.0, fecha?.let { LocalDate.parse(it.take(10)) })
        }
    }

    private fun nombreCaso(caso: JsonObject, i: Int, pref: String) =
        caso["nombre"].txt() ?: "$pref#$i"

    // --- pruebas de paridad -------------------------------------------------

    @Test
    fun paridadCasosActivo() {
        val raiz = cargar()
        val cfg = cfgDe(raiz)
        val f = Fallos()
        val casos = raiz["casos_activo"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("casos_activo vacío", casos.isNotEmpty())
        casos.forEachIndexed { i, c ->
            val caso = c.jsonObject
            val nombre = nombreCaso(caso, i, "activo")
            val tipo = caso["tipo"].txt()
            val simbolo = caso["simbolo"].txt() ?: "TEST"
            val esperado = caso["esperado"]
            val obtenido = try {
                if (tipo == "ETF") {
                    analizarEtf(simbolo, serieDe(caso, 2), cfg)
                } else {
                    analizarAccion(simbolo, serieDe(caso, 1), comprasDe(caso["historico_compras"]), cfg)
                }
            } catch (e: Exception) {
                f.agregar(nombre, "excepción", "sin error", e.toString()); return@forEachIndexed
            }
            if (esperado.nulo() || obtenido == null) {
                if (!(esperado.nulo() && obtenido == null)) f.agregar(nombre, "resultado", esperado, obtenido)
            } else {
                compararActivo(f, nombre, esperado!!.jsonObject, obtenido)
            }
        }
        f.verificar("casos_activo")
    }

    @Test
    fun paridadCasosRegimen() {
        val raiz = cargar()
        val cfg = cfgDe(raiz)
        val f = Fallos()
        val casos = raiz["casos_regimen"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("casos_regimen vacío", casos.isNotEmpty())
        casos.forEachIndexed { i, c ->
            val caso = c.jsonObject
            val nombre = nombreCaso(caso, i, "regimen")
            val obt = detectarRegimen(activoDe(caso["vt"]), cfg)
            val esp = caso["esperado"]!!.jsonObject
            cmpTxt(f, nombre, "estado", esp["estado"].txt(), obt.estado)
            cmpBool(f, nombre, "pausar_acciones", esp["pausar_acciones"].bool(), obt.pausarAcciones)
            cmpTxt(f, nombre, "mensaje", esp["mensaje"].txt(), obt.mensaje)
        }
        f.verificar("casos_regimen")
    }

    @Test
    fun paridadCasosCriterios() {
        val raiz = cargar()
        val cfg = cfgDe(raiz)
        val f = Fallos()
        val casos = raiz["casos_criterios"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("casos_criterios vacío", casos.isNotEmpty())
        casos.forEachIndexed { i, c ->
            val caso = c.jsonObject
            val nombre = nombreCaso(caso, i, "criterios")
            val activo = activoDe(caso["activo"])!!
            val tipo = caso["tipo"].txt() ?: activo.tipo
            val tienePos = caso["tiene_posicion"].bool() ?: false
            val obt = evaluarCriterios(activo, tipo, tienePos, cfg)
            val esp = caso["esperado"]!!.jsonArray
            if (esp.size != obt.size) {
                f.agregar(nombre, "cantidad de criterios", esp.size, obt.size)
            }
            for (k in 0 until minOf(esp.size, obt.size)) {
                val fila = esp[k].jsonArray
                cmpTxt(f, nombre, "criterio[$k].nombre", fila[0].txt(), obt[k].nombre)
                cmpTxt(f, nombre, "criterio[$k].detalle", fila[1].txt(), obt[k].detalle)
                cmpBool(f, nombre, "criterio[$k].cumple", fila[2].bool(), obt[k].cumple)
            }
        }
        f.verificar("casos_criterios")
    }

    @Test
    fun paridadCasosMonto() {
        val raiz = cargar()
        val cfg = cfgDe(raiz)
        val f = Fallos()
        val casos = raiz["casos_monto"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("casos_monto vacío", casos.isNotEmpty())
        casos.forEachIndexed { i, c ->
            val caso = c.jsonObject
            val nombre = nombreCaso(caso, i, "monto")
            val activo = activoDe(caso["activo"])!!
            val tipo = caso["tipo"].txt() ?: activo.tipo
            val regimen = jsonRico.decodeFromJsonElement(Regimen.serializer(), caso["regimen"]!!)
            val (monto, explicacion) = montoSugerido(activo, tipo, regimen, cfg)
            val esp = caso["esperado"]!!.jsonArray
            val montoEsp = esp[0].dbl()
            if (montoEsp == null || abs(montoEsp - monto) > 1.0) f.agregar(nombre, "monto", montoEsp, monto)
            cmpTxt(f, nombre, "explicacion", esp[1].txt(), explicacion)
        }
        f.verificar("casos_monto")
    }

    // --- pruebas unitarias propias -----------------------------------------

    @Test
    fun rsiDeSerieCrecienteEs100() {
        val precios = DoubleArray(40) { 100.0 + it }
        assertEquals(100.0, calcularRsi(precios, 14), 0.0)
    }

    @Test
    fun rsiConPocosDatosEs50() {
        assertEquals(50.0, calcularRsi(DoubleArray(10) { it.toDouble() }, 14), 0.0)
        val fechas = (0 until 50).map { LocalDate.of(2025, 1, 1).plusDays(it.toLong()) }
        assertEquals(50.0, calcularRsiSemanal(DoubleArray(50) { 1.0 + it }, fechas), 0.0)
    }

    @Test
    fun rsiSemanalYMensualConSerieCreciente() {
        val inicio = LocalDate.of(2024, 1, 1)
        val fechas = (0 until 600).map { inicio.plusDays(it.toLong()) }
        val precios = DoubleArray(600) { 10.0 + it }
        assertEquals(100.0, calcularRsiSemanal(precios, fechas), 0.0)
        assertEquals(100.0, calcularRsiMensual(precios, fechas), 0.0)
    }

    @Test
    fun momentumConocido() {
        val precios = DoubleArray(64) { 100.0 + it }
        // meses=3 → 63 días; precios[-64] = 100, último = 163
        assertEquals(63.0, calcularMomentum(precios, 3), 1e-9)
        assertEquals(0.0, calcularMomentum(DoubleArray(63) { 100.0 }, 3), 0.0)
    }

    @Test
    fun volatilidadConocida() {
        val a = 0.01
        val precios = DoubleArray(31)
        precios[0] = 100.0
        for (i in 1 until 31) {
            precios[i] = precios[i - 1] * Math.exp(if (i % 2 == 1) a else -a)
        }
        // 30 retornos ±a alternados: media 0, varianza muestral = 30·a²/29
        val esperado = a * Math.sqrt(30.0 / 29.0) * Math.sqrt(252.0) * 100
        assertEquals(esperado, calcularVolatilidad(precios, 30), 0.011)
    }

    @Test
    fun formatoPythonDeFloats() {
        assertEquals("40.0", pyStr(40.0))
        assertEquals("-37.2", pyStr(-37.2))
        assertEquals("15.0", pyStr(15.0))
        assertEquals("0.6", pyStr(0.6))
        assertEquals("100.0", pyStr(100.0))
        assertEquals("1e-05", pyStr(0.00001))
        assertEquals("1e+16", pyStr(1e16))
        assertEquals("None", pyStr(null as Double?))
    }

    @Test
    fun atrWilderConHighLowAMano() {
        val c = doubleArrayOf(10.0, 11.0, 12.0, 11.0)
        val h = doubleArrayOf(10.5, 11.5, 12.5, 12.0)
        val l = doubleArrayOf(9.5, 10.5, 11.0, 10.0)
        // TR = 1.5, 1.5, 2.0 ; semilla (periodo 2) = 1.5 ; Wilder: (1.5*1 + 2.0)/2 = 1.75
        assertEquals(1.75, calcularAtr(h, l, c, 2)!!, 1e-12)
    }

    @Test
    fun atrSinHighLowUsaDiferenciaDeCierres() {
        val c = doubleArrayOf(10.0, 11.0, 12.0, 11.0)
        assertEquals(1.0, calcularAtr(null, null, c, 2)!!, 1e-12)
        assertEquals(null, calcularAtr(null, null, c, 4))   // 4 cierres < periodo + 1 = 5
    }

    @Test
    fun redondeoPython() {
        assertEquals(0.12, redondearPy(0.125, 2), 0.0)
        assertEquals(2.67, redondearPy(2.675, 2), 0.0)
        assertEquals(-1.24, redondearPy(-1.236, 2), 0.0)
    }
}
