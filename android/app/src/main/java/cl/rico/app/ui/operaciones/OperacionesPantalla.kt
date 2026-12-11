package cl.rico.app.ui.operaciones

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cl.rico.app.Contenedor
import cl.rico.app.datos.OperacionMostrada
import cl.rico.app.dominio.TipoOperacion
import cl.rico.app.ui.Chip
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.PantallaCarga
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.VmCarga
import cl.rico.app.ui.formatoClp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.tema.RicoRojo
import cl.rico.app.ui.tema.RicoVerde
import cl.rico.app.ui.vmRico

class OperacionesVm(private val c: Contenedor) : VmCarga<List<OperacionMostrada>>() {
    /** GitHub + las guardadas en el teléfono; más recientes primero. */
    override suspend fun obtener(forzar: Boolean): List<OperacionMostrada> =
        c.repositorio.operacionesParaMostrar().reversed().sortedByDescending { it.operacion.fecha }
}

@Composable
fun OperacionesPantalla(onNueva: () -> Unit) {
    val vm = vmRico { OperacionesVm(it) }
    PantallaBase(
        "Operaciones",
        fab = {
            ExtendedFloatingActionButton(
                onClick = onNueva,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Nueva operación") },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PantallaCarga(vm, recargarAlReanudar = true) { ops ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ops.isEmpty()) {
                        item {
                            Text("Aún no hay operaciones registradas. Usa \"Nueva operación\" para añadir la primera.",
                                style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    itemsIndexed(ops) { _, mostrada ->
                        val op = mostrada.operacion
                        Tarjeta {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(op.ticker, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Chip(op.tipo.name, if (op.tipo == TipoOperacion.COMPRA) RicoVerde else RicoRojo)
                            }
                            if (mostrada.soloTelefono) {
                                Text("Guardada en este teléfono", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${op.fecha} · ${formatoClp(op.montoClp)}", style = MaterialTheme.typography.bodyMedium)
                            Text("Precio ${formatoNumero(op.precio, 2)} · USD/CLP ${formatoNumero(op.usdClp, 2)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (op.nota.isNotBlank()) Text(op.nota, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
