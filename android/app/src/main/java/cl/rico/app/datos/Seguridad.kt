package cl.rico.app.datos

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface Cifrador {
    fun cifrar(datos: ByteArray): ByteArray
    fun descifrar(datos: ByteArray): ByteArray
}

/** AES/GCM/NoPadding de 256 bits con clave en Android Keystore (alias "rico_token"); IV de 12 bytes antepuesto. */
class CifradorKeystore(private val alias: String = "rico_token") : Cifrador {
    private companion object {
        const val PROVEEDOR = "AndroidKeyStore"
        const val TRANSFORMACION = "AES/GCM/NoPadding"
        const val LARGO_IV = 12
        const val LARGO_TAG_BITS = 128
    }

    private fun clave(): SecretKey {
        val ks = KeyStore.getInstance(PROVEEDOR).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVEEDOR)
        gen.init(
            KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun cifrar(datos: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORMACION)
        c.init(Cipher.ENCRYPT_MODE, clave())
        return c.iv + c.doFinal(datos)
    }

    override fun descifrar(datos: ByteArray): ByteArray {
        require(datos.size > LARGO_IV) { "Datos cifrados inválidos" }
        val c = Cipher.getInstance(TRANSFORMACION)
        c.init(Cipher.DECRYPT_MODE, clave(), GCMParameterSpec(LARGO_TAG_BITS, datos, 0, LARGO_IV))
        return c.doFinal(datos, LARGO_IV, datos.size - LARGO_IV)
    }
}

/** Guarda/lee el token de GitHub cifrado (base64) sobre un almacenamiento simple (DataStore en la app). */
class GestorToken(
    private val cifrador: Cifrador,
    private val leerCifrado: suspend () -> String?,
    private val escribirCifrado: suspend (String?) -> Unit,
) {
    /** Token en claro o null si no hay o no se puede descifrar (p. ej. clave perdida). */
    suspend fun leer(): String? {
        val b64 = leerCifrado()?.takeIf { it.isNotBlank() } ?: return null
        return try {
            String(cifrador.descifrar(Base64.getDecoder().decode(b64)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    suspend fun guardar(token: String) {
        val limpio = token.trim()
        if (limpio.isEmpty()) return borrar()
        escribirCifrado(Base64.getEncoder().encodeToString(cifrador.cifrar(limpio.toByteArray(Charsets.UTF_8))))
    }

    suspend fun borrar() = escribirCifrado(null)
}
