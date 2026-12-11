package cl.rico.app.ui.buscador

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cl.rico.app.Contenedor
import cl.rico.app.datos.Candidato
import cl.rico.app.ui.Chip
import cl.rico.app.ui.ErrorReintentar
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.mensajeDe
import cl.rico.app.ui.vmRico
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

sealed interface EstadoBusqueda {
    data object Inactivo : EstadoBusqueda
    data object Buscando : EstadoBusqueda
    data class Lista(val items: List<Candidato>) : EstadoBusqueda
    data class Error(val mensaje: String) : EstadoBusqueda
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class BuscadorVm(private val c: Contenedor) : ViewModel() {
    val consulta = MutableStateFlow("")
    private val reintento = MutableStateFlow(0)

    val resultado: StateFlow<EstadoBusqueda> =
        combine(consulta.debounce(400), reintento) { q, _ -> q.trim() }
            .flatMapLatest { q ->
                flow {
                    if (q.isEmpty()) {
                        emit(EstadoBusqueda.Inactivo)
                    } else {
                        emit(EstadoBusqueda.Buscando)
                        try {
                            emit(EstadoBusqueda.Lista(c.repositorio.buscar(q)))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emit(EstadoBusqueda.Error(mensajeDe(e)))
                        }
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EstadoBusqueda.Inactivo)

    fun cambiar(texto: String) { consulta.value = texto }
    fun reintentar() { reintento.value += 1 }
}

@Composable
fun BuscadorPantalla(onActivo: (String, String?) -> Unit) {
    val vm = vmRico { BuscadorVm(it) }
    val texto by vm.consulta.collectAsStateWithLifecycle()
    val estado by vm.resultado.collectAsStateWithLifecycle()

    PantallaBase("Buscar") { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            OutlinedTextField(
                value = texto,
                onValueChange = vm::cambiar,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text("Ticker o nombre (ej. NVDA, Apple)") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (texto.isNotEmpty()) {
                        IconButton(onClick = { vm.cambiar("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Borrar búsqueda")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
            )
            Box(Modifier.fillMaxSize().padding(top = 8.dp)) {
                when (val e = estado) {
                    is EstadoBusqueda.Inactivo -> Text(
                        "Escribe para buscar acciones y ETFs en Yahoo Finance.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is EstadoBusqueda.Buscando -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    is EstadoBusqueda.Error -> ErrorReintentar(e.mensaje) { vm.reintentar() }
                    is EstadoBusqueda.Lista -> if (e.items.isEmpty()) {
                        Text("Sin resultados para \"$texto\".", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(e.items, key = { it.simbolo + it.bolsa }) { cand ->
                                Tarjeta(onClick = { onActivo(cand.simbolo, cand.tipo) }) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(cand.simbolo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Chip(cand.tipo, MaterialTheme.colorScheme.primary)
                                    }
                                    Text(cand.nombre, style = MaterialTheme.typography.bodyMedium)
                                    if (cand.bolsa.isNotBlank()) {
                                        Text(cand.bolsa, style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
