package cl.rico.app.dominio

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Instancia de Json tolerante usada para leer estado.json y paridad.json. */
val jsonRico: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
}

/** Fase de venta por RSI (espejo de ACCION_VENTA_FASES en modules/config.py). */
@Serializable
data class FaseVenta(
    val fase: String,
    val rsi: Int,
    @SerialName("vender_pct") val venderPct: Int,
    val etiqueta: String,
)

/**
 * Espejo de la sección "config" de estado.json (y de modules/config.py).
 * Los tipos Int/Double replican los tipos de Python para que los textos (str de números) coincidan.
 */
@Serializable
data class ConfigRico(
    @SerialName("presupuesto_mensual") val presupuestoMensual: Int = 50000,
    @SerialName("aporte_etf_mensual") val aporteEtfMensual: Int = 30000,
    @SerialName("aporte_acciones_mensual") val aporteAccionesMensual: Int = 17500,
    @SerialName("aporte_cash_mensual") val aporteCashMensual: Int = 2500,
    @SerialName("asignacion_acciones") val asignacionAcciones: List<Int> = listOf(12500, 10000),
    @SerialName("monto_minimo_accion") val montoMinimoAccion: Int = 5000,
    @SerialName("etfs_core") val etfsCore: List<String> = listOf("VT", "BND"),
    @SerialName("acciones_tacticas") val accionesTacticas: List<String> =
        listOf("NVDA", "IBIT", "CGW", "TTWO", "BBAI"),
    @SerialName("vigilancia_buffett") val vigilanciaBuffett: List<String> =
        listOf("AAPL", "MSFT", "GOOGL", "AMZN", "KO", "BRK-B", "COST", "V"),
    @SerialName("etf_momentum_corto_meses") val etfMomentumCortoMeses: Int = 6,
    @SerialName("etf_momentum_largo_meses") val etfMomentumLargoMeses: Int = 12,
    @SerialName("etf_pausa_rsi_mensual") val etfPausaRsiMensual: Int = 80,
    @SerialName("etf_pausa_dist_ma200_pct") val etfPausaDistMa200Pct: Int = 25,
    @SerialName("accion_rsi_max_compra") val accionRsiMaxCompra: Int = 60,
    @SerialName("accion_momentum_min_3m") val accionMomentumMin3m: Int = -10,
    @SerialName("accion_volumen_min_ratio") val accionVolumenMinRatio: Double = 0.6,
    @SerialName("accion_surge_pct_semanal") val accionSurgePctSemanal: Double = 15.0,
    @SerialName("accion_surge_rsi_min") val accionSurgeRsiMin: Int = 70,
    @SerialName("accion_trailing_stop_pct") val accionTrailingStopPct: Double = 15.0,
    @SerialName("accion_venta_fases") val accionVentaFases: List<FaseVenta> = listOf(
        FaseVenta("FASE_1", 72, 25, "Reducir 25% — RSI caliente"),
        FaseVenta("FASE_2", 78, 35, "Reducir 35% — RSI sobrecalentado"),
        FaseVenta("FASE_3", 85, 50, "Reducir 50% — RSI extremo"),
    ),
    @SerialName("mercado_alerta_vt_rsi_semanal") val mercadoAlertaVtRsiSemanal: Int = 78,
    @SerialName("mercado_alerta_volatilidad") val mercadoAlertaVolatilidad: Int = 35,
    @SerialName("mercado_alerta_dist_ma200_pct") val mercadoAlertaDistMa200Pct: Int = 20,
    @SerialName("max_peso_accion") val maxPesoAccion: Double = 0.10,
    @SerialName("reserva_caida_vt_pct") val reservaCaidaVtPct: Double = 15.0,
    @SerialName("risk_target") val riskTarget: Double = 0.02,
    @SerialName("atr_periodo_stop") val atrPeriodoStop: Int = 14,
    @SerialName("atr_periodo_trailing") val atrPeriodoTrailing: Int = 22,
    @SerialName("atr_mult_stop_inicial") val atrMultStopInicial: Double = 2.0,
    @SerialName("atr_mult_trailing") val atrMultTrailing: Double = 3.0,
    @SerialName("objetivo_r_parcial") val objetivoRParcial: Double = 2.0,
    @SerialName("venta_parcial_pct") val ventaParcialPct: Int = 33,
) {
    /** Busca una fase por clave ("FASE_1"...). */
    fun fase(clave: String): FaseVenta =
        accionVentaFases.first { it.fase == clave }
}
