package cl.rico.app.datos

import cl.rico.app.dominio.ConfigRico
import cl.rico.app.dominio.Posicion
import cl.rico.app.dominio.Regimen
import cl.rico.app.dominio.ResultadoActivo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.time.LocalDate

/** Modelos fieles a datos/ESQUEMA.md. Todos los campos tienen valor por defecto. */

@Serializable
data class PosicionBot(
    @SerialName("precio_compra") val precioCompra: Double = 0.0,
    @SerialName("fecha_compra") val fechaCompra: String? = null,
    val unidades: Double = 0.0,
    @SerialName("invertido_usd") val invertidoUsd: Double = 0.0,
    val origen: String = "",
) {
    fun aPosicion(): Posicion = Posicion(
        precioCompra, fechaCompra?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() },
        unidades, invertidoUsd, origen,
    )
}

@Serializable
data class AlertaBot(
    val simbolo: String = "",
    val tipo: String = "",
    val detalle: String = "",
)

@Serializable
data class ResultadoBuffett(
    val simbolo: String = "",
    @SerialName("precio_actual") val precioActual: Double? = null,
    @SerialName("valor_intrinseco") val valorIntrinseco: Double? = null,
    @SerialName("margen_seguridad") val margenSeguridad: Double? = null,
    @SerialName("score_buffett") val scoreBuffett: Double? = null,
    @SerialName("margen_bruto") val margenBruto: Double? = null,
    @SerialName("margen_operativo") val margenOperativo: Double? = null,
    val roe: Double? = null,
    @SerialName("anos_deuda") val anosDeuda: Double? = null,
    val senal: String = "",
    val razon: String = "",
    @SerialName("precio_sobre_valor") val precioSobreValor: Double? = null,
    @SerialName("fcf_normalizado") val fcfNormalizado: Double? = null,
)

@Serializable
data class DecisionActivo(
    val simbolo: String? = null,
    val monto: Double = 0.0,
    val razon: String = "",
)

@Serializable
data class ReservaBot(
    @SerialName("saldo_previo") val saldoPrevio: Double = 0.0,
    @SerialName("aporte_mes") val aporteMes: Double = 0.0,
    val desplegado: Double = 0.0,
    @SerialName("saldo_nuevo") val saldoNuevo: Double = 0.0,
    @SerialName("umbral_pct") val umbralPct: Double = 0.0,
    @SerialName("caida_vt_pct") val caidaVtPct: Double = 0.0,
)

@Serializable
data class ExcluidaConcentracion(
    val simbolo: String = "",
    @SerialName("peso_actual_pct") val pesoActualPct: Double = 0.0,
    @SerialName("peso_post_pct") val pesoPostPct: Double = 0.0,
    @SerialName("tope_pct") val topePct: Double = 0.0,
)

@Serializable
data class DecisionBot(
    val etf: DecisionActivo? = null,
    val acciones: List<DecisionActivo> = emptyList(),
    @SerialName("reserva_cash") val reservaCash: Double = 0.0,
    @SerialName("total_asignado") val totalAsignado: Double = 0.0,
    val mensaje: String = "",
    @SerialName("compra_mes_registrada") val compraMesRegistrada: String? = null,
    @SerialName("sugerencia_sin_presupuesto") val sugerenciaSinPresupuesto: JsonElement? = null,
    @SerialName("despliegue_reserva") val despliegueReserva: DecisionActivo? = null,
    val reserva: ReservaBot? = null,
    @SerialName("excluidas_concentracion") val excluidasConcentracion: List<ExcluidaConcentracion> = emptyList(),
)

@Serializable
data class EstadoBot(
    @SerialName("version_esquema") val versionEsquema: Int = 1,
    @SerialName("generado_en") val generadoEn: String = "",
    @SerialName("usd_clp") val usdClp: Double? = null,
    val config: ConfigRico = ConfigRico(),
    val regimen: Regimen = Regimen(),
    val decision: DecisionBot = DecisionBot(),
    val activos: List<ResultadoActivo> = emptyList(),
    val buffett: List<ResultadoBuffett> = emptyList(),
    val backtest: JsonElement? = null,
    @SerialName("comparacion_vt") val comparacionVt: JsonElement? = null,
    val posiciones: Map<String, PosicionBot> = emptyMap(),
    val alertas: List<AlertaBot> = emptyList(),
)

@Serializable
data class PosicionRevisada(
    val simbolo: String = "",
    val precio: Double = 0.0,
    @SerialName("caida_desde_compra") val caidaDesdeCompra: Double? = null,
    val senal: String = "",
)

@Serializable
data class StopsBot(
    @SerialName("version_esquema") val versionEsquema: Int = 1,
    @SerialName("generado_en") val generadoEn: String = "",
    @SerialName("posiciones_revisadas") val posicionesRevisadas: List<PosicionRevisada> = emptyList(),
    val alertas: List<AlertaBot> = emptyList(),
)
