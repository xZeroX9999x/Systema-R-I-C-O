package cl.rico.app.datos

import cl.rico.app.dominio.Operacion
import cl.rico.app.dominio.CABECERA_OPERACIONES
import cl.rico.app.dominio.formatearNumero
import cl.rico.app.dominio.jsonRico
import cl.rico.app.dominio.lineaCsv
import cl.rico.app.dominio.parsearOperaciones
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/** Persistencia del último archivo válido y su ETag (la implementa la capa Android; en tests, memoria). */
interface AlmacenArchivos {
    suspend fun etag(nombre: String): String?
    suspend fun leer(nombre: String): String?
    suspend fun guardar(nombre: String, texto: String, etag: String?)
}

data class ReleaseInfo(
    val tag: String,
    val nombre: String,
    val notas: String,
    val urlApk: String?,
    val publicadoEn: String,
)

data class ValidacionToken(val valido: Boolean, val mensaje: String)

private class ArchivoRemoto(val texto: String, val sha: String)

private fun JsonElement?.texto(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

const val MENSAJE_TOKEN = "Token inválido o sin permiso Contents: write sobre el repo"

/**
 * Cliente de GitHub para leer datos publicados y registrar operaciones.
 * Sin token lee los archivos del repo público por raw.githubusercontent.com (sin el límite de 60
 * consultas/hora de la API anónima); con token usa la API REST, que además permite escribir.
 */
class GitHubCliente(
    private val repo: String,
    private val proveedorToken: suspend () -> String?,
    private val cliente: OkHttpClient,
    private val almacen: AlmacenArchivos,
    private val baseUrl: String = "https://api.github.com",
    private val proveedorRepo: (suspend () -> String)? = null,
    private val rawBaseUrl: String = "https://raw.githubusercontent.com",
) {
    private companion object {
        const val ACCEPT_JSON = "application/vnd.github+json"
        const val ACCEPT_RAW = "application/vnd.github.raw+json"
        const val RUTA_OPERACIONES = "/contents/operaciones.csv"
        const val MAX_INTENTOS = 3
    }

    private suspend fun repoActual(): String = proveedorRepo?.invoke() ?: repo

    suspend fun tieneToken(): Boolean = !proveedorToken().isNullOrBlank()

    /** GET anónimo de un archivo del repo en main por raw.githubusercontent.com. */
    private suspend fun pedirRaw(rutaArchivo: String, etag: String? = null): RespuestaHttp {
        val url = "$rawBaseUrl/${repoActual()}/main/$rutaArchivo".toHttpUrl()
        val b = Request.Builder().url(url).header("Cache-Control", "no-cache")
        if (etag != null) b.header("If-None-Match", etag)
        return cliente.ejecutar(b.get().build())
    }

    private suspend fun pedir(
        metodo: String,
        ruta: String,
        cuerpo: String? = null,
        accept: String = ACCEPT_JSON,
        etag: String? = null,
    ): RespuestaHttp {
        val url = "$baseUrl/repos/${repoActual()}$ruta".toHttpUrl()
        val b = Request.Builder().url(url)
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("Cache-Control", "no-cache")
        proveedorToken()?.takeIf { it.isNotBlank() }?.let { b.header("Authorization", "Bearer $it") }
        if (etag != null) b.header("If-None-Match", etag)
        if (cuerpo != null) b.method(metodo, cuerpo.toRequestBody("application/json".toMediaType()))
        else b.method(metodo, null)
        return cliente.ejecutar(b.build())
    }

    private fun fallar(r: RespuestaHttp): Nothing = throw ErrorDatos(
        when (r.codigo) {
            401 -> MENSAJE_TOKEN
            403 -> if (r.cabecera("x-ratelimit-remaining") == "0") {
                "Límite de consultas de la API de GitHub alcanzado; intenta más tarde."
            } else {
                MENSAJE_TOKEN
            }
            404 -> "No se encontró el repo o el archivo en GitHub (revisa el repo configurado y los permisos del token)."
            else -> "GitHub respondió con error HTTP ${r.codigo}."
        },
        r.codigo,
    )

    // --- estado.json / stops.json -----------------------------------------------------

    /** Descarga (o reutiliza la caché si 304) un archivo de datos/. Devuelve (texto, etag, vinoDeCache). */
    private suspend fun descargar(nombre: String): Triple<String, String?, Boolean> {
        val conToken = tieneToken()
        val ruta = "/contents/datos/$nombre?ref=main"
        suspend fun get(etag: String?) =
            if (conToken) pedir("GET", ruta, accept = ACCEPT_RAW, etag = etag) else pedirRaw("datos/$nombre", etag)
        val cache = almacen.leer(nombre)
        val etag = if (cache != null) almacen.etag(nombre) else null
        var r = get(etag)
        if (r.codigo == 304 && cache != null) return Triple(cache, etag, true)
        if (r.codigo == 304) r = get(null)
        if (r.codigo == 404) {
            throw ErrorDatos("El bot aún no ha publicado $nombre; aparecerá cuando corra su próxima ejecución.", 404)
        }
        if (r.codigo != 200) fallar(r)
        return Triple(r.cuerpo, r.cabecera("etag"), false)
    }

    private suspend fun <T> leerDatos(nombre: String, decodificar: (String) -> T): T {
        val (texto, etag, deCache) = descargar(nombre)
        val valor = try {
            decodificar(texto)
        } catch (e: SerializationException) {
            throw ErrorDatos("El archivo $nombre publicado por el bot tiene un formato inválido.", null, e)
        } catch (e: IllegalArgumentException) {
            throw ErrorDatos("El archivo $nombre publicado por el bot tiene un formato inválido.", null, e)
        }
        if (!deCache) almacen.guardar(nombre, texto, etag)
        return valor
    }

    suspend fun estado(): EstadoBot =
        leerDatos("estado.json") { jsonRico.decodeFromString(EstadoBot.serializer(), it) }

    suspend fun stops(): StopsBot =
        leerDatos("stops.json") { jsonRico.decodeFromString(StopsBot.serializer(), it) }

    /** Último estado.json válido guardado localmente (para uso sin conexión). */
    suspend fun estadoDesdeCache(): EstadoBot? =
        almacen.leer("estado.json")?.let {
            runCatching { jsonRico.decodeFromString(EstadoBot.serializer(), it) }.getOrNull()
        }

    suspend fun stopsDesdeCache(): StopsBot? =
        almacen.leer("stops.json")?.let {
            runCatching { jsonRico.decodeFromString(StopsBot.serializer(), it) }.getOrNull()
        }

    // --- operaciones.csv ---------------------------------------------------------------

    /** null si el archivo no existe (404). Sin token se lee por raw (sha vacío: solo lectura). */
    private suspend fun leerArchivoOperaciones(): ArchivoRemoto? {
        if (!tieneToken()) {
            val raw = pedirRaw("operaciones.csv")
            if (raw.codigo == 404) return null
            if (raw.codigo != 200) fallar(raw)
            return ArchivoRemoto(raw.cuerpo, "")
        }
        val r = pedir("GET", "$RUTA_OPERACIONES?ref=main")
        if (r.codigo == 404) return null
        if (r.codigo != 200) fallar(r)
        try {
            val o = jsonRico.parseToJsonElement(r.cuerpo).jsonObject
            val b64 = o["content"].texto().orEmpty()
            val texto = if (b64.isBlank()) "" else String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
            return ArchivoRemoto(texto, o["sha"].texto().orEmpty())
        } catch (e: Exception) {
            throw ErrorDatos("Respuesta inesperada de GitHub al leer operaciones.csv.", null, e)
        }
    }

    /** Operaciones del repo (en el orden del archivo) y el sha del archivo ("" si no existe). */
    suspend fun operaciones(): Pair<List<Operacion>, String> {
        val a = leerArchivoOperaciones() ?: return Pair(emptyList(), "")
        return Pair(parsearOperaciones(a.texto), a.sha)
    }

    /** Añade la operación AL FINAL de operaciones.csv (GET sha → PUT). Reintenta si el sha quedó viejo. */
    suspend fun agregarOperacion(op: Operacion) {
        if (proveedorToken().isNullOrBlank()) {
            throw ErrorDatos("Configura un token de GitHub en Ajustes para registrar operaciones.")
        }
        val mensaje = "App: ${op.tipo.name} ${op.ticker} ${formatearNumero(op.montoClp)} CLP"
        var ultima: RespuestaHttp? = null
        for (intento in 1..MAX_INTENTOS) {
            val actual = leerArchivoOperaciones()
            val base = actual?.texto.orEmpty()
            val nuevo = when {
                base.isBlank() -> CABECERA_OPERACIONES + "\n" + lineaCsv(op) + "\n"
                base.endsWith("\n") -> base + lineaCsv(op) + "\n"
                else -> base + "\n" + lineaCsv(op) + "\n"
            }
            val cuerpo = buildJsonObject {
                put("message", mensaje)
                put("content", Base64.getEncoder().encodeToString(nuevo.toByteArray(Charsets.UTF_8)))
                if (actual != null) put("sha", actual.sha)
                put("branch", "main")
            }.toString()
            val r = pedir("PUT", RUTA_OPERACIONES, cuerpo)
            when (r.codigo) {
                200, 201 -> return
                409, 422 -> ultima = r
                else -> fallar(r)
            }
        }
        throw ErrorDatos(
            "No se pudo guardar la operación: el archivo cambió mientras se escribía (HTTP ${ultima?.codigo}). Intenta de nuevo.",
            ultima?.codigo,
        )
    }

    // --- token / releases --------------------------------------------------------------

    suspend fun validarToken(): ValidacionToken {
        if (proveedorToken().isNullOrBlank()) return ValidacionToken(false, "No hay token configurado.")
        val r = pedir("GET", "")
        return when (r.codigo) {
            200 -> {
                val push = try {
                    (jsonRico.parseToJsonElement(r.cuerpo).jsonObject["permissions"] as? JsonObject)
                        ?.get("push")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true
                } catch (e: Exception) {
                    false
                }
                if (push) ValidacionToken(true, "Token válido con permiso de escritura.")
                else ValidacionToken(false, "El token puede leer el repo pero no tiene permiso Contents: write.")
            }
            401, 403, 404 -> ValidacionToken(false, MENSAJE_TOKEN)
            else -> fallar(r)
        }
    }

    /** Última release publicada o null si no hay ninguna. */
    suspend fun ultimaRelease(): ReleaseInfo? {
        val r = pedir("GET", "/releases/latest")
        if (r.codigo == 404) return null
        if (r.codigo != 200) fallar(r)
        try {
            val o = jsonRico.parseToJsonElement(r.cuerpo).jsonObject
            val apk = o["assets"]?.jsonArray
                ?.map { it.jsonObject }
                ?.firstOrNull { it["name"].texto().orEmpty().endsWith(".apk", ignoreCase = true) }
                ?.get("browser_download_url").texto()
            return ReleaseInfo(
                tag = o["tag_name"].texto().orEmpty(),
                nombre = o["name"].texto() ?: o["tag_name"].texto().orEmpty(),
                notas = o["body"].texto().orEmpty(),
                urlApk = apk,
                publicadoEn = o["published_at"].texto().orEmpty(),
            )
        } catch (e: Exception) {
            throw ErrorDatos("Respuesta inesperada de GitHub al consultar la última versión.", null, e)
        }
    }
}
