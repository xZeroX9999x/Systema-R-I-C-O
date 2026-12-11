package cl.rico.app.ui.ajustes

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cl.rico.app.BuildConfig
import cl.rico.app.Contenedor
import cl.rico.app.datos.Avisos
import cl.rico.app.datos.ReleaseInfo
import cl.rico.app.trabajo.Actualizador
import cl.rico.app.trabajo.Notificaciones
import cl.rico.app.trabajo.Programador
import cl.rico.app.ui.Fila
import cl.rico.app.ui.PantallaBase
import cl.rico.app.ui.PantallaCarga
import cl.rico.app.ui.Tarjeta
import cl.rico.app.ui.VmCarga
import cl.rico.app.ui.mensajeDe
import cl.rico.app.ui.tema.RicoRojo
import cl.rico.app.ui.tema.RicoVerde
import cl.rico.app.ui.vmRico
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AjustesBase(val repo: String)

sealed interface Actualizacion {
    data object Nada : Actualizacion
    data object Buscando : Actualizacion
    data class Mensaje(val texto: String, val esError: Boolean = false) : Actualizacion
    data class Disponible(val release: ReleaseInfo) : Actualizacion
    data class Instalando(val release: ReleaseInfo) : Actualizacion
}

class AjustesVm(private val c: Contenedor) : VmCarga<AjustesBase>() {
    private val _tieneToken = MutableStateFlow(false)
    val tieneToken: StateFlow<Boolean> = _tieneToken.asStateFlow()
    private val _mensajeToken = MutableStateFlow<Pair<Boolean, String>?>(null)
    val mensajeToken: StateFlow<Pair<Boolean, String>?> = _mensajeToken.asStateFlow()
    private val _mensajeRepo = MutableStateFlow<Pair<Boolean, String>?>(null)
    val mensajeRepo: StateFlow<Pair<Boolean, String>?> = _mensajeRepo.asStateFlow()
    private val _ocupado = MutableStateFlow(false)
    val ocupado: StateFlow<Boolean> = _ocupado.asStateFlow()
    private val _repoGuardado = MutableStateFlow(BuildConfig.REPO_GITHUB)
    val repoGuardado: StateFlow<String> = _repoGuardado.asStateFlow()
    private val _actualizacion = MutableStateFlow<Actualizacion>(Actualizacion.Nada)
    val actualizacion: StateFlow<Actualizacion> = _actualizacion.asStateFlow()

    val avisos: StateFlow<Avisos> =
        c.preferencias.avisos.stateIn(viewModelScope, SharingStarted.Eagerly, Avisos())

    override suspend fun obtener(forzar: Boolean): AjustesBase {
        _tieneToken.value = !c.gestorToken.leer().isNullOrBlank()
        val repo = c.preferencias.repo()
        _repoGuardado.value = repo
        return AjustesBase(repo)
    }

    fun guardarRepo(texto: String) {
        val limpio = texto.trim()
        if (!Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(limpio)) {
            _mensajeRepo.value = false to "Formato inválido: usa usuario/repositorio."
            return
        }
        viewModelScope.launch {
            c.preferencias.guardarRepo(limpio)
            _repoGuardado.value = limpio
            _mensajeRepo.value = true to "Repositorio guardado."
        }
    }

    fun guardarToken(texto: String, alTerminar: () -> Unit) {
        if (texto.isBlank()) {
            _mensajeToken.value = false to "Pega el token primero."
            return
        }
        viewModelScope.launch {
            c.gestorToken.guardar(texto)
            _tieneToken.value = true
            _mensajeToken.value = true to "Token guardado cifrado en el teléfono."
            alTerminar()
        }
    }

