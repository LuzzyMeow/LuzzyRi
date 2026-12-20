package me.rerere.rikkahub.data.ai.tools.local

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import java.time.Instant
import kotlin.coroutines.resume

internal fun buildLocationTool(context: Context): Tool = Tool(
    name = "get_location",
    description = """
        Get the device's current GPS location: latitude, longitude, accuracy, altitude, speed,
        bearing, provider, timestamp and whether it is live or last known.
        Requires the user to grant precise location permission and enable location services.
        On permission or service errors returns JSON with code NO_PERMISSION or LOCATION_DISABLED.
        Never guess or fabricate coordinates; call this tool when the user asks for current location.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("timeout_seconds", buildJsonObject {
                    put("type", "integer")
                    put("description", "Optional seconds to wait for a fresh GPS fix, 3-30, default 15.")
                })
            }
        )
    },
    execute = { args ->
        val timeoutMs = args.jsonObject["timeout_seconds"]?.jsonPrimitive?.contentOrNull
            ?.toIntOrNull()?.coerceIn(3, 30)?.times(1000L) ?: 15_000L
        listOf(UIMessagePart.Text(readLocation(context, timeoutMs).toString()))
    }
)

private fun hasFineLocation(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private fun hasCoarseLocation(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

internal enum class LocationFailure {
    NO_PERMISSION,
    LOCATION_DISABLED,
    LOCATION_UNAVAILABLE,
}

internal fun locationErrorJson(code: LocationFailure, message: String) = buildJsonObject {
    put("ok", false)
    put("code", code.name)
    put("message", message)
}

@SuppressLint("MissingPermission")
internal fun locationJson(location: Location, source: String) = buildJsonObject {
    put("ok", true)
    put("latitude", location.latitude)
    put("longitude", location.longitude)
    put("accuracy_m", location.accuracy.toDouble())
    put("provider", location.provider.orEmpty())
    put("source", source)
    put("timestamp", Instant.ofEpochMilli(location.time).toString())
    put("age_seconds", ((System.currentTimeMillis() - location.time).coerceAtLeast(0L) / 1000.0))
    if (location.hasAltitude()) put("altitude_m", location.altitude)
    if (location.hasSpeed()) put("speed_mps", location.speed.toDouble())
    if (location.hasBearing()) put("bearing_deg", location.bearing.toDouble())
    if (location.hasVerticalAccuracy()) put("vertical_accuracy_m", location.verticalAccuracyMeters.toDouble())
    if (location.hasSpeedAccuracy()) put("speed_accuracy_mps", location.speedAccuracyMetersPerSecond.toDouble())
    if (location.hasBearingAccuracy()) put("bearing_accuracy_deg", location.bearingAccuracyDegrees.toDouble())
}

private suspend fun readLocation(context: Context, timeoutMs: Long) = runCatching {
    val fine = hasFineLocation(context)
    val coarse = hasCoarseLocation(context)
    if (!fine && !coarse) {
        return@runCatching locationErrorJson(
            LocationFailure.NO_PERMISSION,
            "Location permission is not granted. Ask the user to enable precise location permission in the assistant's local tools settings.",
        )
    }
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ?: return@runCatching locationErrorJson(
            LocationFailure.LOCATION_DISABLED,
            "Location service is unavailable on this device.",
        )

    val gpsEnabled = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
    val networkEnabled = runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
    val providers = buildList {
        if (fine && gpsEnabled) add(LocationManager.GPS_PROVIDER)
        if (networkEnabled) add(LocationManager.NETWORK_PROVIDER)
        if (coarse && gpsEnabled && LocationManager.GPS_PROVIDER !in this) add(LocationManager.GPS_PROVIDER)
    }.distinct()
    if (providers.isEmpty()) {
        return@runCatching locationErrorJson(
            LocationFailure.LOCATION_DISABLED,
            "Location services are disabled. Ask the user to turn on GPS/location in system settings.",
        )
    }

    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    for (provider in providers) {
        val remaining = deadline - SystemClock.elapsedRealtime()
        if (remaining <= 0) break
        currentLocation(manager, context, provider, remaining)?.let { location ->
            return@runCatching locationJson(location, source = "live")
        }
    }

    val lastKnown = providers
        .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
        .sortedWith(compareByDescending<Location> { it.time }.thenBy { it.accuracy })
        .firstOrNull()
    if (lastKnown != null) {
        return@runCatching locationJson(lastKnown, source = "last_known")
    }
    locationErrorJson(
        LocationFailure.LOCATION_UNAVAILABLE,
        "Unable to obtain a location fix. Move to an open area, enable GPS, or try again later.",
    )
}.getOrElse { error ->
    locationErrorJson(
        LocationFailure.LOCATION_UNAVAILABLE,
        "Location lookup failed: ${error.message ?: error.javaClass.simpleName}",
    )
}

private suspend fun currentLocation(
    manager: LocationManager,
    context: Context,
    provider: String,
    timeoutMs: Long,
): Location? {
    return withTimeoutOrNull(timeoutMs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return@withTimeoutOrNull currentLocationModern(manager, context, provider)
        }
        currentLocationLegacy(manager, provider)
    }
}

private suspend fun currentLocationModern(
    manager: LocationManager,
    context: Context,
    provider: String,
): Location? {
    return suspendCancellableCoroutine<Location?> { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        runCatching {
            manager.getCurrentLocation(
                provider,
                signal,
                ContextCompat.getMainExecutor(context),
            ) { location ->
                if (continuation.isActive) continuation.resume(location)
            }
        }.onFailure {
            if (continuation.isActive) continuation.resume(null)
        }
    }
}

/** Android 8–10：getCurrentLocation 仅 API 30 起可用，使用单次更新并确保超时后注销监听。 */
@Suppress("DEPRECATION")
private suspend fun currentLocationLegacy(
    manager: LocationManager,
    provider: String,
): Location? {
    return suspendCancellableCoroutine<Location?> { continuation ->
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                runCatching { manager.removeUpdates(this) }
                if (continuation.isActive) continuation.resume(location)
            }

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) {
                runCatching { manager.removeUpdates(this) }
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        continuation.invokeOnCancellation {
            runCatching { manager.removeUpdates(listener) }
        }
        val started = runCatching {
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        }.isSuccess
        if (!started && continuation.isActive) {
            continuation.resume(null)
        }
    }
}
