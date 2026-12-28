package io.github.ctrl0477.habi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.ctrl0477.habi.reminders.Trigger
import io.github.ctrl0477.habi.ui.HabiApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { HabiApp(habi) }
    }

    override fun onStart() {
        super.onStart()
        habi.isVisible = true
        habi.scope.launch { habi.engine.sync(Trigger.APP_OPENED) }
    }

    override fun onStop() {
        habi.isVisible = false
        super.onStop()
    }
}
