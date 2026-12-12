package cl.rico.app.datos

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class YahooClienteTest {
    private lateinit var servidor: MockWebServer
    private lateinit var yahoo: YahooCliente

    @Before
    fun preparar() {
        servidor = MockWebServer()
        servidor.start()
        yahoo = YahooCliente(OkHttpClient(), servidor.url("/").toString().trimEnd('/'))
    }

    @After
    fun cerrar() {
        servidor.shutdown()
    }

    // 2024-01-02 20:00 UTC = 2024-01-03 05:00 en Tokio
    private val t1 = 1704225600L
    private val chart = """
        {"chart":{"result":[{
          "meta":{"symbol":"VT","currency":"USD","longName":"Vanguard Total World","shortName":"VT",
                  "instrumentType":"ETF","regularMarketPrice":11.5,"exchangeTimezoneName":"Asia/Tokyo"},
          "timestamp":[$t1,${t1 + 86400},${t1 + 2 * 86400}],
          "indicators":{
            "quote":[{"close":[10.0,11.0,null],"volume":[100,null,200]}],
            "adjclose":[{"adjclose":[10.5,null,null]}]}
        }],"error":null}}
    """.trimIndent()

    @Test
    fun graficoUsaAdjcloseConFallbackYDescartaNulos() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(chart))
        val g = yahoo.grafico("VT", "1y")
        val req = servidor.takeRequest()
        assertEquals("/v8/finance/chart/VT?range=1y&interval=1d&includeAdjustedClose=true", req.path)
        assertTrue(req.getHeader("User-Agent")!!.contains("Mozilla"))

        assertEquals(listOf(LocalDate.parse("2024-01-03"), LocalDate.parse("2024-01-04")), g.serie.fechas)
        assertEquals(listOf(10.5, 11.0), g.serie.cierres.toList())
        assertEquals(listOf(100.0, 0.0), g.serie.volumenes.toList())
        assertEquals("Vanguard Total World", g.info.nombre)
        assertEquals("ETF", g.info.tipo)
        assertEquals("USD", g.info.moneda)
        assertEquals(11.5, g.info.precioActual!!, 0.0)
    }

    @Test
    fun graficoAjustaMaximosYMinimosConFactorAdjclose() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""
            {"chart":{"result":[{"meta":{"exchangeTimezoneName":"UTC"},
              "timestamp":[$t1,${t1 + 86400}],
              "indicators":{
                "quote":[{"close":[10.0,20.0],"high":[11.0,null],"low":[9.0,18.0],"volume":[1,2]}],
                "adjclose":[{"adjclose":[5.0,null]}]}
            }],"error":null}}
        """.trimIndent()))
        val g = yahoo.grafico("XX", "1y")
        assertEquals(listOf(5.0, 20.0), g.serie.cierres.toList())
        assertEquals(5.5, g.serie.maximos!![0], 1e-12)
        assertTrue(g.serie.maximos!![1].isNaN())
        assertEquals(listOf(4.5, 18.0), g.serie.minimos!!.toList())
    }

    @Test
    fun errorHttpDaMensajeEnEspanol() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        try {
            yahoo.grafico("ZZZZ", "5d")
            fail("debía lanzar ErrorDatos")
        } catch (e: ErrorDatos) {
            assertTrue(e.message!!.contains("No se encontró"))
        }
    }

    @Test
    fun buscarFiltraOpcionesYPoneExactoPrimero() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""
            {"quotes":[
              {"symbol":"VTI","shortname":"Vanguard Total Stock","quoteType":"ETF","exchDisp":"NYSEArca"},
              {"symbol":"VT220101C00050000","quoteType":"OPTION"},
              {"symbol":"VT","shortname":"Vanguard Total World","quoteType":"ETF","exchDisp":"NYSEArca"},
              {"symbol":"VTRS","longname":"Viatris","quoteType":"EQUITY","exchange":"NMS"}
            ]}
        """.trimIndent()))
        val r = yahoo.buscar("vt")
        assertTrue(servidor.takeRequest().path!!.startsWith("/v1/finance/search?q=vt&quotesCount=8&newsCount=0"))
        assertEquals(listOf("VT", "VTI", "VTRS"), r.map { it.simbolo })
        assertEquals("ACCION", r[2].tipo)
        assertEquals("NYSEArca", r[0].bolsa)
    }

    @Test
    fun usdClpUsaElUltimoCierreYRespaldo() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""
            {"chart":{"result":[{"meta":{"exchangeTimezoneName":"UTC"},"timestamp":[$t1,${t1 + 86400}],
             "indicators":{"quote":[{"close":[940.0,951.5],"volume":[0,0]}]}}],"error":null}}
        """.trimIndent()))
        assertEquals(951.5, yahoo.usdClp(), 0.0)

        servidor.enqueue(MockResponse().setResponseCode(500))
        assertEquals(960.0, yahoo.usdClp(960.0), 0.0)
        servidor.enqueue(MockResponse().setResponseCode(500))
        assertEquals(950.0, yahoo.usdClp(), 0.0)
    }
}
