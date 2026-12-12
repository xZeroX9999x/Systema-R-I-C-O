package cl.rico.app.ui.portafolio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cl.rico.app.Contenedor
import cl.rico.app.datos.ErrorDatos
import cl.rico.app.datos.FilaPortafolio
import cl.rico.app.datos.Portafolio
import cl.rico.app.ui.Aviso
import cl.rico.app.ui.Chip
import cl.rico.app.ui.Fila
import cl.rico.app.ui.colorAccionAtr
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.PantallaCarga
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.VmCarga
import cl.rico.app.ui.colorSigno
import cl.rico.app.ui.formatoClp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.formatoPct
import cl.rico.app.ui.formatoUsd
import cl.rico.app.ui.tema.RicoAmarillo
import cl.rico.app.ui.vmRico

data class PortafolioDatos(val portafolio: Portafolio, val desdeOperaciones: Boolean)

class PortafolioVm(private val c: Contenedor) : VmCarga<PortafolioDatos>() {
    override suspend fun obtener(forzar: Boolean): PortafolioDatos {
        if (forzar) {
            try { c.repositorio.cargarEstado(true) } catch (e: ErrorDatos) { /* se usa lo que haya */ }
        }
        val p = c.repositorio.portafolioEnVivo()
        val reales = c.repositorio.operacionesRegistradas().isNotEmpty()
        return PortafolioDatos(p, reales)
    }
}

@Composable
fun PortafolioPantalla(onActivo: (String, String?) -> Unit, onNuevaOperacion: () -> Unit) {
    val vm = vmRico { PortafolioVm(it) }
    PantallaBase("Portafolio") { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PantallaCarga(vm, recargarAlReanudar = true) { d -> Contenido(d, onActivo, onNuevaOperacion) }
        }
    }
}

@Composable
private fun Contenido(d: PortafolioDatos, onActivo: (String, String?) -> Unit, onNuevaOperacion: () -> Unit) {
    val p = d.portafolio
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            val resultadoUsd = p.totalUsd - p.invertidoUsd
            Tarjeta(titulo = "Resumen") {
                Fila("Total invertido", "${formatoClp(p.invertidoUsd * p.usdClp)} · ${formatoUsd(p.invertidoUsd)}")
                Fila("Valor actual", "${formatoClp(p.totalClp)} · ${formatoUsd(p.totalUsd)}")
                Fila(
                    "Resultado",
                    "${formatoPct(p.resultadoPct, 2)} · ${formatoClp(resultadoUsd * p.usdClp)}",
                    colorSigno(p.resultadoPct),
                )
                Fila("Dólar usado", formatoNumero(p.usdClp, 2) + " CLP")
            }
        }
        item {
            if (d.desdeOperaciones) {
                Text("Posiciones calculadas desde tus operaciones registradas.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Aviso("Estas posiciones vienen de las recomendaciones del bot, no de operaciones reales. Registra tus compras para ver tu portafolio verdadero.")
                    Button(onClick = onNuevaOperacion, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Registrar operaciones")
                    }
                }
            }
        }
        if (p.filas.isEmpty()) {
            item { Text("No hay posiciones abiertas.", style = MaterialTheme.typography.bodyLarge) }
        }
        items(p.filas, key = { it.simbolo }) { f -> FilaPos(f, onActivo) }
    }
}

@Composable
private fun FilaPos(f: FilaPortafolio, onActivo: (String, String?) -> Unit) {
    Tarjeta(onClick = { onActivo(f.simbolo, if (f.esEtf) "ETF" else null) }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(f.simbolo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(formatoPct(f.resultadoPct, 2), color = colorSigno(f.resultadoPct), fontWeight = FontWeight.Bold)
        }
        Text("${formatoNumero(f.posicion.unidades, 4)} unidades · costo medio ${formatoUsd(f.posicion.precioCompra)}",
            style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Precio actual ${formatoUsd(f.precioActual)}", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (f.superaMaxPeso) {
                    Icon(Icons.Filled.Warning, contentDescription = "Supera el tope de concentración", tint = RicoAmarillo)
                }
                Text(" Peso ${formatoPct(f.pesoPct, 1, false)}", style = MaterialTheme.typography.bodyMedium,
                    color = if (f.superaMaxPeso) RicoAmarillo else MaterialTheme.colorScheme.onSurface)
            }
        }
        Text("Valor ${formatoClp(f.valorClp)} · ${formatoUsd(f.valorUsd)}", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!f.esEtf && f.accionAtr != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Chip(f.accionAtr, colorAccionAtr(f.accionAtr))
                Text("Stop vigente ${formatoUsd(f.stopVigente)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
