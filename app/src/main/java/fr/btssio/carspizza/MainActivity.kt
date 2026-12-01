package fr.btssio.carspizza

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import fr.btssio.carspizza.ui.CarsPizzaTheme
import fr.btssio.carspizza.ui.HandsFreeScreen
import fr.btssio.carspizza.ui.HandsFreeViewModel

/**
 * Appli mains libres : l'écran reste allumé, en plein écran, et ne réagit à aucun toucher.
 * Le micro s'ouvre dès que l'appli est devant et se referme quand elle passe en arrière-plan.
 */
class MainActivity : ComponentActivity() {
    private val viewModel: HandsFreeViewModel by viewModels()

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.onMicPermission(granted, asked = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Écran allumé en permanence, même verrouillé : l'employé ne le touche jamais.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        enableEdgeToEdge()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            CarsPizzaTheme {
                HandsFreeScreen(viewModel)
            }
        }

        // Seule demande inévitable : l'autorisation du micro, une seule fois (ou à l'avance :
        // adb shell pm grant fr.btssio.carspizza android.permission.RECORD_AUDIO).
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        viewModel.onMicPermission(granted)
        if (!granted) micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForeground()
    }

    override fun onStop() {
        viewModel.onBackground()
        super.onStop()
    }
}
