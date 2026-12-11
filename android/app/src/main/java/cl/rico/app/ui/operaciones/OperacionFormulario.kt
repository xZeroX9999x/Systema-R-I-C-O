@file:OptIn(ExperimentalMaterial3Api::class)

package cl.rico.app.ui.operaciones

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cl.rico.app.Contenedor
import cl.rico.app.datos.ErrorDatos
import cl.rico.app.datos.InfoInstrumento
import cl.rico.app.dominio.Operacion
import cl.rico.app.dominio.TipoOperacion
import cl.rico.app.ui.Fila
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.formatoClp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.formatoPrecio
import cl.rico.app.ui.mensajeDe
import cl.rico.app.ui.vmRico
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

data class FormOp(
    val tipo: TipoOperacion = TipoOperacion.COMPRA,
    val ticker: String = "",
    val info: InfoInstrumento? = null,
    val verificando: Boolean = false,
    val errorTicker: String? = null,
    val monto: String = "",
    val precio: String = "",
    val precioManual: Boolean = false,
    val usdClp: String = "",
    val usdManual: Boolean = false,
    val fecha: LocalDate = LocalDate.now(),
    val nota: String = "",
    val unidadesActuales: Double? = null,
    val errorCampos: String? = null,
    val confirmando: Boolean = false,
    val faltaToken: Boolean = false,
    val enviando: Boolean = false,
    val errorEnvio: String? = null,
    val exito: Boolean = false,
)

