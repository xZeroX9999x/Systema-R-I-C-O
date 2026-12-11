package cl.rico.app.datos

import cl.rico.app.dominio.Operacion
import cl.rico.app.dominio.TipoOperacion
import cl.rico.app.dominio.jsonRico
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.util.Base64

class OperacionesSinTokenTest {
    @get:Rule val carpeta = TemporaryFolder()
    private lateinit var servidor: MockWebServer

    private val op1 = Operacion(LocalDate.parse("2026-12-01"), "NVDA", TipoOperacion.COMPRA, 12500.0, 130.5, 950.0, "a, b")
    private val op2 = Operacion(LocalDate.parse("2026-12-02"), "VT", TipoOperacion.VENTA, 1000.0, 10.25, 951.5)
    private val cabecera = "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n"

    @Before
    fun preparar() {
        servidor = MockWebServer()
        servidor.start()
    }

    @After
    fun cerrar() {
        servidor.shutdown()
    }

    private fun repo(token: () -> String?, locales: OperacionesLocales): RicoRepositorio {
        val gh = GitHubCliente(
            repo = "u/r",
            proveedorToken = { token() },
            cliente = OkHttpClient(),
            almacen = AlmacenMemoria(),
            baseUrl = servidor.url("/").toString().trimEnd('/'),
            rawBaseUrl = servidor.url("/raw").toString().trimEnd('/'),
        )
        return RicoRepositorio(gh, YahooCliente(OkHttpClient(), servidor.url("/y").toString().trimEnd('/')), null, locales)
    }

    @Test
    fun localesConservanOrdenYQuitarBorraSoloUna() = runBlocking {
        val loc = OperacionesLocales(carpeta.root)
        assertEquals(emptyList<Operacion>(), loc.leer())
        loc.agregar(op1)
        loc.agregar(op2)
        loc.agregar(op1)
        assertEquals(listOf(op1, op2, op1), loc.leer())
        loc.quitar(op1)
        assertEquals(listOf(op2, op1), loc.leer())
        loc.quitar(op2)
        loc.quitar(op1)
        assertEquals(emptyList<Operacion>(), loc.leer())
    }

    @Test
    fun sinTokenGuardaEnTelefonoYLaMuestraJuntoALasDeGitHub() = runBlocking {
        val loc = OperacionesLocales(carpeta.root)
        val r = repo({ null }, loc)

        assertEquals(GuardadoOperacion.TELEFONO, r.registrarOperacion(op1))
        assertEquals(0, servidor.requestCount)   // no tocó GitHub

        servidor.enqueue(MockResponse().setResponseCode(200).setBody(cabecera + "2026-01-05,VT,COMPRA,30000,100,950,ok\n"))
        val mostradas = r.operacionesParaMostrar()
        assertEquals("/raw/u/r/main/operaciones.csv", servidor.takeRequest().path)
        assertEquals(listOf("VT" to false, "NVDA" to true), mostradas.map { it.operacion.ticker to it.soloTelefono })
    }

    @Test
    fun conTokenSubeLasPendientesEnOrdenYLasQuitaDelTelefono() = runBlocking {
        val loc = OperacionesLocales(carpeta.root)
        loc.agregar(op1)
        loc.agregar(op2)
        val r = repo({ "tok" }, loc)

        fun contenido(texto: String) =
            """{"content":"${Base64.getEncoder().encodeToString(texto.toByteArray())}","sha":"s"}"""
        servidor.enqueue(MockResponse().setResponseCode(404))                       // GET (no existe)
        servidor.enqueue(MockResponse().setResponseCode(201).setBody("{}"))         // PUT op1
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(contenido(cabecera + "x\n")))  // GET
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("{}"))         // PUT op2

        assertEquals(2, r.sincronizarPendientes())
        assertTrue(loc.leer().isEmpty())

        val pet = List(4) { servidor.takeRequest() }
        assertEquals(listOf("GET", "PUT", "GET", "PUT"), pet.map { it.method })
        val mensajes = listOf(pet[1], pet[3]).map {
            jsonRico.parseToJsonElement(it.body.readUtf8()).jsonObject["message"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("App: COMPRA NVDA 12500 CLP", "App: VENTA VT 1000 CLP"), mensajes)
    }

    @Test
    fun conTokenSinConexionQuedaEnTelefono() = runBlocking {
        val loc = OperacionesLocales(carpeta.root)
        val r = repo({ "tok" }, loc)
        servidor.shutdown()   // cualquier petición falla por red
        assertEquals(GuardadoOperacion.TELEFONO, r.registrarOperacion(op1))
        assertEquals(listOf(op1), loc.leer())
    }
}
