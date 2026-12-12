package cl.rico.app.ui.activo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.rico.app.Contenedor
import cl.rico.app.datos.AnalisisVivo
import cl.rico.app.datos.ErrorDatos
import cl.rico.app.ui.Chip
import cl.rico.app.ui.Fila
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.PantallaCarga
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.VmCarga
import cl.rico.app.ui.colorAccionAtr
import cl.rico.app.ui.colorRegimen
import cl.rico.app.ui.colorSenal
import cl.rico.app.ui.colorSigno
import cl.rico.app.ui.formatoClp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.formatoPct
import cl.rico.app.ui.formatoPrecio
import cl.rico.app.ui.formatoUsd
import cl.rico.app.ui.tema.RicoRojo
import cl.rico.app.ui.tema.RicoVerde
import cl.rico.app.ui.vmRico
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class DatosGrafico(val precios: List<Double>, val ma200: List<Double?>)

data class ActivoDatos(val analisis: AnalisisVivo, val grafico: DatosGrafico?)

class ActivoVm(private val c: Contenedor, private val simbolo: String, private val tipo: String?) :
    VmCarga<ActivoDatos>() {

    override suspend fun obtener(forzar: Boolean): ActivoDatos = coroutineScope {
        val analisis = async { c.repositorio.analizarEnVivo(simbolo, tipo) }
        val serie = async {
            try { c.yahoo.grafico(simbolo.trim().uppercase(), "2y").serie.cierres } catch (e: ErrorDatos) { null }
        }
        ActivoDatos(analisis.await(), serie.await()?.let { armarGrafico(it) })
    }

    private fun armarGrafico(cierres: DoubleArray): DatosGrafico? {
        if (cierres.size < 2) return null
        val ma = arrayOfNulls<Double>(cierres.size)
        var suma = 0.0
        for (i in cierres.indices) {
            suma += cierres[i]
            if (i >= 200) suma -= cierres[i - 200]
            if (i >= 199) ma[i] = suma / 200
        }
        val n = minOf(252, cierres.size)
        val desde = cierres.size - n
        return DatosGrafico(
            cierres.toList().subList(desde, cierres.size),
            ma.toList().subList(desde, cierres.size),
        )
    }
}

@Composable
fun ActivoPantalla(
    simbolo: String,
    tipo: String?,
    onAtras: () -> Unit,
    onRegistrar: (String, String) -> Unit,
) {
    val vm = vmRico { ActivoVm(it, simbolo, tipo) }
    PantallaBase(simbolo, onAtras = onAtras) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PantallaCarga(vm, recargarAlReanudar = false, conRefresco = false) { d ->
                Contenido(d, onRegistrar)
            }
        }
    }
}

