package cl.rico.app

import android.app.Application
import cl.rico.app.datos.AlmacenLocal
import cl.rico.app.datos.CacheArchivos
import cl.rico.app.datos.Cifrador
import cl.rico.app.datos.CifradorKeystore
import cl.rico.app.datos.GestorToken
import cl.rico.app.datos.GitHubCliente
import cl.rico.app.datos.OperacionesLocales
import cl.rico.app.datos.Preferencias
import cl.rico.app.datos.RicoRepositorio
import cl.rico.app.datos.YahooCliente
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Contenedor manual de dependencias; todo es perezoso para no trabajar en el arranque. */
class Contenedor(private val app: Application) {
    val clienteHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .cache(Cache(File(app.cacheDir, "http"), 10L * 1024 * 1024))
            .build()
    }

    val preferencias: Preferencias by lazy { Preferencias(app) }

    private val cifrador: Cifrador by lazy { CifradorKeystore() }

    val gestorToken: GestorToken by lazy {
        GestorToken(cifrador, { preferencias.tokenCifrado() }, { preferencias.guardarTokenCifrado(it) })
    }

    val cacheArchivos: CacheArchivos by lazy { CacheArchivos(app.filesDir) }

    val yahoo: YahooCliente by lazy { YahooCliente(clienteHttp) }

    val github: GitHubCliente by lazy {
        GitHubCliente(
            repo = BuildConfig.REPO_GITHUB,
            proveedorToken = { gestorToken.leer() },
            cliente = clienteHttp,
            almacen = AlmacenLocal(preferencias, cacheArchivos),
            proveedorRepo = { preferencias.repo() },
        )
    }

    val operacionesLocales: OperacionesLocales by lazy { OperacionesLocales(app.filesDir) }

    val repositorio: RicoRepositorio by lazy {
        RicoRepositorio(github, yahoo, preferencias, operacionesLocales)
    }
}
