package cl.rico.app.dominio

import java.time.LocalDate

/** Serie diaria ordenada ascendente por fecha (cierres ajustados y volúmenes). */
class SerieDiaria(
    val fechas: List<LocalDate>,
    val cierres: DoubleArray,
    val volumenes: DoubleArray,
    val maximos: DoubleArray? = null,
    val minimos: DoubleArray? = null,
) {
    init {
        require(fechas.size == cierres.size && cierres.size == volumenes.size) {
            "fechas, cierres y volúmenes deben tener el mismo largo"
        }
    }

    val tamano: Int get() = cierres.size

    /**
     * Replica period="1y"/"2y" de yfinance: conserva desde (última fecha - años) en adelante.
     */
    fun recorte(anos: Int): SerieDiaria {
        if (fechas.isEmpty()) return this
        val limite = fechas.last().minusYears(anos.toLong())
        val indices = fechas.indices.filter { !fechas[it].isBefore(limite) }
        return SerieDiaria(
            indices.map { fechas[it] },
            DoubleArray(indices.size) { cierres[indices[it]] },
            DoubleArray(indices.size) { volumenes[indices[it]] },
            maximos?.let { m -> DoubleArray(indices.size) { m[indices[it]] } },
            minimos?.let { m -> DoubleArray(indices.size) { m[indices[it]] } },
        )
    }
}
