package cl.rico.app

import android.app.Application
import cl.rico.app.trabajo.Notificaciones
import cl.rico.app.trabajo.Programador

class RicoApp : Application() {
    lateinit var contenedor: Contenedor
        private set

    override fun onCreate() {
        super.onCreate()
        contenedor = Contenedor(this)
        Notificaciones.crearCanales(this)
        Programador.reprogramar(this)
    }
}
