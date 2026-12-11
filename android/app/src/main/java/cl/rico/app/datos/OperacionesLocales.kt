package cl.rico.app.datos

import cl.rico.app.dominio.Operacion
import cl.rico.app.dominio.parsearOperaciones
import cl.rico.app.dominio.serializarOperaciones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Operaciones guardadas solo en el teléfono (cuando no hay token, o pendientes de subir a GitHub).
 * Mismo formato CSV que operaciones.csv, en filesDir/operaciones_locales.csv.
 */
class OperacionesLocales(private val directorio: File) {
    private val candado = Mutex()
    private val archivo get() = File(directorio, "operaciones_locales.csv")

    suspend fun leer(): List<Operacion> = withContext(Dispatchers.IO) {
        candado.withLock { leerSinCandado() }
    }

    private fun leerSinCandado(): List<Operacion> =
        archivo.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.let(::parsearOperaciones).orEmpty()

    suspend fun agregar(op: Operacion) = withContext(Dispatchers.IO) {
        candado.withLock { escribir(leerSinCandado() + op) }
    }

    /** Quita la primera operación igual a [op] (tras subirla a GitHub). */
    suspend fun quitar(op: Operacion) = withContext(Dispatchers.IO) {
        candado.withLock {
            val ops = leerSinCandado().toMutableList()
            val i = ops.indexOf(op)
            if (i >= 0) {
                ops.removeAt(i)
                escribir(ops)
            }
        }
    }

    private fun escribir(ops: List<Operacion>) {
        directorio.mkdirs()
        if (ops.isEmpty()) {
            archivo.delete()
            return
        }
        val texto = serializarOperaciones(ops)
        val tmp = File(directorio, "operaciones_locales.csv.tmp")
        tmp.writeText(texto, Charsets.UTF_8)
        if (!tmp.renameTo(archivo)) {
            archivo.writeText(texto, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
