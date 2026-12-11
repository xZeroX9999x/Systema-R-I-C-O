package cl.rico.app.datos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Guarda en disco (filesDir) el último estado.json / stops.json válido para uso sin conexión. */
class CacheArchivos(private val directorio: File) {
    private fun archivo(nombre: String) = File(directorio, "cache_$nombre")

    suspend fun guardar(nombre: String, texto: String) = withContext(Dispatchers.IO) {
        directorio.mkdirs()
        val destino = archivo(nombre)
        val tmp = File(directorio, "cache_$nombre.tmp")
        tmp.writeText(texto, Charsets.UTF_8)
        if (!tmp.renameTo(destino)) {
            destino.writeText(texto, Charsets.UTF_8)
            tmp.delete()
        }
    }

    suspend fun leer(nombre: String): String? = withContext(Dispatchers.IO) {
        archivo(nombre).takeIf { it.isFile }?.readText(Charsets.UTF_8)
    }
}

/** Une ETag (preferencias) y texto (archivos) para [GitHubCliente]. */
class AlmacenLocal(
    private val preferencias: Preferencias,
    private val cache: CacheArchivos,
) : AlmacenArchivos {
    override suspend fun etag(nombre: String): String? = preferencias.etag(nombre)
    override suspend fun leer(nombre: String): String? = cache.leer(nombre)
    override suspend fun guardar(nombre: String, texto: String, etag: String?) {
        cache.guardar(nombre, texto)
        preferencias.guardarEtag(nombre, etag)
    }
}
