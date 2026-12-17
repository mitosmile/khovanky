package app.khovanky

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import app.khovanky.ui.AppViewModel
import app.khovanky.ui.KhovankyRoot

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                KhovankyRoot(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Android only lets the GPS service start while the app is on screen.
        vm.syncService()
    }
}
