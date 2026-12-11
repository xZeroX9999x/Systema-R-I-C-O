package cl.rico.app.datos

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Cifrador falso (XOR) para probar sin Android Keystore. */
class CifradorFalso : Cifrador {
    override fun cifrar(datos: ByteArray) = ByteArray(datos.size) { (datos[it].toInt() xor 0x5A).toByte() }
    override fun descifrar(datos: ByteArray) = cifrar(datos)
}

class GestorTokenTest {
    @Test
    fun guardaCifradoYLeeEnClaro() = runBlocking {
        var almacenado: String? = null
        val g = GestorToken(CifradorFalso(), { almacenado }, { almacenado = it })
        assertNull(g.leer())
        g.guardar("  ghp_secreto  ")
        assertNotEquals("ghp_secreto", almacenado)
        assertEquals("ghp_secreto", g.leer())
        g.borrar()
        assertNull(g.leer())
    }
}
