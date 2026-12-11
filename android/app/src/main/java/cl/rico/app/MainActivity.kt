package cl.rico.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cl.rico.app.ui.RicoNavegacion
import cl.rico.app.ui.tema.RicoTema

class MainActivity : ComponentActivity() {
    /** Destino pedido por una notificación ("inicio", "ajustes" o "activo/<SIMBOLO>"). */
    private var destino by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) destino = intent?.getStringExtra("destino")
        setContent {
            RicoTema {
                RicoNavegacion(destinoPendiente = destino, alConsumirDestino = { destino = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        destino = intent.getStringExtra("destino")
    }
}