@Composable
private fun Contenido(d: ActivoDatos, onRegistrar: (String, String) -> Unit) {
    val a = d.analisis
    val r = a.activo
    val moneda = a.info.moneda
    val pos = a.posicion
    val colSenal = colorSenal(r.senal)
    val esEtf = a.tipo == "ETF"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text(a.info.nombre, style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.info.simbolo, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Chip(a.tipo, MaterialTheme.colorScheme.primary)
            }
            Text(formatoPrecio(r.precio, moneda), fontSize = 32.sp, fontWeight = FontWeight.Bold)
        }

        Tarjeta(colorFondo = colSenal.copy(alpha = 0.15f)) {
            Text(r.senal, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = colSenal,
                modifier = Modifier.semantics { contentDescription = "Señal: ${r.senal}" })
            if (r.razon.isNotBlank()) Text(r.razon, style = MaterialTheme.typography.bodyLarge)
        }

        if (d.grafico != null) {
            Tarjeta(titulo = "Precio de 1 año") {
                GraficoPrecio(d.grafico.precios, d.grafico.ma200, pos?.precioCompra)
            }
        }

        Tarjeta(titulo = "Criterios") {
            a.criterios.forEach { c ->
                val (simbolo, color, desc) = when (c.cumple) {
                    true -> Triple("✔", RicoVerde, "Cumple")
                    false -> Triple("✘", RicoRojo, "No cumple")
                    null -> Triple("·", MaterialTheme.colorScheme.onSurfaceVariant, "No aplica")
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(simbolo, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        modifier = Modifier.semantics { contentDescription = desc })
                    Column(Modifier.weight(1f)) {
                        Text(c.nombre, style = MaterialTheme.typography.bodyLarge)
                        Text(c.detalle, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Tarjeta(titulo = "Indicadores") {
            Fila("RSI diario", formatoNumero(r.rsi, 1))
            Fila("RSI semanal", formatoNumero(r.rsiSemanal, 1))
            if (esEtf) Fila("RSI mensual", formatoNumero(r.rsiMensual, 1))
            if (!esEtf) Fila("Momentum 3m", formatoPct(r.momentum3m, 1), colorSigno(r.momentum3m))
            Fila("Momentum 6m", formatoPct(r.momentum6m, 1), colorSigno(r.momentum6m))
            Fila("Momentum 12m", formatoPct(r.momentum12m, 1), colorSigno(r.momentum12m))
            Fila("MA200", formatoNumero(r.ma200, 2))
            Fila("Distancia a MA200", formatoPct(r.distanciaMa200, 1), colorSigno(r.distanciaMa200))
            Fila("Tendencia", r.tendencia)
            Fila("Volatilidad anual", formatoPct(r.volatilidad, 1, false))
            Fila("Volumen vs. promedio", formatoNumero(r.volRatio, 2) + "x")
            Fila("Máximo 52 semanas", formatoNumero(r.max52, 2))
            Fila("Distancia al máximo", formatoPct(r.distanciaMax, 1), colorSigno(r.distanciaMax))
        }

        if (pos != null) {
            val res = if (pos.precioCompra > 0) (r.precio / pos.precioCompra - 1) * 100 else null
            Tarjeta(titulo = "Tu posición") {
                Fila("Unidades", formatoNumero(pos.unidades, 4))
                Fila("Costo medio", formatoPrecio(pos.precioCompra, moneda))
                Fila("Valor actual", formatoUsd(pos.unidades * r.precio))
                Fila("Resultado", formatoPct(res, 2), colorSigno(res))
                r.caidaDesdeCompra?.let { Fila("Caída desde el máximo post-compra", formatoPct(it, 1, false)) }
                pos.fechaCompra?.let { Fila("Primera compra", it.toString()) }
            }
        }

        r.nivelesAtr?.let { n ->
            Tarjeta(titulo = "Niveles de riesgo (ATR)") {
                Fila("ATR 14", "${formatoNumero(n.atrStop, 2)} (${formatoPct(n.atrPct, 1, false)} del precio)")
                if (n.accionAtr == null) {
                    Fila("Stop sugerido", formatoPrecio(n.stopSugerido, moneda))
                    Fila("Objetivo +2R", formatoPrecio(n.objetivoSugerido, moneda))
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Acción", Modifier.weight(1f))
                        Chip(n.accionAtr, colorAccionAtr(n.accionAtr))
                    }
                    Fila("Stop inicial", formatoPrecio(n.stopInicial, moneda))
                    Fila("Stop chandelier", formatoPrecio(n.stopChandelier, moneda))
                    Fila("Stop vigente", formatoPrecio(n.stopVigente, moneda))
                    Fila("R actual", n.rActual?.let { formatoNumero(it, 2) + " R" } ?: "—")
                    Fila("Objetivo parcial", formatoPrecio(n.objetivoParcial, moneda))
                    if (n.atrInicialAproximado == true) {
                        Text("ATR de compra aproximado", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("Informativo: el bot no opera con estos niveles todavía.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        a.buffett?.let { b ->
            Tarjeta(titulo = "Análisis Buffett") {
                Fila("Valor intrínseco", formatoUsd(b.valorIntrinseco))
                b.precioSobreValor?.let { Fila("Precio / valor", formatoNumero(it, 2) + "×") }
                Fila("Margen de seguridad", formatoPct(b.margenSeguridad), colorSigno(b.margenSeguridad))
                Fila("Score Buffett", formatoNumero(b.scoreBuffett, 0))
                Fila("Margen bruto / operativo", "${formatoPct(b.margenBruto, 1, false)} / ${formatoPct(b.margenOperativo, 1, false)}")
                Fila("ROE", formatoPct(b.roe, 1, false))
                Fila("Años de deuda", formatoNumero(b.anosDeuda, 1))
                if (b.senal.isNotBlank()) Fila("Señal", b.senal)
                if (b.razon.isNotBlank()) Text(b.razon, style = MaterialTheme.typography.bodyMedium)
            }
        }

        Tarjeta(titulo = "Régimen y monto sugerido") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Régimen (en vivo)", Modifier.weight(1f))
                Chip(a.regimen.estado, colorRegimen(a.regimen.estado))
            }
            if (a.regimen.mensaje.isNotBlank()) Text(a.regimen.mensaje, style = MaterialTheme.typography.bodyMedium)
            Fila("Monto sugerido", formatoClp(a.montoSugerido))
            Text(a.explicacionMonto, style = MaterialTheme.typography.bodyMedium)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { onRegistrar(a.info.simbolo, "COMPRA") },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Registrar compra") }
            OutlinedButton(onClick = { onRegistrar(a.info.simbolo, "VENTA") },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Registrar venta") }
        }

        Text(
            "Análisis automático con las reglas del bot; no es asesoría financiera.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
