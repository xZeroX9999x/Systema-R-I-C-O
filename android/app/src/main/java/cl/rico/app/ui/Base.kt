@file:OptIn(ExperimentalMaterial3Api::class)

package cl.rico.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cl.rico.app.Contenedor
import cl.rico.app.RicoApp
import cl.rico.app.datos.ErrorDatos
import cl.rico.app.ui.tema.RicoAmarillo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Cargando : UiState<Nothing>
    data class Listo<T>(val datos: T) : UiState<T>
    data class Error(val mensaje: String) : UiState<Nothing>
}

fun mensajeDe(e: Throwable): String =
    if (e is ErrorDatos) (e.message ?: "Error de datos.") else "Error inesperado: ${e.message ?: e.javaClass.simpleName}"

/** ViewModel base: carga suspend en viewModelScope y expone UiState; nada bloquea el hilo principal. */
abstract class VmCarga<T> : ViewModel() {
    private val _estado = MutableStateFlow<UiState<T>>(UiState.Cargando)
    val estado: StateFlow<UiState<T>> = _estado.asStateFlow()
    private val _refrescando = MutableStateFlow(false)
    val refrescando: StateFlow<Boolean> = _refrescando.asStateFlow()
    private var trabajo: Job? = null
    private var iniciado = false

    protected abstract suspend fun obtener(forzar: Boolean): T

    fun cargar(forzar: Boolean = false, silencioso: Boolean = false) {
        trabajo?.cancel()
        trabajo = viewModelScope.launch {
            val previo = _estado.value
            if (!silencioso) {
                if (previo is UiState.Listo) _refrescando.value = true else _estado.value = UiState.Cargando
            }
            try {
                _estado.value = UiState.Listo(obtener(forzar))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!(silencioso && previo is UiState.Listo)) _estado.value = UiState.Error(mensajeDe(e))
            } finally {
                _refrescando.value = false
            }
        }
    }

    fun alReanudar(recargar: Boolean) {
        if (!iniciado) {
            iniciado = true
            cargar()
        } else if (recargar) {
            cargar(silencioso = true)
        }
    }

    protected fun actualizarLocal(nuevo: T) {
        _estado.value = UiState.Listo(nuevo)
    }
}

/** Obtiene un ViewModel con el contenedor de la Application. */
@Composable
inline fun <reified VM : ViewModel> vmRico(crossinline crear: (Contenedor) -> VM): VM =
    viewModel(
        factory = viewModelFactory {
            initializer { crear((this[APPLICATION_KEY] as RicoApp).contenedor) }
        },
    )

/** Muestra Cargando / Error con Reintentar / contenido (con pull-to-refresh opcional). */
@Composable
fun <T> PantallaCarga(
    vm: VmCarga<T>,
    recargarAlReanudar: Boolean = false,
    conRefresco: Boolean = true,
    contenido: @Composable (T) -> Unit,
) {
    LifecycleResumeEffect(vm) {
        vm.alReanudar(recargarAlReanudar)
        onPauseOrDispose { }
    }
    val estado by vm.estado.collectAsStateWithLifecycle()
    val refrescando by vm.refrescando.collectAsStateWithLifecycle()
    when (val e = estado) {
        is UiState.Cargando -> Box(
            Modifier.fillMaxSize().semantics { contentDescription = "Cargando" },
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }

        is UiState.Error -> ErrorReintentar(e.mensaje) { vm.cargar(forzar = true) }

        is UiState.Listo -> if (conRefresco) {
            PullToRefreshBox(
                isRefreshing = refrescando,
                onRefresh = { vm.cargar(forzar = true) },
                modifier = Modifier.fillMaxSize(),
            ) { contenido(e.datos) }
        } else {
            contenido(e.datos)
        }
    }
}

@Composable
fun ErrorReintentar(mensaje: String, onReintentar: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = "Error", tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(8.dp))
        Text(mensaje, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onReintentar, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reintentar") }
    }
}

@Composable
fun PantallaBase(
    titulo: String,
    onAtras: (() -> Unit)? = null,
    fab: @Composable () -> Unit = {},
    snackbar: SnackbarHostState? = null,
    acciones: @Composable RowScope.() -> Unit = {},
    contenido: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(titulo) },
                navigationIcon = {
                    if (onAtras != null) {
                        IconButton(onClick = onAtras) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                        }
                    }
                },
                actions = acciones,
            )
        },
        floatingActionButton = fab,
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        content = contenido,
    )
}

@Composable
fun Tarjeta(
    modifier: Modifier = Modifier,
    titulo: String? = null,
    colorFondo: Color? = null,
    onClick: (() -> Unit)? = null,
    contenido: @Composable ColumnScope.() -> Unit,
) {
    val colores = CardDefaults.cardColors(containerColor = colorFondo ?: MaterialTheme.colorScheme.surface)
    val cuerpo: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (titulo != null) {
                Text(titulo, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            contenido()
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), colors = colores, content = cuerpo)
    } else {
        Card(modifier = modifier.fillMaxWidth(), colors = colores, content = cuerpo)
    }
}

@Composable
fun Fila(etiqueta: String, valor: String, colorValor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(etiqueta, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        Text(valor, Modifier.weight(1f, fill = false).padding(start = 8.dp), color = colorValor,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Chip(texto: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
        Text(texto, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
fun Aviso(texto: String, color: Color = RicoAmarillo) {
    Card(colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.15f)), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = "Aviso", tint = color)
            Text(texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