private fun textoNumero(v: Double, decimales: Int): String =
    BigDecimal(v).setScale(decimales, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

private fun aDouble(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

class OperacionVm(private val c: Contenedor, tickerInicial: String, tipoInicial: String) : ViewModel() {
    private val _f = MutableStateFlow(
        FormOp(
            tipo = if (tipoInicial.equals("VENTA", true)) TipoOperacion.VENTA else TipoOperacion.COMPRA,
            ticker = tickerInicial.uppercase(),
        ),
    )
    val f: StateFlow<FormOp> = _f.asStateFlow()

    init {
        viewModelScope.launch {
            val respaldo = try { c.repositorio.cargarEstado().estado.usdClp } catch (e: ErrorDatos) { null }
            val usd = c.yahoo.usdClp(respaldo)
            _f.update { if (it.usdManual || it.usdClp.isNotBlank()) it else it.copy(usdClp = textoNumero(usd, 2)) }
        }
        if (tickerInicial.isNotBlank()) verificar()
    }

    fun cambiarTipo(t: TipoOperacion) = _f.update { it.copy(tipo = t, errorCampos = null) }
    fun cambiarTicker(s: String) = _f.update {
        it.copy(ticker = s.uppercase().filter { ch -> !ch.isWhitespace() }, info = null, errorTicker = null,
            unidadesActuales = null, errorCampos = null)
    }
    fun cambiarMonto(s: String) = _f.update { it.copy(monto = s.filter(Char::isDigit), errorCampos = null) }
    fun cambiarPrecio(s: String) = _f.update {
        it.copy(precio = s.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }, precioManual = true, errorCampos = null)
    }
    fun cambiarUsd(s: String) = _f.update {
        it.copy(usdClp = s.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }, usdManual = true, errorCampos = null)
    }
    fun cambiarFecha(d: LocalDate) = _f.update { it.copy(fecha = d, errorCampos = null) }
    fun cambiarNota(s: String) = _f.update { it.copy(nota = s) }
    fun cerrarConfirmacion() = _f.update { it.copy(confirmando = false) }
    fun cerrarFaltaToken() = _f.update { it.copy(faltaToken = false) }
    fun cerrarErrorEnvio() = _f.update { it.copy(errorEnvio = null) }

    /** Valida el ticker con Yahoo y prellena el precio actual. */
    fun verificar() {
        val sim = _f.value.ticker.trim()
        if (sim.isEmpty()) {
            _f.update { it.copy(errorTicker = "Escribe un ticker.") }
            return
        }
        viewModelScope.launch {
            _f.update { it.copy(verificando = true, errorTicker = null) }
            try {
                val g = c.yahoo.grafico(sim, "5d")
                if (g.info.tipo == null) {
                    _f.update { it.copy(verificando = false, errorTicker = "$sim no es una acción ni un ETF.") }
                    return@launch
                }
                val precio = g.info.precioActual ?: g.serie.cierres.lastOrNull { !it.isNaN() }
                val unidades = try { c.repositorio.posiciones()[sim]?.unidades } catch (e: ErrorDatos) { null }
                _f.update {
                    if (it.ticker.trim() != sim) it.copy(verificando = false)
                    else it.copy(
                        verificando = false, info = g.info,
                        precio = if (!it.precioManual || it.precio.isBlank()) precio?.let { p -> textoNumero(p, 4) } ?: it.precio else it.precio,
                        unidadesActuales = unidades,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _f.update { it.copy(verificando = false, errorTicker = mensajeDe(e)) }
            }
        }
    }

    /** VENTA: calcula el monto CLP con las unidades actuales al precio y dólar del formulario. */
    fun venderTodo() {
        val s = _f.value
        val unidades = s.unidadesActuales
        val precio = aDouble(s.precio)
        val usd = aDouble(s.usdClp)
        when {
            s.info == null -> _f.update { it.copy(errorCampos = "Primero verifica el ticker.") }
            unidades == null || unidades <= 0 -> _f.update { it.copy(errorCampos = "No tienes una posición abierta en ${s.ticker}.") }
            precio == null || precio <= 0 || usd == null || usd <= 0 ->
                _f.update { it.copy(errorCampos = "Indica un precio y un USD/CLP válidos.") }
            else -> _f.update { it.copy(monto = Math.round(unidades * precio * usd).toString(), errorCampos = null) }
        }
    }

    private fun error(msg: String) = _f.update { it.copy(errorCampos = msg) }

    /** Valida los campos y abre la confirmación (o el aviso de token faltante). */
    fun preparar() {
        val s = _f.value
        val monto = aDouble(s.monto)
        val precio = aDouble(s.precio)
        val usd = aDouble(s.usdClp)
        when {
            s.info == null -> return error("Verifica el ticker antes de continuar.")
            monto == null || monto <= 0 -> return error("Indica un monto en CLP mayor que cero.")
            precio == null || precio <= 0 -> return error("Indica un precio válido.")
            usd == null || usd <= 0 -> return error("Indica un USD/CLP válido.")
            s.fecha.isAfter(LocalDate.now()) -> return error("La fecha no puede ser futura.")
        }
        if (s.tipo == TipoOperacion.VENTA) {
            val unidades = s.unidadesActuales
            val vendidas = monto!! / usd!! / precio!!
            if (unidades != null && vendidas > unidades * 1.001) {
                return error("Vendes más unidades (${formatoNumero(vendidas, 4)}) de las que tienes (${formatoNumero(unidades, 4)}).")
            }
        }
        viewModelScope.launch {
            val hayToken = !c.gestorToken.leer().isNullOrBlank()
            _f.update { if (hayToken) it.copy(confirmando = true, errorCampos = null) else it.copy(faltaToken = true) }
        }
    }

    fun enviar() {
        val s = _f.value
        val op = Operacion(
            fecha = s.fecha,
            ticker = s.info?.simbolo ?: s.ticker,
            tipo = s.tipo,
            montoClp = aDouble(s.monto) ?: return,
            precio = aDouble(s.precio) ?: return,
            usdClp = aDouble(s.usdClp) ?: return,
            nota = s.nota.trim(),
        )
        viewModelScope.launch {
            _f.update { it.copy(enviando = true, errorEnvio = null) }
            try {
                c.repositorio.registrarOperacion(op)
                _f.update { it.copy(enviando = false, confirmando = false, exito = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ErrorDatos) {
                _f.update { it.copy(enviando = false, confirmando = false, errorEnvio = e.message ?: "Error al guardar la operación.") }
            } catch (e: Exception) {
                _f.update { it.copy(enviando = false, confirmando = false, errorEnvio = mensajeDe(e)) }
            }
        }
    }
}

@Composable
fun OperacionFormulario(
    tickerInicial: String,
    tipoInicial: String,
    onAtras: () -> Unit,
    onIrAjustes: () -> Unit,
) {
    val vm = vmRico { OperacionVm(it, tickerInicial, tipoInicial) }
    val s by vm.f.collectAsStateWithLifecycle()
    var mostrarFecha by remember { mutableStateOf(false) }

    PantallaBase("Nueva operación", onAtras = onAtras) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val tipos = listOf(TipoOperacion.COMPRA to "Compra", TipoOperacion.VENTA to "Venta")
                tipos.forEachIndexed { i, (t, etiqueta) ->
                    SegmentedButton(
                        selected = s.tipo == t,
                        onClick = { vm.cambiarTipo(t) },
                        shape = SegmentedButtonDefaults.itemShape(i, tipos.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(etiqueta) }
                }
            }

            OutlinedTextField(
                value = s.ticker,
                onValueChange = vm::cambiarTicker,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ticker") },
                singleLine = true,
                isError = s.errorTicker != null,
                supportingText = {
                    val t = s.errorTicker ?: s.info?.let { "${it.nombre} (${it.tipo}) · ${formatoPrecio(it.precioActual, it.moneda)}" }
                    if (t != null) Text(t)
                },
                trailingIcon = {
                    if (s.verificando) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = vm::verificar) {
                            if (s.info != null) Icon(Icons.Filled.Check, contentDescription = "Ticker verificado")
                            else Icon(Icons.Filled.Search, contentDescription = "Verificar ticker en Yahoo")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.verificar() }),
            )

            OutlinedTextField(
                value = s.monto,
                onValueChange = vm::cambiarMonto,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Monto en CLP") },
                prefix = { Text("\$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (s.tipo == TipoOperacion.VENTA) {
                OutlinedButton(onClick = vm::venderTodo, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Vender todo")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = s.precio,
                    onValueChange = vm::cambiarPrecio,
                    modifier = Modifier.weight(1f),
                    label = { Text("Precio por unidad") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    value = s.usdClp,
                    onValueChange = vm::cambiarUsd,
                    modifier = Modifier.weight(1f),
                    label = { Text("USD/CLP") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }

            OutlinedButton(
                onClick = { mostrarFecha = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.CalendarMonth, contentDescription = null)
                Text("  Fecha: ${s.fecha}")
            }

            OutlinedTextField(
                value = s.nota,
                onValueChange = vm::cambiarNota,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nota (opcional)") },
            )

            if (s.errorCampos != null) {
                Text(s.errorCampos!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            Button(
                onClick = vm::preparar,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !s.enviando,
            ) { Text("Revisar y confirmar") }
        }
    }

    if (mostrarFecha) {
        val estadoFecha = rememberDatePickerState(
            initialSelectedDateMillis = s.fecha.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { mostrarFecha = false },
            confirmButton = {
                TextButton(onClick = {
                    estadoFecha.selectedDateMillis?.let {
                        vm.cambiarFecha(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    mostrarFecha = false
                }) { Text("Aceptar") }
            },
            dismissButton = { TextButton(onClick = { mostrarFecha = false }) { Text("Cancelar") } },
        ) { DatePicker(state = estadoFecha) }
    }

    if (s.confirmando) {
        val monto = aDouble(s.monto) ?: 0.0
        val precio = aDouble(s.precio) ?: 0.0
        val usd = aDouble(s.usdClp) ?: 1.0
        AlertDialog(
            onDismissRequest = { if (!s.enviando) vm.cerrarConfirmacion() },
            title = { Text("Confirmar ${if (s.tipo == TipoOperacion.COMPRA) "compra" else "venta"}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Fila("Ticker", s.info?.simbolo ?: s.ticker)
                    Fila("Monto", formatoClp(monto))
                    Fila("Precio", formatoNumero(precio, 4))
                    Fila("USD/CLP", formatoNumero(usd, 2))
                    Fila("Unidades aprox.", formatoNumero(if (precio > 0) monto / usd / precio else 0.0, 4))
                    Fila("Fecha", s.fecha.toString())
                    if (s.nota.isNotBlank()) Fila("Nota", s.nota)
                    Text("Se añadirá al final de operaciones.csv en GitHub.", style = MaterialTheme.typography.labelMedium)
                    if (s.enviando) CircularProgressIndicator(Modifier.size(28.dp))
                }
            },
            confirmButton = { TextButton(onClick = vm::enviar, enabled = !s.enviando) { Text("Confirmar") } },
            dismissButton = { TextButton(onClick = vm::cerrarConfirmacion, enabled = !s.enviando) { Text("Volver") } },
        )
    }

    if (s.faltaToken) {
        AlertDialog(
            onDismissRequest = vm::cerrarFaltaToken,
            title = { Text("Falta el token de GitHub") },
            text = { Text("Para registrar operaciones necesitas configurar un token de GitHub con permiso de escritura en Ajustes.") },
            confirmButton = { TextButton(onClick = { vm.cerrarFaltaToken(); onIrAjustes() }) { Text("Ir a Ajustes") } },
            dismissButton = { TextButton(onClick = vm::cerrarFaltaToken) { Text("Cancelar") } },
        )
    }

    if (s.errorEnvio != null) {
        AlertDialog(
            onDismissRequest = vm::cerrarErrorEnvio,
            title = { Text("No se pudo guardar") },
            text = { Text(s.errorEnvio!!) },
            confirmButton = { TextButton(onClick = vm::cerrarErrorEnvio) { Text("Entendido") } },
        )
    }

    if (s.exito) {
        AlertDialog(
            onDismissRequest = onAtras,
            title = { Text("Operación registrada") },
            text = { Text("Se añadió a operaciones.csv en GitHub.") },
            confirmButton = { TextButton(onClick = onAtras) { Text("Aceptar") } },
        )
    }
}
