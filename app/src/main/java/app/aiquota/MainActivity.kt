package app.aiquota

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.aiquota.refresh.RefreshWorker
import app.aiquota.ui.AiQuotaTheme
import app.aiquota.ui.HomeScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RefreshWorker.schedule(this)
        setContent {
            AiQuotaTheme { HomeScreen() }
        }
    }
}
