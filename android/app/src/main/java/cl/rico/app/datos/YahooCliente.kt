package cl.rico.app.datos

import cl.rico.app.dominio.SerieDiaria
import cl.rico.app.dominio.jsonRico
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val USER_AGENT_NAVEGADOR =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/124.0.0.0 Mobile Safari/537.36"

/** Datos básicos del instrumento (meta del gráfico). tipo = "ACCION" | "ETF" | null (otro). */
data class InfoInstrumento(
    val simbolo: String,
    val nombre: String,
    val moneda: String,
    val tipo: String?,
    val precioActual: Double?,
)

data class Grafico(val info: InfoInstrumento, val serie: SerieDiaria)

data class Candidato(val simbolo: String, val nombre: String, val tipo: String, val bolsa: String)

private fun JsonElement?.numero(): Double? = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonElement?.texto(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

private fun tipoDeYahoo(qt: String?): String? = when (qt?.uppercase()) {
    "EQUITY" -> "ACCION"
    "ETF" -> "ETF"
    else -> null
}

/** Cliente de Yahoo Finance (endpoints públicos de gráfico y búsqueda). */
class YahooCliente(
    private val cliente: OkHttpClient,
    private val baseUrl: String = "https://query1.finance.yahoo.com",
) {
    private fun peticion(url: okhttp3.HttpUrl): Request =
        Request.Builder().url(url)
            .header("User-Agent", USER_AGENT_NAVEGADOR)
            .header("Accept", "application/json")
            .build()

    private fun fallar(codigo: Int, simbolo: String): Nothing = throw ErrorDatos(
        when (codigo) {
            404 -> "No se encontró \"$simbolo\" en Yahoo Finance."
            429 -> "Yahoo Finance limitó las consultas; reintenta en unos minutos."
            else -> "Yahoo Finance respondió con error HTTP $codigo."
        },
        codigo,
    )

    /** Serie diaria (cierre ajustado) + info del instrumento. rango: "5d" | "1y" | "2y". */
    suspend fun grafico(simbolo: String, rango: String): Grafico {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegments("v8/finance/chart")
            .addPathSegment(simbolo)
            .addQueryParameter("range", rango)
            .addQueryParameter("interval", "1d")
            .addQueryParameter("includeAdjustedClose", "true")
            .build()
        val r = cliente.ejecutar(peticion(url))
        if (r.codigo != 200) fallar(r.codigo, simbolo)
        try {
            return interpretarGrafico(simbolo, r.cuerpo)
        } catch (e: ErrorDatos) {
            throw e
        } catch (e: Exception) {
            throw ErrorDatos("Respuesta inesperada de Yahoo Finance para $simbolo.", null, e)
        }
    }

    private fun interpretarGrafico(simbolo: String, cuerpo: String): Grafico {
        val chart = jsonRico.parseToJsonElement(cuerpo).jsonObject["chart"] as? JsonObject
            ?: throw SerializationException("sin chart")
        val err = chart["error"]
        if (err is JsonObject) {
            throw ErrorDatos("Yahoo Finance: ${err["description"].texto() ?: "error al consultar $simbolo"}")
        }
        val res = chart["result"]?.jsonArray?.firstOrNull() as? JsonObject
            ?: throw ErrorDatos("Yahoo Finance no devolvió datos para $simbolo.")
        val meta = res["meta"] as? JsonObject ?: JsonObject(emptyMap())

        val zona = try {
            ZoneId.of(meta["exchangeTimezoneName"].texto() ?: "America/New_York")
        } catch (e: Exception) {
            ZoneId.of("America/New_York")
        }
        val marcas = res["timestamp"]?.jsonArray ?: throw ErrorDatos("Sin datos de precios para $simbolo.")
        val ind = res["indicators"] as? JsonObject
        val q = ind?.get("quote")?.jsonArray?.firstOrNull() as? JsonObject
        val cierres = q?.get("close") as? kotlinx.serialization.json.JsonArray
        val vols = q?.get("volume") as? kotlinx.serialization.json.JsonArray
        val adj = (ind?.get("adjclose")?.jsonArray?.firstOrNull() as? JsonObject)?.get("adjclose")
            as? kotlinx.serialization.json.JsonArray

        val altos = q?.get("high") as? kotlinx.serialization.json.JsonArray
        val bajos = q?.get("low") as? kotlinx.serialization.json.JsonArray

        val fechas = ArrayList<LocalDate>()
        val cs = ArrayList<Double>()
        val vs = ArrayList<Double>()
        val hs = ArrayList<Double>()
        val ls = ArrayList<Double>()
        for (i in 0 until marcas.size) {
            val c = adj?.getOrNull(i).numero() ?: cierres?.getOrNull(i).numero() ?: continue
            // Ajuste como yfinance auto_adjust: factor = adjclose / close del mismo día.
            val cRaw = cierres?.getOrNull(i).numero()
            val aRaw = adj?.getOrNull(i).numero()
            val factor = if (cRaw != null && aRaw != null && cRaw != 0.0) aRaw / cRaw else 1.0
            val h = (highLow(altos, i)?.times(factor)) ?: Double.NaN
            val l = (highLow(bajos, i)?.times(factor)) ?: Double.NaN
            val ts = marcas[i].numero()?.toLong() ?: continue
            val f = Instant.ofEpochSecond(ts).atZone(zona).toLocalDate()
            val v = vols?.getOrNull(i).numero() ?: 0.0
            if (fechas.isNotEmpty() && fechas.last() == f) {   // mismo día (barra intradía): conserva la última
                cs[cs.size - 1] = c; vs[vs.size - 1] = v
                hs[hs.size - 1] = h; ls[ls.size - 1] = l
            } else {
                fechas.add(f); cs.add(c); vs.add(v); hs.add(h); ls.add(l)
            }
        }
        if (fechas.isEmpty()) throw ErrorDatos("Sin datos de precios para $simbolo.")

        val info = InfoInstrumento(
            simbolo = meta["symbol"].texto() ?: simbolo,
            nombre = meta["longName"].texto() ?: meta["shortName"].texto() ?: simbolo,
            moneda = meta["currency"].texto() ?: "USD",
            tipo = tipoDeYahoo(meta["instrumentType"].texto()),
            precioActual = meta["regularMarketPrice"].numero(),
        )
        val tieneHl = altos != null && bajos != null
        return Grafico(
            info,
            SerieDiaria(
                fechas, cs.toDoubleArray(), vs.toDoubleArray(),
                if (tieneHl) hs.toDoubleArray() else null,
                if (tieneHl) ls.toDoubleArray() else null,
            ),
        )
    }

    private fun highLow(arr: kotlinx.serialization.json.JsonArray?, i: Int): Double? =
        arr?.getOrNull(i).numero()

    /** Busca acciones/ETFs por ticker o nombre; la coincidencia exacta va primero. */
    suspend fun buscar(texto: String): List<Candidato> {
        val consulta = texto.trim()
        if (consulta.isEmpty()) return emptyList()
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegments("v1/finance/search")
            .addQueryParameter("q", consulta)
            .addQueryParameter("quotesCount", "8")
            .addQueryParameter("newsCount", "0")
            .build()
        val r = cliente.ejecutar(peticion(url))
        if (r.codigo != 200) fallar(r.codigo, consulta)

        var candidatos = try {
            val quotes = jsonRico.parseToJsonElement(r.cuerpo).jsonObject["quotes"]?.jsonArray ?: emptyList()
            quotes.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val tipo = tipoDeYahoo(o["quoteType"].texto()) ?: return@mapNotNull null
                val simbolo = o["symbol"].texto()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Candidato(
                    simbolo,
                    o["shortname"].texto() ?: o["longname"].texto() ?: "",
                    tipo,
                    o["exchDisp"].texto() ?: o["exchange"].texto() ?: "",
                )
            }
        } catch (e: Exception) {
            throw ErrorDatos("Respuesta inesperada de la búsqueda de Yahoo Finance.", null, e)
        }

        if (candidatos.isEmpty() && !consulta.contains(' ')) {   // ticker directo, como el bot
            try {
                val info = grafico(consulta.uppercase(), "5d").info
                if (info.tipo != null) {
                    candidatos = listOf(Candidato(consulta.uppercase(), info.nombre, info.tipo, ""))
                }
            } catch (e: ErrorDatos) {
                return emptyList()
            }
        }
        val exactos = candidatos.filter { it.simbolo.equals(consulta, ignoreCase = true) }
        return exactos + candidatos.filter { it !in exactos }
    }

    /** Último cierre de CLP=X; si falla usa [respaldo] (p. ej. el de estado.json) o 950.0. */
    suspend fun usdClp(respaldo: Double? = null): Double =
        try {
            grafico("CLP=X", "5d").serie.cierres.lastOrNull { !it.isNaN() && it > 0 }
                ?: respaldo ?: 950.0
        } catch (e: ErrorDatos) {
            respaldo ?: 950.0
        }
}