    fun validarToken(textoNuevo: String, alTerminar: () -> Unit) {
        viewModelScope.launch {
            _ocupado.value = true
            try {
                if (textoNuevo.isNotBlank()) {
                    c.gestorToken.guardar(textoNuevo)
                    _tieneToken.value = true
                    alTerminar()
                }
                val v = c.github.validarToken()
                val subidas = if (v.valido) c.repositorio.sincronizarPendientes() else 0
                _mensajeToken.value = v.valido to
                    (v.mensaje + if (subidas > 0) " Se subieron $subidas operaciones guardadas en el teléfono." else "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _mensajeToken.value = false to mensajeDe(e)
            } finally {
                _ocupado.value = false
            }
        }
    }

    fun borrarToken() {
        viewModelScope.launch {
            c.gestorToken.borrar()
            _tieneToken.value = false
            _mensajeToken.value = true to "Token borrado."
        }
    }

    private fun cambiar(contexto: Context, escribir: suspend () -> Unit) {
        viewModelScope.launch {
            escribir()
            Programador.reprogramar(contexto.applicationContext)
        }
    }

    fun avisoStops(ctx: Context, v: Boolean) = cambiar(ctx) { c.preferencias.avisoStops(v) }
    fun avisoCompraMes(ctx: Context, v: Boolean) = cambiar(ctx) { c.preferencias.avisoCompraMes(v) }
    fun avisoNuevaVersion(ctx: Context, v: Boolean) = cambiar(ctx) { c.preferencias.avisoNuevaVersion(v) }

    fun buscarActualizacion() {
        viewModelScope.launch {
            _actualizacion.value = Actualizacion.Buscando
            try {
                val r = c.github.ultimaRelease()
                val remoto = r?.let { numeroFinal(it.tag) }
                val local = numeroFinal(BuildConfig.VERSION_NAME)
                _actualizacion.value = when {
                    r == null -> Actualizacion.Mensaje("Todavía no hay versiones publicadas.")
                    remoto == null || local == null ->
                        Actualizacion.Mensaje("No se pudo comparar la versión (${r.tag} vs ${BuildConfig.VERSION_NAME}).", true)
                    remoto > local ->
                        if (r.urlApk == null) Actualizacion.Mensaje("La versión ${r.tag} no incluye un APK descargable.", true)
                        else Actualizacion.Disponible(r)
                    else -> Actualizacion.Mensaje("Ya tienes la última versión (${BuildConfig.VERSION_NAME}).")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _actualizacion.value = Actualizacion.Mensaje(mensajeDe(e), true)
            }
        }
    }

    fun instalar(ctx: Context, release: ReleaseInfo) {
        val url = release.urlApk ?: return
        viewModelScope.launch {
            _actualizacion.value = Actualizacion.Instalando(release)
            try {
                val r = Actualizador.descargarEInstalar(ctx.applicationContext, url, release.tag)
                _actualizacion.value = r.fold(
                    onSuccess = { Actualizacion.Mensaje("Descarga lista; sigue las indicaciones del instalador de Android.") },
                    onFailure = { Actualizacion.Mensaje(it.message ?: "No se pudo instalar la actualización.", true) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _actualizacion.value = Actualizacion.Mensaje(mensajeDe(e), true)
            }
        }
    }

    fun descartarActualizacion() { _actualizacion.value = Actualizacion.Nada }
}

/** Último grupo de dígitos de una versión o tag ("v1.0.57" → 57). */
internal fun numeroFinal(v: String): Int? =
    Regex("(\\d+)\\D*$").find(v)?.groupValues?.get(1)?.toIntOrNull()

private fun abrirUrl(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // sin navegador disponible
    }
}

@Composable
fun AjustesPantalla() {
    val vm = vmRico { AjustesVm(it) }
    PantallaBase("Ajustes") { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            PantallaCarga(vm, recargarAlReanudar = false, conRefresco = false) { base -> Contenido(vm, base) }
        }
    }
}

@Composable
private fun Contenido(vm: AjustesVm, base: AjustesBase) {
    val ctx = LocalContext.current
    val tieneToken by vm.tieneToken.collectAsStateWithLifecycle()
    val msgToken by vm.mensajeToken.collectAsStateWithLifecycle()
    val msgRepo by vm.mensajeRepo.collectAsStateWithLifecycle()
    val ocupado by vm.ocupado.collectAsStateWithLifecycle()
    val repoGuardado by vm.repoGuardado.collectAsStateWithLifecycle()
    val avisos by vm.avisos.collectAsStateWithLifecycle()
    val actualizacion by vm.actualizacion.collectAsStateWithLifecycle()

    var repoTexto by rememberSaveable { mutableStateOf(base.repo) }
    var tokenTexto by remember { mutableStateOf("") }   // nunca se guarda en el estado restaurable

    var permiso by remember { mutableStateOf(Notificaciones.permisoConcedido(ctx)) }
    LifecycleResumeEffect(Unit) {
        permiso = Notificaciones.permisoConcedido(ctx)
        onPauseOrDispose { }
    }
    val lanzador = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permiso = Notificaciones.permisoConcedido(ctx)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Tarjeta(titulo = "Repositorio") {
            OutlinedTextField(
                value = repoTexto, onValueChange = { repoTexto = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("usuario/repositorio") },
            )
            Button(onClick = { vm.guardarRepo(repoTexto) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Guardar repositorio") }
            msgRepo?.let { (ok, t) -> Text(t, color = if (ok) RicoVerde else RicoRojo, style = MaterialTheme.typography.bodyMedium) }
        }

        Tarjeta(titulo = "Token de GitHub (opcional)") {
            Text(
                "La app funciona sin token: lee los datos del bot del repositorio público y guarda tus " +
                    "operaciones en este teléfono. Con un token, las operaciones se suben a operaciones.csv " +
                    "en GitHub (también las que estaban en el teléfono) y el bot las tiene en cuenta.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(if (tieneToken) "Hay un token guardado (cifrado)." else "No hay token guardado.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = tokenTexto, onValueChange = { tokenTexto = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Token (github_pat_...)") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.guardarToken(tokenTexto) { tokenTexto = "" } },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Guardar") }
                OutlinedButton(onClick = { vm.validarToken(tokenTexto) { tokenTexto = "" } }, enabled = !ocupado,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Validar") }
                TextButton(onClick = vm::borrarToken, enabled = tieneToken,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Borrar") }
            }
            if (ocupado) LinearProgressIndicator(Modifier.fillMaxWidth())
            msgToken?.let { (ok, t) -> Text(t, color = if (ok) RicoVerde else RicoRojo, style = MaterialTheme.typography.bodyMedium) }
            Text(
                "Cómo crearlo: en GitHub → Settings → Developer settings → Personal access tokens → Fine-grained tokens. " +
                    "Elige solo este repositorio y, en Repository permissions, Contents: Read and write. " +
                    "Cópialo y pégalo aquí; se guarda cifrado con el Keystore del teléfono.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Tarjeta(titulo = "Avisos") {
            FilaInterruptor("Alertas de stops (trailing stop / venta)", avisos.stops) { vm.avisoStops(ctx, it) }
            FilaInterruptor("Compra del mes", avisos.compraMes) { vm.avisoCompraMes(ctx, it) }
            FilaInterruptor("Nueva versión de la app", avisos.nuevaVersion) { vm.avisoNuevaVersion(ctx, it) }
            if (Build.VERSION.SDK_INT >= 33) {
                if (permiso) {
                    Text("Permiso de notificaciones concedido.", color = RicoVerde, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("Sin permiso de notificaciones, los avisos no se mostrarán.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { lanzador.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Permitir notificaciones") }
                }
            }
        }

        Tarjeta(titulo = "Actualizaciones") {
            Fila("Versión instalada", BuildConfig.VERSION_NAME)
            Button(
                onClick = vm::buscarActualizacion,
                enabled = actualizacion !is Actualizacion.Buscando && actualizacion !is Actualizacion.Instalando,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Buscar actualización") }
            when (val a = actualizacion) {
                is Actualizacion.Buscando -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is Actualizacion.Mensaje -> Text(a.texto, color = if (a.esError) RicoRojo else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium)
                else -> {}
            }
        }

        Tarjeta(titulo = "Acerca de") {
            Fila("R-I-C-O", "v${BuildConfig.VERSION_NAME}")
            OutlinedButton(onClick = { abrirUrl(ctx, "https://github.com/$repoGuardado") },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Abrir repositorio") }
            OutlinedButton(onClick = { abrirUrl(ctx, "https://github.com/$repoGuardado/releases") },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Abrir Releases") }
        }
    }

    when (val a = actualizacion) {
        is Actualizacion.Disponible -> AlertDialog(
            onDismissRequest = vm::descartarActualizacion,
            title = { Text("Nueva versión ${a.release.tag}") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(a.release.notas.ifBlank { "Sin notas de la versión." }, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { TextButton(onClick = { vm.instalar(ctx, a.release) }) { Text("Descargar e instalar") } },
            dismissButton = { TextButton(onClick = vm::descartarActualizacion) { Text("Ahora no") } },
        )
        is Actualizacion.Instalando -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Descargando ${a.release.tag}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Descargando e iniciando la instalación…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
        )
        else -> {}
    }
}

@Composable
private fun FilaInterruptor(texto: String, valor: Boolean, alCambiar: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = valor, role = Role.Switch, onValueChange = alCambiar),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(texto, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = valor, onCheckedChange = null)
    }
}
