package cl.rico.app.datos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Error de la capa de datos con mensaje listo para mostrar al usuario (en español). */
class ErrorDatos(mensaje: String, val codigo: Int? = null, causa: Throwable? = null) :
    Exception(mensaje, causa)

/** Respuesta HTTP ya leída (cuerpo como texto). Las cabeceras se indexan en minúsculas. */
class RespuestaHttp(val codigo: Int, val cuerpo: String, private val cabeceras: Map<String, String>) {
    fun cabecera(nombre: String): String? = cabeceras[nombre.lowercase()]
}

/** Ejecuta la petición en Dispatchers.IO; los fallos de red se traducen a [ErrorDatos]. */
internal suspend fun OkHttpClient.ejecutar(peticion: Request): RespuestaHttp =
    withContext(Dispatchers.IO) {
        try {
            newCall(peticion).execute().use { r ->
                RespuestaHttp(
                    r.code,
                    r.body.string(),
                    r.headers.toMultimap().mapValues { (_, v) -> v.first() },
                )
            }
        } catch (e: IOException) {
            throw ErrorDatos("Sin conexión o tiempo de espera agotado. Revisa tu internet.", null, e)
        }
    }
