package io.github.ctrl0477.habi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ctrl0477.habi.BuildConfig
import io.github.ctrl0477.habi.HabiApplication
import io.github.ctrl0477.habi.domain.Fix
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.PlaceRules
import io.github.ctrl0477.habi.domain.PlaceState
import java.time.Instant
import kotlinx.coroutines.launch

private const val DEFAULT_RADIUS_METERS = 150
private val RADIUS_CHOICES = listOf(100, 150, 250, 500)

/** A rougher position than this would put home in the wrong place. */
private const val HOME_ACCURACY_METERS = 100

@Composable
fun SettingsScreen(app: HabiApplication, onBack: () -> Unit) {
    val places by app.store.places.collectAsStateWithLifecycle(null)
    val home = places?.find { it.id == Place.HOME_ID }
    val (status, refreshStatus) = rememberPhoneStatus()
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun locate(use: suspend (Fix) -> String) {
        scope.launch {
            searching = true
            message = "Finding your position. This can take up to 45 seconds."
            val fix = app.locationReader.read()
            message = if (fix == null) "No position found. Try again near a window or outside." else use(fix)
            searching = false
        }
    }

    Scaffold(topBar = { BackBar("Settings", onBack) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NotificationWarning(status, refreshStatus)
            Text("Home", style = MaterialTheme.typography.titleMedium)
            Text(
                if (home == null) "Stand at home and save your position here. Reminders can then wait until you're home."
                else "Your home position is saved on this phone only.",
            )
            LocationWarnings(status, refreshStatus)
            Button(
                enabled = status.preciseLocation && status.locationOn && !searching,
                onClick = {
                    locate { fix ->
                        if (fix.accuracyMeters > HOME_ACCURACY_METERS) {
                            "That position could be ${fix.accuracyMeters.toInt()} m off, so it wasn't saved. Try again near a window or outside."
                        } else {
                            val radius = home?.radiusMeters ?: DEFAULT_RADIUS_METERS
                            app.engine.savePlace(Place(Place.HOME_ID, "Home", fix.latitude, fix.longitude, radius))
                            "Home saved, accurate to ${fix.accuracyMeters.toInt()} m."
                        }
                    }
                },
            ) { Text(if (home == null) "I'm home now, save this place" else "Replace with where I am now") }

            if (home != null) {
                Text("How close counts as home")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (radius in RADIUS_CHOICES) {
                        FilterChip(
                            selected = home.radiusMeters == radius,
                            onClick = { app.scope.launch { app.engine.savePlace(home.copy(radiusMeters = radius)) } },
                            label = { Text("$radius m") },
                        )
                    }
                }
                OutlinedButton(
                    enabled = status.preciseLocation && status.locationOn && !searching,
                    onClick = {
                        locate { fix ->
                            val check = PlaceRules.check(home, fix, null, Instant.now())
                            val accuracy = "accurate to ${fix.accuracyMeters.toInt()} m"
                            when (check.state) {
                                PlaceState.INSIDE -> "You're home ($accuracy)."
                                PlaceState.OUTSIDE -> "You're ${check.distanceMeters?.toInt()} m from home ($accuracy)."
                                PlaceState.UNKNOWN -> "Habi can't tell, because the position is too rough ($accuracy)."
                            }
                        }
                    },
                ) { Text("Check whether I'm home") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            HorizontalDivider()
            Text("About", style = MaterialTheme.typography.titleMedium)
            Text("Habi ${BuildConfig.VERSION_NAME}. Habi has no internet access, so nothing you enter can leave this phone.")
        }
    }
}
