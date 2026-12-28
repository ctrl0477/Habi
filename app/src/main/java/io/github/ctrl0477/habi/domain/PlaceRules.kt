package io.github.ctrl0477.habi.domain

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Fix(val latitude: Double, val longitude: Double, val accuracyMeters: Float)

enum class PlaceState { INSIDE, OUTSIDE, UNKNOWN }

/** The latest answer to "is the phone at this place?" */
data class PlaceCheck(
    val placeId: String,
    val state: PlaceState,
    val distanceMeters: Double?,
    val checkedAt: Instant,
    val nextCheckAt: Instant,
    /** How many checks in a row found no usable position, or found that the phone hadn't moved. */
    val repeats: Int = 0,
) {
    fun isFresh(now: Instant) = !checkedAt.isAfter(now) && Duration.between(checkedAt, now) <= PlaceRules.FRESH_FOR
}

/** Decides whether a position counts as being at a place, and how soon to look again. */
object PlaceRules {
    val FRESH_FOR: Duration = Duration.ofMinutes(2)

    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val USABLE_ACCURACY_METERS = 300f
    private const val FAST_TRAVEL_METERS_PER_SECOND = 20
    private const val STILL_WITHIN_METERS = 200
    private const val SOONEST_MINUTES = 3L
    private const val LATEST_MINUTES = 15L

    /** A short stop, such as a traffic jam, shouldn't slow the checks down much. */
    private const val STOPPED_MINUTES = 5L

    /** Android limits alarms to one every nine minutes for a phone lying still. */
    private const val STILL_MINUTES = 10L

    fun check(place: Place, fix: Fix?, previous: PlaceCheck?, now: Instant): PlaceCheck {
        val distance = fix?.let { distanceMeters(it.latitude, it.longitude, place.latitude, place.longitude) }
        val state = when {
            fix == null || distance == null -> PlaceState.UNKNOWN
            distance <= place.radiusMeters && fix.accuracyMeters <= max(place.radiusMeters.toFloat(), USABLE_ACCURACY_METERS) ->
                PlaceState.INSIDE
            // Far enough away that even the worst case is outside.
            distance - fix.accuracyMeters > place.radiusMeters -> PlaceState.OUTSIDE
            else -> PlaceState.UNKNOWN
        }
        val hasNotMoved = state == PlaceState.OUTSIDE &&
            previous?.distanceMeters?.let { abs(it - distance!!) < STILL_WITHIN_METERS } == true
        val repeats = if (state == PlaceState.UNKNOWN || hasNotMoved) (previous?.repeats ?: 0) + 1 else 0
        val wait = when (state) {
            PlaceState.INSIDE -> LATEST_MINUTES
            PlaceState.UNKNOWN -> (repeats * 5L).coerceAtMost(LATEST_MINUTES)
            PlaceState.OUTSIDE -> {
                val travel = ((distance!! - place.radiusMeters) / FAST_TRAVEL_METERS_PER_SECOND / 60).toLong()
                val soonest = when (repeats) {
                    0 -> SOONEST_MINUTES
                    1 -> STOPPED_MINUTES
                    else -> STILL_MINUTES
                }
                travel.coerceIn(soonest, LATEST_MINUTES)
            }
        }
        return PlaceCheck(place.id, state, distance, now, now.plusSeconds(wait * 60), repeats)
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
