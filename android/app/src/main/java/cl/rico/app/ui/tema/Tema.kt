package cl.rico.app.ui.tema

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val EsquemaOscuro = darkColorScheme(
    primary = RicoPrimario,
    onPrimary = RicoFondo,
    secondary = RicoVerde,
    onSecondary = RicoFondo,
    tertiary = RicoAmarillo,
    onTertiary = RicoFondo,
    error = RicoRojo,
    onError = RicoTextoClaro,
    background = RicoFondo,
    onBackground = RicoTextoClaro,
    surface = RicoSuperficie,
    onSurface = RicoTextoClaro,
    surfaceVariant = RicoSuperficie,
    onSurfaceVariant = RicoTextoSecundario,
)

private val EsquemaClaro = lightColorScheme(
    primary = RicoPrimarioClaro,
    onPrimary = RicoSuperficieClara,
    secondary = RicoVerde,
    tertiary = RicoAmarillo,
    error = RicoRojo,
    background = RicoFondoClaro,
    onBackground = RicoTextoOscuro,
    surface = RicoSuperficieClara,
    onSurface = RicoTextoOscuro,
)

@Composable
fun RicoTema(
    oscuro: Boolean = isSystemInDarkTheme(),
    colorDinamico: Boolean = false,
    contenido: @Composable () -> Unit,
) {
    val esquema = when {
        colorDinamico && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val contexto = LocalContext.current
            if (oscuro) dynamicDarkColorScheme(contexto) else dynamicLightColorScheme(contexto)
        }
        oscuro -> EsquemaOscuro
        else -> EsquemaClaro
    }
    MaterialTheme(
        colorScheme = esquema,
        typography = RicoTipografia,
        content = contenido,
    )
}
