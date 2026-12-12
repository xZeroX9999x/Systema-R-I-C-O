package cl.rico.app.datos

import cl.rico.app.dominio.Compra
import cl.rico.app.dominio.ConfigRico
import cl.rico.app.dominio.Criterio
import cl.rico.app.dominio.NivelesAtr
import cl.rico.app.dominio.Operacion
import cl.rico.app.dominio.Posicion
import cl.rico.app.dominio.Regimen
import cl.rico.app.dominio.ResultadoActivo
import cl.rico.app.dominio.analizarAccion
import cl.rico.app.dominio.analizarEtf
import cl.rico.app.dominio.detectarRegimen
import cl.rico.app.dominio.evaluarCriterios
import cl.rico.app.dominio.montoSugerido
import cl.rico.app.dominio.nivelesAtr
import cl.rico.app.dominio.posicionesDesdeOperaciones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Origen { RED, CACHE }

/** Estado cargado con su procedencia; [fecha] es generado_en del bot. */
data class ResultadoEstado(val estado: EstadoBot, val origen: Origen, val fecha: String)

/** Análisis de un activo en vivo (cálculo local con las reglas del bot). */
data class AnalisisVivo(
    val info: InfoInstrumento,
    val tipo: String,
    val activo: ResultadoActivo,
    val regimen: Regimen,
    val criterios: List<Criterio>,
    val montoSugerido: Int,
    val explicacionMonto: String,
    val buffett: ResultadoBuffett?,
    val posicion: Posicion?,
)

data class FilaPortafolio(
    val simbolo: String,
    val esEtf: Boolean,
    val posicion: Posicion,
    val precioActual: Double?,
    val valorUsd: Double?,
    val valorClp: Double?,
    val resultadoPct: Double?,
    val pesoPct: Double?,
    val superaMaxPeso: Boolean,
    val accionAtr: String? = null,
    val stopVigente: Double? = null,
)

/** Operación para mostrar; [soloTelefono] = guardada en el teléfono y aún no está en GitHub. */
data class OperacionMostrada(val operacion: Operacion, val soloTelefono: Boolean)

/** Cómo quedó guardada una operación nueva. */
enum class GuardadoOperacion { GITHUB, TELEFONO }

data class Portafolio(
    val filas: List<FilaPortafolio>,
    val totalUsd: Double,
    val totalClp: Double,
    val invertidoUsd: Double,
    val resultadoPct: Double?,
    val usdClp: Double,
)

