package io.github.ctrl0477.habi.reminders

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import io.github.ctrl0477.habi.domain.Fix
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.habi
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Asks Android for the phone's current position, once. */
class LocationReader(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    /** Returns early with a good position, or the best rough one when time runs out. */
    @SuppressLint("MissingPermission") // Callers check first, and a permission lost since then is caught.
    suspend fun read(): Fix? {
        val providers = PROVIDERS.filter { it in manager.allProviders && manager.isProviderEnabled(it) }
        if (providers.isEmpty()) return null

        val cancel = CancellationSignal()
        val answers = Channel<Location?>(Channel.UNLIMITED)
        var best: Location? = null
        try {
            val request = LocationRequest.Builder(0)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                .setDurationMillis(TIMEOUT.toMillis())
                .build()
            for (provider in providers) {
                manager.getCurrentLocation(provider, request, cancel, Runnable::run) { answers.trySend(it) }
            }
            withTimeoutOrNull(TIMEOUT.toMillis()) {
                repeat(providers.size) {
                    val answer = answers.receive()?.takeIf(::isRecent) ?: return@repeat
                    if (best.let { it == null || answer.accuracy < it.accuracy }) best = answer
                    if (answer.accuracy <= GOOD_ACCURACY_METERS) return@withTimeoutOrNull
                }
            }
        } catch (_: SecurityException) {
            return null
        } finally {
            cancel.cancel()
        }
        return best?.let { Fix(it.latitude, it.longitude, it.accuracy) }
    }

    private fun isRecent(location: Location): Boolean {
        val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        return location.hasAccuracy() && age <= Duration.ofMinutes(1).toNanos()
    }

    companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(45)
        private const val GOOD_ACCURACY_METERS = 100f
        private val PROVIDERS = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        )
    }
}

class AndroidLocationWatcher(private val context: Context) : LocationWatcher {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var watched: List<Place>? = null

    override fun startCheck(): String? {
        val status = PhoneStatus.read(context)
        return when {
            !status.preciseLocation -> "Habi doesn't have precise location access."
            !status.backgroundLocation && !context.habi.isVisible -> "Location access isn't set to \u201cAllow all the time\u201d."
            !status.locationOn -> "Location is turned off on this phone."
            else -> try {
                context.startForegroundService(Intent(context, LocationCheckService::class.java))
                null
            } catch (e: IllegalStateException) {
                "Android didn't let the check start (${e.javaClass.simpleName})."
            }
        }
    }

    /**
     * Android may take up to about half an hour to notice an arrival this way,
     * so this only adds to the timed checks.
     */
    @SuppressLint("MissingPermission")
    override fun watch(places: List<Place>) {
        // Adding an alert again makes Android report it again, so only real changes are passed on.
        if (places == watched) return
        val alert = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, HabiReceiver::class.java).setAction(HabiReceiver.ACTION_ARRIVAL),
            // Android adds whether the phone arrived or left, which needs a changeable intent.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        watched = try {
            manager.removeProximityAlert(alert)
            for (place in places) {
                manager.addProximityAlert(place.latitude, place.longitude, place.radiusMeters.toFloat(), -1, alert)
            }
            places
        } catch (_: SecurityException) {
            null
        }
    }
}

/** Runs for the few seconds a location check takes, because Android limits checks made without a service. */
class LocationCheckService : Service() {
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(
                AndroidNotifier.LOCATION_CHECK_ID,
                habi.notifier.locationCheck(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (e: RuntimeException) {
            // Android refuses with either a SecurityException or an IllegalStateException.
            habi.scope.launch {
                habi.engine.onLocation(null, "Android didn't let the check start (${e.javaClass.simpleName}).")
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        running = true

        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "habi:location-check")
        wakeLock.acquire(LocationReader.TIMEOUT.toMillis() + 15_000)
        habi.scope.launch {
            try {
                val fix = try {
                    habi.locationReader.read()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                habi.engine.onLocation(fix, "No position was found.".takeIf { fix == null })
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
}
