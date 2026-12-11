package cl.rico.app.datos

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cl.rico.app.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.ricoDataStore by preferencesDataStore(name = "rico_prefs")

data class Avisos(val stops: Boolean = true, val compraMes: Boolean = true, val nuevaVersion: Boolean = true)

data class AlertaStopsAvisada(val fecha: String, val tickers: Set<String>)

/** Preferencias de la app sobre DataStore. Todas las operaciones son suspend (no bloquean el hilo principal). */
class Preferencias(private val contexto: Context) {
    private object K {
        val TOKEN = stringPreferencesKey("token_cifrado")
        val REPO = stringPreferencesKey("repo")
        val AVISO_STOPS = booleanPreferencesKey("aviso_stops")
        val AVISO_COMPRA_MES = booleanPreferencesKey("aviso_compra_mes")
        val AVISO_NUEVA_VERSION = booleanPreferencesKey("aviso_nueva_version")
        val TAG_AVISADO = stringPreferencesKey("ultimo_tag_avisado")
        val COMPRA_AVISADA = stringPreferencesKey("ultima_compra_avisada")
        val ALERTA_STOPS = stringPreferencesKey("ultima_alerta_stops_avisada")
        val REFRESCO = longPreferencesKey("ultimo_refresco")
    }

    private val datos get() = contexto.ricoDataStore

    private suspend fun <T> leer(clave: Preferences.Key<T>): T? = datos.data.first()[clave]

    private suspend fun <T> escribir(clave: Preferences.Key<T>, valor: T?) {
        datos.edit { if (valor == null) it.remove(clave) else it[clave] = valor }
    }

    // --- token (cifrado) y repo
    suspend fun tokenCifrado(): String? = leer(K.TOKEN)
    suspend fun guardarTokenCifrado(b64: String?) = escribir(K.TOKEN, b64)

    suspend fun repo(): String = leer(K.REPO)?.takeIf { it.isNotBlank() } ?: BuildConfig.REPO_GITHUB
    suspend fun guardarRepo(repo: String) = escribir(K.REPO, repo.trim().ifEmpty { null })

    // --- avisos
    val avisos: Flow<Avisos> = contexto.ricoDataStore.data.map {
        Avisos(
            it[K.AVISO_STOPS] ?: true,
            it[K.AVISO_COMPRA_MES] ?: true,
            it[K.AVISO_NUEVA_VERSION] ?: true,
        )
    }

    suspend fun avisosActuales(): Avisos = avisos.first()
    suspend fun avisoStops(activo: Boolean) = escribir(K.AVISO_STOPS, activo)
    suspend fun avisoCompraMes(activo: Boolean) = escribir(K.AVISO_COMPRA_MES, activo)
    suspend fun avisoNuevaVersion(activo: Boolean) = escribir(K.AVISO_NUEVA_VERSION, activo)

    // --- ETag por archivo
    suspend fun etag(nombre: String): String? = leer(stringPreferencesKey("etag_$nombre"))
    suspend fun guardarEtag(nombre: String, etag: String?) = escribir(stringPreferencesKey("etag_$nombre"), etag)

    // --- control de avisos ya emitidos
    suspend fun ultimoTagAvisado(): String? = leer(K.TAG_AVISADO)
    suspend fun guardarTagAvisado(tag: String) = escribir(K.TAG_AVISADO, tag)

    suspend fun ultimaCompraAvisada(): String? = leer(K.COMPRA_AVISADA)
    suspend fun guardarCompraAvisada(fecha: String) = escribir(K.COMPRA_AVISADA, fecha)

    suspend fun ultimaAlertaStopsAvisada(): AlertaStopsAvisada? {
        val v = leer(K.ALERTA_STOPS) ?: return null
        val fecha = v.substringBefore('|')
        val tickers = v.substringAfter('|', "").split(',').filter { it.isNotEmpty() }.toSet()
        return AlertaStopsAvisada(fecha, tickers)
    }

    suspend fun guardarAlertaStopsAvisada(fecha: String, tickers: Collection<String>) =
        escribir(K.ALERTA_STOPS, fecha + "|" + tickers.toSortedSet().joinToString(","))

    // --- último refresco (epoch ms)
    suspend fun ultimoRefresco(): Long? = leer(K.REFRESCO)
    suspend fun guardarUltimoRefresco(ms: Long) = escribir(K.REFRESCO, ms)
}
