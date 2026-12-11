package cl.rico.app.ui.activo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cl.rico.app.ui.formatoNumero
import cl.rico.app.ui.tema.RicoAmarillo
import cl.rico.app.ui.tema.RicoVerde

/** Mini gráfico de línea del precio con MA200 y (opcional) precio de compra; sin librerías externas. */
@Composable
fun GraficoPrecio(
    precios: List<Double>,
    ma200: List<Double?>,
    precioCompra: Double?,
    modifier: Modifier = Modifier,
) {
    val colorPrecio = MaterialTheme.colorScheme.primary
    val minimo = (precios + ma200.filterNotNull() + listOfNotNull(precioCompra)).minOrNull() ?: 0.0
    val maximo = (precios + ma200.filterNotNull() + listOfNotNull(precioCompra)).maxOrNull() ?: 0.0
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(180.dp)
                .semantics { contentDescription = "Gráfico del precio del último año con la media móvil de 200 días" },
        ) {
            if (precios.size < 2) return@Canvas
            val rango = (maximo - minimo).takeIf { it > 0 } ?: 1.0
            fun y(v: Double): Float = size.height - ((v - minimo) / rango).toFloat() * size.height
            fun x(i: Int): Float = i * size.width / (precios.size - 1)
            val grosor = 2.dp.toPx()

            if (precioCompra != null) {
                drawLine(
                    RicoVerde, Offset(0f, y(precioCompra)), Offset(size.width, y(precioCompra)),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                )
            }

            val rutaMa = Path()
            var abierta = false
            ma200.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                if (!abierta) { rutaMa.moveTo(x(i), y(v)); abierta = true } else rutaMa.lineTo(x(i), y(v))
            }
            if (abierta) drawPath(rutaMa, RicoAmarillo, style = Stroke(width = grosor))

            val ruta = Path()
            precios.forEachIndexed { i, v -> if (i == 0) ruta.moveTo(x(i), y(v)) else ruta.lineTo(x(i), y(v)) }
            drawPath(ruta, colorPrecio, style = Stroke(width = grosor, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Mín ${formatoNumero(minimo, 2)}", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Máx ${formatoNumero(maximo, 2)}", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("— Precio", color = colorPrecio, style = MaterialTheme.typography.labelMedium)
            Text("— MA200", color = RicoAmarillo, style = MaterialTheme.typography.labelMedium)
            if (precioCompra != null) Text("- - Compra", color = RicoVerde, style = MaterialTheme.typography.labelMedium)
        }
    }
}
