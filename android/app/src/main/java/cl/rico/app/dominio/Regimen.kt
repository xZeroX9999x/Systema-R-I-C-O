package cl.rico.app.dominio

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Régimen de mercado (espejo de "regimen" en estado.json). */
@Serializable
data class Regimen(
    val estado: String = "NORMAL",
    @SerialName("pausar_acciones") val pausarAcciones: Boolean = false,
    val mensaje: String = "",
)

/** Activa MODO CAUTELA solo con 2+ señales de euforia en VT. */
fun detectarRegimen(vt: ResultadoActivo?, cfg: ConfigRico): Regimen {
    if (vt == null) return Regimen("NORMAL", false, "VT no disponible")

    var senales = 0
    val razones = mutableListOf<String>()

    if (vt.rsiSemanal >= cfg.mercadoAlertaVtRsiSemanal) {
        senales++
        razones.add("VT RSI semanal ${pyStr(vt.rsiSemanal)}")
    }
    if (vt.volatilidad >= cfg.mercadoAlertaVolatilidad) {
        senales++
        razones.add("Volatilidad ${pyStr(vt.volatilidad)}%")
    }
    if (vt.distanciaMa200 >= cfg.mercadoAlertaDistMa200Pct) {
        senales++
        razones.add("VT ${pyStr(vt.distanciaMa200)}% sobre MA200")
    }

    if (senales >= 2) {
        return Regimen(
            "CAUTELA",
            true,
            "Mercado sobrecalentado ($senales/3 señales): ${razones.joinToString(" | ")}. " +
                "DCA de ETFs continúa. Compras tácticas de acciones en pausa.",
        )
    }
    return Regimen("NORMAL", false, "")
}
