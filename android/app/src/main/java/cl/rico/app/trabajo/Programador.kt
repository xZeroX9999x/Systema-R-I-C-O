package cl.rico.app.trabajo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import cl.rico.app.RicoApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

object Programador {
    internal const val NOMBRE_STOPS = "rico_stops"
    internal const val NOMBRE_BOT = "rico_bot"

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Encola o cancela los trabajos según las preferencias de avisos (lee DataStore fuera del hilo principal). */
    fun reprogramar(context: Context) {
        val app = context.applicationContext
        alcance.launch {
            val avisos = (app as RicoApp).contenedor.preferencias.avisosActuales()
            val wm = WorkManager.getInstance(app)
            val red = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

            if (avisos.stops) {
                val peticion = PeriodicWorkRequestBuilder<TrabajoStops>(24, TimeUnit.HOURS)
                    .setInitialDelay(retrasoHastaStops(Instant.now()))
                    .setConstraints(red)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(15))
                    .build()
                wm.enqueueUniquePeriodicWork(NOMBRE_STOPS, ExistingPeriodicWorkPolicy.UPDATE, peticion)
            } else {
                wm.cancelUniqueWork(NOMBRE_STOPS)
            }

            if (avisos.compraMes || avisos.nuevaVersion) {
                val peticion = PeriodicWorkRequestBuilder<TrabajoBot>(12, TimeUnit.HOURS)
                    .setConstraints(red)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(15))
                    .build()
                wm.enqueueUniquePeriodicWork(NOMBRE_BOT, ExistingPeriodicWorkPolicy.UPDATE, peticion)
            } else {
                wm.cancelUniqueWork(NOMBRE_BOT)
            }
        }
    }
}
