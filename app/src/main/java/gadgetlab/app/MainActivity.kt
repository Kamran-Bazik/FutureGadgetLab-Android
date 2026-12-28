package gadgetlab.app

import android.content.ActivityNotFoundException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import gadgetlab.app.ui.LabScreens
import gadgetlab.app.ui.LabTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val lab: Lab get() = (application as LabApp).lab

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LabTheme {
                LabScreens(lab, ::showAndroidQuestion)
            }
        }
    }

    private var inFront = false

    override fun onResume() {
        super.onResume()
        inFront = true
        showAndroidQuestion()
        // Something may have been installed or removed in the meantime.
        lab.scope.launch { lab.readInstalled() }
    }

    override fun onPause() {
        inFront = false
        super.onPause()
    }

    /** Opens Android's own "Install this app?" question. Waits until this screen is in front. */
    private fun showAndroidQuestion() {
        if (!inFront) return
        val ask = lab.androidQuestion ?: return
        lab.androidQuestion = null
        try {
            startActivity(ask)
        } catch (e: ActivityNotFoundException) {
            lab.tell("Android's installer could not be opened.")
        }
    }
}
