package cl.rico.app.ui

import android.net.Uri
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cl.rico.app.ui.activo.ActivoPantalla
import cl.rico.app.ui.ajustes.AjustesPantalla
import cl.rico.app.ui.buscador.BuscadorPantalla
import cl.rico.app.ui.inicio.InicioPantalla
import cl.rico.app.ui.operaciones.OperacionFormulario
import cl.rico.app.ui.operaciones.OperacionesPantalla
import cl.rico.app.ui.portafolio.PortafolioPantalla

object Rutas {
    const val INICIO = "inicio"
    const val PORTAFOLIO = "portafolio"
    const val BUSCADOR = "buscador"
    const val OPERACIONES = "operaciones"
    const val AJUSTES = "ajustes"
    const val ACTIVO = "activo/{simbolo}?tipo={tipo}"
    const val OPERACION = "operacion?ticker={ticker}&tipo={tipo}"

    fun activo(simbolo: String, tipo: String? = null): String =
        "activo/${Uri.encode(simbolo)}" + (tipo?.let { "?tipo=${Uri.encode(it)}" } ?: "")

    fun operacion(ticker: String = "", tipo: String = "COMPRA"): String =
        "operacion?ticker=${Uri.encode(ticker)}&tipo=${Uri.encode(tipo)}"
}

private class Tab(val ruta: String, val titulo: String, val icono: ImageVector)

private val TABS = listOf(
    Tab(Rutas.INICIO, "Inicio", Icons.Filled.Home),
    Tab(Rutas.PORTAFOLIO, "Portafolio", Icons.Filled.PieChart),
    Tab(Rutas.BUSCADOR, "Buscar", Icons.Filled.Search),
    Tab(Rutas.OPERACIONES, "Operaciones", Icons.Filled.Receipt),
    Tab(Rutas.AJUSTES, "Ajustes", Icons.Filled.Settings),
)

private fun NavHostController.irATab(ruta: String) {
    navigate(ruta) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Destinos válidos del extra "destino" de las notificaciones: inicio, ajustes, activo/<SIMBOLO>. */
private fun NavHostController.irADestino(destino: String) {
    when {
        destino == Rutas.INICIO || destino == Rutas.AJUSTES -> irATab(destino)
        destino.startsWith("activo/") && destino.length > "activo/".length ->
            navigate(Rutas.activo(destino.removePrefix("activo/")))
    }
}

@Composable
fun RicoNavegacion(destinoPendiente: String?, alConsumirDestino: () -> Unit) {
    val nav = rememberNavController()
    val entrada by nav.currentBackStackEntryAsState()
    val actual = entrada?.destination

    LaunchedEffect(destinoPendiente) {
        if (destinoPendiente != null) {
            nav.irADestino(destinoPendiente)
            alConsumirDestino()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                TABS.forEach { t ->
                    NavigationBarItem(
                        selected = actual?.hierarchy?.any { it.route == t.ruta } == true,
                        onClick = { nav.irATab(t.ruta) },
                        icon = { Icon(t.icono, contentDescription = t.titulo) },
                        label = { Text(t.titulo) },
                    )
                }
            }
        },
    ) { interior ->
        NavHost(nav, startDestination = Rutas.INICIO, modifier = Modifier.padding(interior)) {
            composable(Rutas.INICIO) {
                InicioPantalla(onActivo = { nav.navigate(Rutas.activo(it)) })
            }
            composable(Rutas.PORTAFOLIO) {
                PortafolioPantalla(
                    onActivo = { s, t -> nav.navigate(Rutas.activo(s, t)) },
                    onNuevaOperacion = { nav.navigate(Rutas.operacion()) },
                )
            }
            composable(Rutas.BUSCADOR) {
                BuscadorPantalla(onActivo = { s, t -> nav.navigate(Rutas.activo(s, t)) })
            }
            composable(Rutas.OPERACIONES) {
                OperacionesPantalla(onNueva = { nav.navigate(Rutas.operacion()) })
            }
            composable(Rutas.AJUSTES) { AjustesPantalla() }
            composable(
                Rutas.ACTIVO,
                arguments = listOf(
                    navArgument("simbolo") { type = NavType.StringType },
                    navArgument("tipo") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { e ->
                ActivoPantalla(
                    simbolo = e.arguments?.getString("simbolo").orEmpty(),
                    tipo = e.arguments?.getString("tipo"),
                    onAtras = { nav.popBackStack() },
                    onRegistrar = { s, tipo -> nav.navigate(Rutas.operacion(s, tipo)) },
                )
            }
            composable(
                Rutas.OPERACION,
                arguments = listOf(
                    navArgument("ticker") { type = NavType.StringType; defaultValue = "" },
                    navArgument("tipo") { type = NavType.StringType; defaultValue = "COMPRA" },
                ),
            ) { e ->
                OperacionFormulario(
                    tickerInicial = e.arguments?.getString("ticker").orEmpty(),
                    tipoInicial = e.arguments?.getString("tipo") ?: "COMPRA",
                    onAtras = { nav.popBackStack() },
                    onIrAjustes = { nav.irATab(Rutas.AJUSTES) },
                )
            }
        }
    }
}