/** Orquesta GitHub (datos del bot y operaciones) y Yahoo (precios en vivo). Todo suspend, en Dispatchers.IO. */
class RicoRepositorio(
    private val github: GitHubCliente,
    private val yahoo: YahooCliente,
    private val preferencias: Preferencias? = null,
    private val locales: OperacionesLocales? = null,
    private val reloj: () -> Long = System::currentTimeMillis,
) {
    private companion object {
        const val TTL_REGIMEN_MS = 15 * 60 * 1000L
        const val TTL_OPERACIONES_MS = 60 * 1000L
        val ETFS_FIJOS = setOf("ITOT", "BND", "VT")
    }

    private class Memo<T>(val valor: T, val en: Long)

    private val candado = Mutex()
    private val candadoSync = Mutex()
    @Volatile private var ultimoIntentoSync = 0L
    @Volatile private var memoEstado: Memo<ResultadoEstado>? = null
    @Volatile private var memoOperaciones: Memo<List<Operacion>>? = null
    @Volatile private var memoRegimen: Memo<Regimen>? = null

    private fun esEtf(simbolo: String, cfg: ConfigRico) = simbolo in cfg.etfsCore || simbolo in ETFS_FIJOS

    // --- estado del bot -----------------------------------------------------------------

    /** Red primero; si falla, el último estado.json válido en caché. Lanza [ErrorDatos] si no hay ninguno. */
    suspend fun cargarEstado(forzar: Boolean = false): ResultadoEstado = withContext(Dispatchers.IO) {
        val m = memoEstado
        if (!forzar && m != null && reloj() - m.en < 2 * 60 * 1000L) return@withContext m.valor
        try {
            val e = github.estado()
            val r = ResultadoEstado(e, Origen.RED, e.generadoEn)
            memoEstado = Memo(r, reloj())
            preferencias?.guardarUltimoRefresco(reloj())
            r
        } catch (err: ErrorDatos) {
            val e = github.estadoDesdeCache() ?: throw err
            ResultadoEstado(e, Origen.CACHE, e.generadoEn)
        }
    }

    private suspend fun estadoOpcional(): EstadoBot? =
        try { cargarEstado().estado } catch (e: ErrorDatos) { null }

    /** Último stops.json (red o caché); null si no hay ninguno. */
    suspend fun cargarStops(): StopsBot? = withContext(Dispatchers.IO) {
        try { github.stops() } catch (e: ErrorDatos) { github.stopsDesdeCache() }
    }

    suspend fun config(): ConfigRico = estadoOpcional()?.config ?: ConfigRico()

    // --- posiciones ---------------------------------------------------------------------

    /** Operaciones de GitHub (en el orden del archivo); sin red, las últimas conocidas. */
    private suspend fun operacionesRemotas(): List<Operacion> {
        val m = memoOperaciones
        if (m != null && reloj() - m.en < TTL_OPERACIONES_MS) return m.valor
        val ops = try { github.operaciones().first } catch (e: ErrorDatos) { return m?.valor ?: emptyList() }
        memoOperaciones = Memo(ops, reloj())
        return ops
    }

    /** GitHub + las guardadas solo en el teléfono (estas al final, en el orden en que se registraron). */
    private suspend fun operaciones(): List<Operacion> {
        sincronizarPendientes(forzar = false)
        return operacionesRemotas() + (locales?.leer().orEmpty())
    }

    /**
     * Si hay token, sube a GitHub las operaciones guardadas en el teléfono (en orden) y las quita
     * de ahí. Si una falla, se detiene y las restantes quedan pendientes. Devuelve cuántas subió.
     * Sin [forzar], como mucho un intento por minuto (se llama en cada lectura de operaciones).
     */
    suspend fun sincronizarPendientes(forzar: Boolean = true): Int = withContext(Dispatchers.IO) {
        val loc = locales ?: return@withContext 0
        candadoSync.withLock { sincronizar(loc, forzar) }
    }

    private suspend fun sincronizar(loc: OperacionesLocales, forzar: Boolean): Int {
        if (!forzar && reloj() - ultimoIntentoSync < TTL_OPERACIONES_MS) return 0
        if (loc.leer().isEmpty() || !github.tieneToken()) return 0
        ultimoIntentoSync = reloj()
        var subidas = 0
        for (op in loc.leer()) {
            try {
                github.agregarOperacion(op)
            } catch (e: ErrorDatos) {
                break
            }
            loc.quitar(op)
            subidas++
        }
        if (subidas > 0) {
            memoOperaciones = null
            memoEstado = null
        }
        return subidas
    }

    /** Posiciones desde operaciones.csv (origen "operaciones"); si está vacío, las del estado.json del bot. */
    suspend fun posiciones(): Map<String, Posicion> = withContext(Dispatchers.IO) {
        val ops = operaciones()
        if (ops.isNotEmpty()) posicionesDesdeOperaciones(ops)
        else estadoOpcional()?.posiciones?.mapValues { it.value.aPosicion() } ?: emptyMap()
    }

    /** Operaciones del registro (en el orden del archivo, luego las del teléfono). */
    suspend fun operacionesRegistradas(): List<Operacion> = withContext(Dispatchers.IO) { operaciones() }

    /** Para la pantalla de operaciones: lee GitHub sin caché y marca las que están solo en el teléfono. */
    suspend fun operacionesParaMostrar(): List<OperacionMostrada> = withContext(Dispatchers.IO) {
        sincronizarPendientes()
        memoOperaciones = null
        val remotas = try {
            operacionesRemotas()
        } catch (e: ErrorDatos) {
            emptyList()
        }
        remotas.map { OperacionMostrada(it, false) } + locales?.leer().orEmpty().map { OperacionMostrada(it, true) }
    }

    /**
     * Sin token la guarda en el teléfono. Con token sube antes las pendientes (para respetar el orden)
     * y la escribe en GitHub; si no hay conexión, la deja en el teléfono para subirla después.
     */
    suspend fun registrarOperacion(op: Operacion): GuardadoOperacion = withContext(Dispatchers.IO) {
        val loc = locales
        if (loc != null) {
            if (!github.tieneToken()) {
                loc.agregar(op)
                return@withContext GuardadoOperacion.TELEFONO
            }
            sincronizarPendientes()
            if (loc.leer().isNotEmpty()) {   // quedan pendientes sin subir: va detrás de ellas
                loc.agregar(op)
                return@withContext GuardadoOperacion.TELEFONO
            }
            try {
                github.agregarOperacion(op)
            } catch (e: ErrorDatos) {
                if (e.codigo != null) throw e   // error de GitHub (token, permisos): mostrarlo
                loc.agregar(op)                 // sin conexión
                return@withContext GuardadoOperacion.TELEFONO
            }
            memoOperaciones = null
            memoEstado = null
            return@withContext GuardadoOperacion.GITHUB
        }
        github.agregarOperacion(op)
        memoOperaciones = null
        memoEstado = null
        GuardadoOperacion.GITHUB
    }

    // --- análisis en vivo ---------------------------------------------------------------

    private suspend fun regimenVt(cfg: ConfigRico): Regimen {
        candado.withLock {
            val m = memoRegimen
            if (m != null && reloj() - m.en < TTL_REGIMEN_MS) return m.valor
            try {
                val serie = yahoo.grafico("VT", "2y").serie.recorte(2)
                val r = detectarRegimen(analizarEtf("VT", serie, cfg), cfg)
                memoRegimen = Memo(r, reloj())
                return r
            } catch (e: ErrorDatos) {
                return Regimen("NORMAL", false, "VT no disponible")   // no se cachea el fallo
            }
        }
    }

    /** Descarga y analiza; devuelve (info, tipo, resultado). */
    private suspend fun analizarBase(
        simbolo: String,
        tipo: String?,
        posiciones: Map<String, Posicion>,
        cfg: ConfigRico,
    ): Triple<InfoInstrumento, String, ResultadoActivo> {
        var g = yahoo.grafico(simbolo, if (tipo == "ETF") "2y" else "1y")
        val tipoFinal = tipo ?: g.info.tipo
            ?: throw ErrorDatos("$simbolo no es una acción ni un ETF; solo se analizan esos instrumentos.")
        if (tipo == null && tipoFinal == "ETF") g = yahoo.grafico(simbolo, "2y")
        val compras = posiciones.mapValues { Compra(it.value.precioCompra, it.value.fechaCompra) }
        val calculado = if (tipoFinal == "ETF") {
            analizarEtf(simbolo, g.serie.recorte(2), cfg)
        } else {
            analizarAccion(simbolo, g.serie.recorte(1), compras, cfg)
        }
        val activo = calculado
            ?: throw ErrorDatos("Datos históricos insuficientes para analizar $simbolo.")
        return Triple(g.info, tipoFinal, activo)
    }

    /** Analiza un símbolo con los datos de Yahoo y las reglas del bot (tipo null → se detecta con Yahoo). */
    suspend fun analizarEnVivo(simbolo: String, tipo: String? = null): AnalisisVivo =
        withContext(Dispatchers.IO) {
            val sim = simbolo.trim().uppercase()
            val estado = estadoOpcional()
            val cfg = estado?.config ?: ConfigRico()
            val posiciones = posiciones()
            val (info, tipoFinal, activo) = analizarBase(sim, tipo, posiciones, cfg)
            val regimen = regimenVt(cfg)
            val pos = posiciones[sim]
            val (monto, explicacion) = montoSugerido(activo, tipoFinal, regimen, cfg)
            AnalisisVivo(
                info = info,
                tipo = tipoFinal,
                activo = activo,
                regimen = regimen,
                criterios = evaluarCriterios(activo, tipoFinal, pos != null, cfg),
                montoSugerido = monto,
                explicacionMonto = explicacion,
                buffett = estado?.buffett?.firstOrNull { it.simbolo.equals(sim, ignoreCase = true) },
                posicion = pos,
            )
        }

    // --- portafolio ---------------------------------------------------------------------

    suspend fun portafolioEnVivo(): Portafolio = withContext(Dispatchers.IO) {
        val estado = estadoOpcional()
        val cfg = estado?.config ?: ConfigRico()
        val posiciones = posiciones()
        val usd = yahoo.usdClp(estado?.usdClp)

        class Precio(val valor: Double?, val etf: Boolean, val niveles: NivelesAtr? = null)
        val precios: List<Precio> = coroutineScope {
            posiciones.keys.map { sim ->
                async {
                    try {
                        val etfConocido = esEtf(sim, cfg)
                        val g = yahoo.grafico(sim, if (etfConocido) "5d" else "1y")
                        val p = g.info.precioActual ?: g.serie.cierres.lastOrNull { !it.isNaN() }
                        val etf = etfConocido || g.info.tipo == "ETF"
                        val niveles = if (etf) null else try {
                            val pos = posiciones.getValue(sim)
                            nivelesAtr(g.serie.recorte(1), Compra(pos.precioCompra, pos.fechaCompra), cfg)
                        } catch (e: Exception) {
                            null
                        }
                        Precio(p, etf, niveles)
                    } catch (e: ErrorDatos) {
                        Precio(null, esEtf(sim, cfg))
                    }
                }
            }.awaitAll()
        }

        val sims = posiciones.keys.toList()
        val valores = sims.mapIndexed { i, s -> precios[i].valor?.let { it * posiciones.getValue(s).unidades } }
        val total = valores.filterNotNull().sum()
        val filas = sims.mapIndexed { i, s ->
            val pos = posiciones.getValue(s)
            val v = valores[i]
            val etf = precios[i].etf
            val peso = if (v != null && total > 0) v / total * 100 else null
            FilaPortafolio(
                simbolo = s,
                esEtf = etf,
                posicion = pos,
                precioActual = precios[i].valor,
                valorUsd = v,
                valorClp = v?.let { it * usd },
                resultadoPct = precios[i].valor?.let { if (pos.precioCompra > 0) (it / pos.precioCompra - 1) * 100 else null },
                pesoPct = peso,
                superaMaxPeso = !etf && peso != null && peso > cfg.maxPesoAccion * 100,
                accionAtr = precios[i].niveles?.accionAtr,
                stopVigente = precios[i].niveles?.stopVigente,
            )
        }
        val invertido = filas.filter { it.valorUsd != null }.sumOf { it.posicion.invertidoUsd }
        Portafolio(
            filas = filas.sortedByDescending { it.valorUsd ?: 0.0 },
            totalUsd = total,
            totalClp = total * usd,
            invertidoUsd = invertido,
            resultadoPct = if (invertido > 0) (total / invertido - 1) * 100 else null,
            usdClp = usd,
        )
    }

    // --- stops --------------------------------------------------------------------------

    /** Alertas (TRAILING STOP / VENTA) de las posiciones que no son ETF; lo usa el worker. */
    suspend fun revisarStops(): List<AlertaBot> = withContext(Dispatchers.IO) {
        val cfg = config()
        val posiciones = posiciones()
        val alertas = mutableListOf<AlertaBot>()
        for (sim in posiciones.keys) {
            if (esEtf(sim, cfg)) continue
            val activo = try {
                analizarBase(sim, "ACCION", posiciones, cfg).third
            } catch (e: ErrorDatos) {
                continue
            }
            if (activo.trailingStop) {
                alertas.add(AlertaBot(sim, "TRAILING STOP",
                    "Caída ${activo.caidaDesdeCompra ?: 0.0}% desde el máximo posterior a la compra"))
            } else if (activo.alertaVenta != null) {
                alertas.add(AlertaBot(sim, "VENTA", activo.alertaVenta.etiqueta))
            }
        }
        alertas
    }

    /** Busca instrumentos por texto (delegado a Yahoo). */
    suspend fun buscar(texto: String): List<Candidato> = yahoo.buscar(texto)
}
