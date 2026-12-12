package cl.rico.app.ui.inicio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cl.rico.app.Contenedor
import cl.rico.app.datos.AlertaBot
import cl.rico.app.datos.DecisionActivo
import cl.rico.app.datos.ErrorDatos
import cl.rico.app.datos.ResultadoEstado
import cl.rico.app.datos.StopsBot
import cl.rico.app.dominio.Regimen
import cl.rico.app.ui.Aviso
import cl.rico.app.ui.Chip
import cl.rico.app.ui.Fila
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.PantallaCarga
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.VmCarga
import cl.rico.app.ui.colorRegimen
import cl.rico.app.ui.colorSigno
import cl.rico.app.ui.comoObjeto
import cl.rico.app.ui.diasDesde
import cl.rico.app.ui.etiquetaOrigen
import cl.rico.app.ui.formatoClp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.formatoPct
import cl.rico.app.ui.formatoUsd
import cl.rico.app.ui.numero
import cl.rico.app.ui.texto
import cl.rico.app.ui.tema.RicoRojo
import cl.rico.app.ui.tema.RicoVerde
import cl.rico.app.ui.vmRico
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max

data class InicioDatos(
    val resultado: ResultadoEstado,
    val stops: StopsBot?,
    val regimenVivo: Regimen?,
)

class InicioVm(private val c: Contenedor) : VmCarga<InicioDatos>() {
    override suspend fun obtener(forzar: Boolean): InicioDatos = coroutineScope {
        val estado = async { c.repositorio.cargarEstado(forzar) }
        val stops = async { try { c.repositorio.cargarStops() } catch (e: ErrorDatos) { null } }
        val vivo = async {
            try { c.repositorio.analizarEnVivo("VT", "ETF").regimen } catch (e: ErrorDatos) { null }
        }
        InicioDatos(estado.await(), stops.await(), vivo.await())
    }
}

@Composable
fun InicioPantalla(onActivo: (String) -> Unit) {
    val vm = vmRico { InicioVm(it) }
    PantallaBase("R-I-C-O") { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PantallaCarga(vm, recargarAlReanudar = false) { d -> InicioContenido(d, onActivo) }
        }
    }
}

