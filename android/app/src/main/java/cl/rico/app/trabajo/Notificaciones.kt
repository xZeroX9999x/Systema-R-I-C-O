package cl.rico.app.trabajo

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cl.rico.app.MainActivity
import cl.rico.app.R

object Notificaciones {
    const val CANAL_ALERTAS = "alertas"
    const val CANAL_RECOMENDACIONES = "recomendaciones"
    const val CANAL_ACTUALIZACIONES = "actualizaciones"
    const val EXTRA_DESTINO = "destino"

    internal const val ID_RESUMEN_STOPS = 1
    internal const val ID_COMPRA = 2
    internal const val ID_VERSION = 3

    fun permisoConcedido(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Crea los tres canales (idempotente); se llama en RicoApp.onCreate. */
    internal fun crearCanales(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CANAL_ALERTAS, context.getString(R.string.canal_alertas), NotificationManager.IMPORTANCE_HIGH)
                .apply { description = context.getString(R.string.canal_alertas_desc) },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_RECOMENDACIONES, context.getString(R.string.canal_recomendaciones), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = context.getString(R.string.canal_recomendaciones_desc) },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_ACTUALIZACIONES, context.getString(R.string.canal_actualizaciones), NotificationManager.IMPORTANCE_LOW)
                .apply { description = context.getString(R.string.canal_actualizaciones_desc) },
        )
    }

    /** Publica una notificación que abre MainActivity con el extra "destino". No hace nada sin permiso. */
    internal fun notificar(context: Context, canal: String, id: Int, titulo: String, texto: String, destino: String) {
        if (!permisoConcedido(context)) return
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_DESTINO, destino)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendiente = PendingIntent.getActivity(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, canal)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setContentIntent(pendiente)
            .setAutoCancel(true)
            .setPriority(
                when (canal) {
                    CANAL_ALERTAS -> NotificationCompat.PRIORITY_HIGH
                    CANAL_RECOMENDACIONES -> NotificationCompat.PRIORITY_DEFAULT
                    else -> NotificationCompat.PRIORITY_LOW
                },
            )
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            // permiso revocado entre la comprobación y el envío
        }
    }
}
