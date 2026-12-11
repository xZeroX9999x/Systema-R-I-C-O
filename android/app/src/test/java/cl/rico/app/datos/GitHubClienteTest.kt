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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Base64

class AlmacenMemoria : AlmacenArchivos {
    val textos = mutableMapOf<String, String>()
    val etags = mutableMapOf<String, String?>()
    override suspend fun etag(nombre: String): String? = etags[nombre]
    override suspend fun leer(nombre: String): String? = textos[nombre]
    override suspend fun guardar(nombre: String, texto: String, etag: String?) {
        textos[nombre] = texto
        etags[nombre] = etag
    }
}

class GitHubClienteTest {
    private lateinit var servidor: MockWebServer
    private val almacen = AlmacenMemoria()

    @Before
    fun preparar() {
        servidor = MockWebServer()
        servidor.start()
    }

    @After
    fun cerrar() {
        servidor.shutdown()
    }

    private fun cliente(token: String?) = GitHubCliente(
        repo = "u/r",
        proveedorToken = { token },
        cliente = OkHttpClient(),
        almacen = almacen,
        baseUrl = servidor.url("/").toString().trimEnd('/'),
        rawBaseUrl = servidor.url("/raw").toString().trimEnd('/'),
    )

    private val estadoJson = """
        {"version_esquema":1,"generado_en":"2026-12-12T14:00:00Z","usd_clp":950.12,
         "config":{"max_peso_accion":0.2},
         "regimen":{"estado":"NORMAL","pausar_acciones":false,"mensaje":""},
         "posiciones":{"NVDA":{"precio_compra":212.15,"fecha_compra":"2026-05-02","unidades":1.21,
                                "invertido_usd":256.6,"origen":"operaciones"}},
         "campo_futuro":123}
    """.trimIndent()

    private fun contenidoGitHub(texto: String, sha: String): String {
        val b64 = Base64.getEncoder().encodeToString(texto.toByteArray()).chunked(20).joinToString("\\n")
        return """{"content":"$b64","sha":"$sha","encoding":"base64"}"""
    }