@Composable
private fun InicioContenido(d: InicioDatos, onActivo: (String) -> Unit) {
    val estado = d.resultado.estado
    val dias = diasDesde(estado.generadoEn)
    val decision = estado.decision
    val alertas = (d.stops?.alertas.orEmpty() + estado.alertas).distinctBy { it.simbolo to it.tipo }
    val cmp = estado.comparacionVt.comoObjeto()
    val bt = estado.backtest.comoObjeto()
    val oportunidades = estado.buffett
        .filter { (it.margenSeguridad ?: -1.0) > 0 }
        .sortedByDescending { it.margenSeguridad ?: 0.0 }
        .take(5)

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "Datos del bot: ${estado.generadoEn.take(10)} · origen ${etiquetaOrigen(d.resultado.origen)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (dias != null && dias > 8) {
            item { Aviso("Los datos del bot tienen $dias días; el bot corre cada semana. Revisa que su ejecución siga activa.") }
        }

        // Régimen
        item {
            Tarjeta(titulo = "Régimen de mercado") {
                if (d.regimenVivo != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("EN VIVO (calculado en el teléfono)", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium)
                        Chip(d.regimenVivo.estado, colorRegimen(d.regimenVivo.estado))
                    }
                    if (d.regimenVivo.mensaje.isNotBlank()) Text(d.regimenVivo.mensaje, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("No se pudo calcular el régimen en vivo (sin datos de VT).", style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Del bot (${estado.generadoEn.take(10)})", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    Chip(estado.regimen.estado, colorRegimen(estado.regimen.estado))
                }
                if (estado.regimen.mensaje.isNotBlank()) Text(estado.regimen.mensaje, style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Recomendación del mes
        item {
            Tarjeta(titulo = "Recomendación del mes") {
                val etf = decision.etf
                if (etf != null && !etf.simbolo.isNullOrBlank()) {
                    LineaDecision("ETF", etf, onActivo)
                } else {
                    Text("ETF: sin recomendación este mes.", style = MaterialTheme.typography.bodyMedium)
                }
                decision.acciones.forEach { LineaDecision("Acción", it, onActivo) }
                if (decision.acciones.isEmpty()) Text("Acciones: ninguna este mes.", style = MaterialTheme.typography.bodyMedium)
                Fila("Reserva de efectivo", formatoClp(decision.reservaCash))
                val desp = decision.despliegueReserva
                if (desp != null && desp.monto > 0) {
                    Fila("Despliegue de reserva (${desp.simbolo ?: "—"})", formatoClp(desp.monto))
                    if (desp.razon.isNotBlank()) Text(desp.razon, style = MaterialTheme.typography.bodyMedium)
                }
                Fila("Total asignado", formatoClp(decision.totalAsignado))
                if (decision.mensaje.isNotBlank()) Text(decision.mensaje, style = MaterialTheme.typography.bodyMedium)
                if (!decision.compraMesRegistrada.isNullOrBlank()) {
                    Aviso("Compra del mes registrada el ${decision.compraMesRegistrada}. Recibirás el reporte de seguimiento.", RicoVerde)
                }
            }
        }

        // Alertas
        item {
            Tarjeta(titulo = "Alertas") {
                if (alertas.isEmpty()) {
                    Text("Sin alertas activas.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    alertas.forEach { a -> FilaAlerta(a, onActivo) }
                }
            }
        }

        // Comparación vs VT
        item {
            Tarjeta(titulo = "¿La estrategia supera a solo VT?") {
                val estrategia = cmp.numero("rend_estrategia_pct")
                val soloVt = cmp.numero("rend_solo_vt_pct")
                if (cmp == null || cmp.isEmpty() || estrategia == null || soloVt == null) {
                    Text("Aún no hay datos suficientes para comparar.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    val maximo = max(abs(estrategia), abs(soloVt)).coerceAtLeast(0.1)
                    BarraComparativa("Estrategia", estrategia, maximo)
                    BarraComparativa("Solo VT", soloVt, maximo)
                    val dif = cmp.numero("diferencia_pp") ?: (estrategia - soloVt)
                    Fila("Diferencia", formatoPct(dif, 2).replace("%", " pp"), colorSigno(dif))
                    Fila("Desde", cmp.texto("desde") ?: "—")
                    Fila("Invertido", formatoUsd(cmp.numero("invertido_usd")))
                    Fila("Valor estrategia / solo VT",
                        "${formatoUsd(cmp.numero("valor_estrategia_usd"))} / ${formatoUsd(cmp.numero("valor_solo_vt_usd"))}")
                    if (cmp.texto("origen") == "recomendaciones") {
                        Aviso("Comparación basada en las recomendaciones del bot, no en tus operaciones reales. Registra tus compras en Operaciones para una comparación real.")
                    }
                }
            }
        }

        // Reserva
        item {
            val r = decision.reserva
            Tarjeta(titulo = "Reserva") {
                if (r == null) {
                    Text("Sin datos de reserva.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Fila("Saldo previo", formatoClp(r.saldoPrevio))
                    Fila("Aporte del mes", formatoClp(r.aporteMes))
                    Fila("Desplegado", formatoClp(r.desplegado))
                    Fila("Saldo nuevo", formatoClp(r.saldoNuevo))
                    Fila("Caída de VT / umbral", "${formatoPct(r.caidaVtPct, 1, false)} / ${formatoPct(r.umbralPct, 1, false)}")
                }
            }
        }

        // Excluidas por concentración
        if (decision.excluidasConcentracion.isNotEmpty()) {
            item {
                Tarjeta(titulo = "Excluidas por concentración") {
                    decision.excluidasConcentracion.forEach { e ->
                        Text(
                            "${e.simbolo}: peso ${formatoPct(e.pesoActualPct, 1, false)} → ${formatoPct(e.pesoPostPct, 1, false)} (tope ${formatoPct(e.topePct, 0, false)})",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        // Buffett
        item {
            Tarjeta(titulo = "Oportunidades Buffett") {
                if (oportunidades.isEmpty()) {
                    Text("Ninguna empresa vigilada cotiza bajo su valor intrínseco por ahora.", style = MaterialTheme.typography.bodyMedium)
                }
                oportunidades.forEach { b ->
                    Tarjeta(onClick = { onActivo(b.simbolo) }, colorFondo = MaterialTheme.colorScheme.background) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(b.simbolo, fontWeight = FontWeight.Bold)
                            Text("Margen ${formatoPct(b.margenSeguridad)}", color = colorSigno(b.margenSeguridad),
                                fontWeight = FontWeight.SemiBold)
                        }
                        Text("Precio ${formatoUsd(b.precioActual)} · valor intrínseco ${formatoUsd(b.valorIntrinseco)} · score ${formatoNumero(b.scoreBuffett, 0)}",
                            style = MaterialTheme.typography.bodyMedium)
                        b.precioSobreValor?.let {
                            Text("Precio / valor: ${formatoNumero(it, 2)}×", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (b.razon.isNotBlank()) Text(b.razon, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Backtest
        item {
            Tarjeta(titulo = "Backtest") {
                if (bt == null || bt.isEmpty()) {
                    Text("Sin datos de backtest.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    bt.texto("reglas")?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                    Fila("Sharpe", formatoNumero(bt.numero("sharpe"), 2))
                    Fila("Máxima caída", formatoPct(bt.numero("max_drawdown")?.times(100), 1), colorSigno(bt.numero("max_drawdown")))
                    Fila("Retorno de la estrategia", formatoPct(bt.numero("total_return")?.times(100), 1), colorSigno(bt.numero("total_return")))
                    Fila("Comprar y mantener", formatoPct(bt.numero("benchmark_return")?.times(100), 1), colorSigno(bt.numero("benchmark_return")))
                    bt.numero("win_rate")?.let { Fila("Aciertos", formatoPct(it * 100, 0, false)) }
                }
            }
        }
    }
}

@Composable
private fun LineaDecision(etiqueta: String, d: DecisionActivo, onActivo: (String) -> Unit) {
    val sim = d.simbolo ?: return
    Tarjeta(onClick = { onActivo(sim) }, colorFondo = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$etiqueta · $sim", fontWeight = FontWeight.Bold)
            Text(formatoClp(d.monto), fontWeight = FontWeight.SemiBold)
        }
        if (d.razon.isNotBlank()) Text(d.razon, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FilaAlerta(a: AlertaBot, onActivo: (String) -> Unit) {
    Tarjeta(onClick = { onActivo(a.simbolo) }, colorFondo = RicoRojo.copy(alpha = 0.12f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(a.simbolo, fontWeight = FontWeight.Bold)
            Chip(a.tipo, RicoRojo)
        }
        Text(a.detalle, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BarraComparativa(etiqueta: String, valor: Double, maximo: Double) {
    val color: Color = if (valor >= 0) RicoVerde else RicoRojo
    val fraccion = (abs(valor) / maximo).toFloat().coerceIn(0.02f, 1f)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(etiqueta, style = MaterialTheme.typography.bodyMedium)
            Text(formatoPct(valor, 2), color = color, fontWeight = FontWeight.Bold)
        }
        Box(
            Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
        ) {
            Box(Modifier.fillMaxWidth(fraccion).fillMaxHeight().background(color))
        }
    }
}
