package io.github.ctrl0477.habi.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as PhoneSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.ctrl0477.habi.R
import io.github.ctrl0477.habi.reminders.PhoneStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) = TopAppBar(
    title = { Text(title) },
    navigationIcon = {
        IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = "Back") }
    },
    actions = { actions() },
)

/** A warning shown next to the setting it's about, never as a notification. */
@Composable
fun WarningCard(message: String, action: String? = null, onAction: () -> Unit = {}) = Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ),
) {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(painterResource(R.drawable.ic_warning), contentDescription = null)
        Column {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/** Reads the phone's settings, and again whenever the user comes back from changing them. */
@Composable
fun rememberPhoneStatus(): Pair<PhoneStatus, () -> Unit> {
    val context = LocalContext.current
    var status by remember { mutableStateOf(PhoneStatus.read(context)) }
    val refresh = { status = PhoneStatus.read(context) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    return status to refresh
}

@Composable
fun NotificationWarning(status: PhoneStatus, onChange: () -> Unit) {
    if (status.notifications) return
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        // Android stops showing its question after two refusals, so its settings page is the way back.
        if (granted.values.any { !it }) context.openNotificationSettings()
        onChange()
    }
    WarningCard("Habi can't remind you while its notifications are off.", "Turn on notifications") {
        ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) context.openNotificationSettings()
    }
}

/** Shows the first thing that stops Habi from knowing where the phone is, so there's one step at a time. */
@Composable
fun LocationWarnings(status: PhoneStatus, onChange: () -> Unit) {
    val context = LocalContext.current
    val askPrecise = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] != true) context.openAppSettings()
        onChange()
    }
    // Android opens its own settings page for this one.
    val askBackground = rememberLauncherForActivityResult(RequestMultiplePermissions()) { onChange() }
    when {
        !status.preciseLocation -> WarningCard(
            "Habi can't tell when you're home without precise location access. Your location never leaves this phone.",
            "Allow location",
        ) {
            askPrecise.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
        !status.backgroundLocation -> WarningCard(
            "Reminders arrive while Habi is closed, so it needs location access then too. Choose \u201cAllow all the time\u201d on the next screen.",
            "Open the setting",
        ) { askBackground.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) }
        !status.locationOn -> WarningCard(
            "Location is turned off on this phone, so Habi can't tell when you're home.",
            "Open location settings",
        ) { context.openLocationSettings() }
        !status.networkLocationOn -> WarningCard(
            "Your phone is using only GPS, which often fails indoors, so Habi may not notice you're home. " +
                "Turning on network location helps. Your phone, not Habi, then looks up nearby Wi-Fi networks online.",
            "Open location settings",
        ) { context.openLocationSettings() }
    }
}

private fun Context.openAppSettings() = startActivity(
    Intent(PhoneSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
)

private fun Context.openNotificationSettings() = startActivity(
    Intent(PhoneSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(PhoneSettings.EXTRA_APP_PACKAGE, packageName),
)

private fun Context.openLocationSettings() = startActivity(Intent(PhoneSettings.ACTION_LOCATION_SOURCE_SETTINGS))