    @Test
    fun sinTokenLeeEstadoPorRawYLuego304UsaCache() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"abc\"").setBody(estadoJson))
        servidor.enqueue(MockResponse().setResponseCode(304))
        val gh = cliente(null)

        val e1 = gh.estado()
        assertEquals("2026-12-12T14:00:00Z", e1.generadoEn)
        val r1 = servidor.takeRequest()
        assertEquals("/raw/u/r/main/datos/estado.json", r1.path)
        assertNull(r1.getHeader("Authorization"))
        assertNull(r1.getHeader("If-None-Match"))

        assertEquals(e1, gh.estado())
        assertEquals("\"abc\"", servidor.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun datoNoPublicadoDaMensajeDelBot() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(404).setBody("404: Not Found"))
        try {
            cliente(null).stops()
            fail("debía lanzar ErrorDatos")
        } catch (e: ErrorDatos) {
            assertEquals("El bot aún no ha publicado stops.json; aparecerá cuando corra su próxima ejecución.", e.message)
        }
    }

    @Test
    fun conTokenLeeEstadoPorApiYLuego304UsaCache() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).addHeader("ETag", "\"abc\"").setBody(estadoJson))
        servidor.enqueue(MockResponse().setResponseCode(304))
        val gh = cliente("tok")

        val e1 = gh.estado()
        assertEquals("2026-12-12T14:00:00Z", e1.generadoEn)
        assertEquals(0.2, e1.config.maxPesoAccion, 0.0)
        assertEquals(212.15, e1.posiciones.getValue("NVDA").precioCompra, 0.0)
        val r1 = servidor.takeRequest()
        assertEquals("/repos/u/r/contents/datos/estado.json?ref=main", r1.path)
        assertEquals("application/vnd.github.raw+json", r1.getHeader("Accept"))
        assertEquals("2022-11-28", r1.getHeader("X-GitHub-Api-Version"))
        assertEquals("Bearer tok", r1.getHeader("Authorization"))
        assertNull(r1.getHeader("If-None-Match"))

        val e2 = gh.estado()
        assertEquals(e1, e2)
        assertEquals("\"abc\"", servidor.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun agregarOperacionReintentaTras409YConservaContenido() = runBlocking {
        val original = "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n2026-01-05,VT,COMPRA,30000,100,950,ok"
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(contenidoGitHub(original, "sha1")))
        servidor.enqueue(MockResponse().setResponseCode(409).setBody("""{"message":"conflict"}"""))
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(contenidoGitHub(original, "sha2")))
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        val op = Operacion(LocalDate.parse("2026-12-01"), "NVDA", TipoOperacion.COMPRA,
            12500.0, 130.5, 950.0, "a, b")
        cliente("tok").agregarOperacion(op)

        val peticiones = List(4) { servidor.takeRequest() }
        assertEquals(listOf("GET", "PUT", "GET", "PUT"), peticiones.map { it.method })
        val put = peticiones[3]
        assertEquals("/repos/u/r/contents/operaciones.csv", put.path)
        val cuerpo = jsonRico.parseToJsonElement(put.body.readUtf8()).jsonObject
        assertEquals("sha2", cuerpo["sha"]!!.jsonPrimitive.content)
        assertEquals("main", cuerpo["branch"]!!.jsonPrimitive.content)
        assertEquals("App: COMPRA NVDA 12500 CLP", cuerpo["message"]!!.jsonPrimitive.content)
        val contenido = String(Base64.getDecoder().decode(cuerpo["content"]!!.jsonPrimitive.content))
        assertEquals(original + "\n2026-12-01,NVDA,COMPRA,12500,130.5,950,\"a, b\"\n", contenido)
    }

    @Test
    fun agregarOperacionSinTokenFalla() = runBlocking {
        val op = Operacion(LocalDate.parse("2026-12-01"), "VT", TipoOperacion.COMPRA, 1000.0, 10.0, 950.0)
        try {
            cliente(null).agregarOperacion(op)
            fail("debía lanzar ErrorDatos")
        } catch (e: ErrorDatos) {
            assertTrue(e.message!!.contains("token"))
        }
    }

    @Test
    fun error401DaMensajeClaro() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Bad credentials"}"""))
        val op = Operacion(LocalDate.parse("2026-12-01"), "VT", TipoOperacion.COMPRA, 1000.0, 10.0, 950.0)
        try {
            cliente("mala").agregarOperacion(op)
            fail("debía lanzar ErrorDatos")
        } catch (e: ErrorDatos) {
            assertEquals("Token inválido o sin permiso Contents: write sobre el repo", e.message)
        }
    }

    @Test
    fun operacionesLeeCsvYSha() = runBlocking {
        val csv = "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n2026-01-05,VT,COMPRA,30000,100,950,ok\n"
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(contenidoGitHub(csv, "s9")))
        val (ops, sha) = cliente("t").operaciones()
        assertEquals("s9", sha)
        assertEquals(1, ops.size)
        assertEquals("VT", ops[0].ticker)
    }

    @Test
    fun sinTokenLeeOperacionesPorRaw() = runBlocking {
        val csv = "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n2026-01-05,VT,COMPRA,30000,100,950,ok\n"
        servidor.enqueue(MockResponse().setResponseCode(200).setBody(csv))
        val (ops, sha) = cliente(null).operaciones()
        assertEquals("/raw/u/r/main/operaciones.csv", servidor.takeRequest().path)
        assertEquals("", sha)
        assertEquals("VT", ops.single().ticker)
    }

    @Test
    fun validarTokenRequierePush() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""{"permissions":{"push":true}}"""))
        assertTrue(cliente("t").validarToken().valido)
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""{"permissions":{"push":false}}"""))
        assertTrue(!cliente("t").validarToken().valido)
    }

    @Test
    fun ultimaReleaseTomaElPrimerApk() = runBlocking {
        servidor.enqueue(MockResponse().setResponseCode(200).setBody("""
            {"tag_name":"v1.0.7","name":"Versión 7","body":"notas","published_at":"2026-12-10T10:00:00Z",
             "assets":[{"name":"mapa.txt","browser_download_url":"http://x/mapa.txt"},
                       {"name":"rico.apk","browser_download_url":"http://x/rico.apk"}]}
        """.trimIndent()))
        val r = cliente(null).ultimaRelease()!!
        assertEquals("v1.0.7", r.tag)
        assertEquals("http://x/rico.apk", r.urlApk)
        assertEquals("2026-12-10T10:00:00Z", r.publicadoEn)
    }
}
