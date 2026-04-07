package ai.openclaw.locationbridge

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocationEngine(private val context: Context) {
    private val locationManager: LocationManager? = context.getSystemService(LocationManager::class.java)

    @SuppressLint("MissingPermission")
    suspend fun acquire(deviceId: String, timeoutMs: Long, precise: Boolean, reason: String): BridgeLocation? = withContext(Dispatchers.Main) {
        val manager = locationManager ?: return@withContext null
        val requestStartedAt = System.currentTimeMillis()
        val preciseFreshCutoffMs = requestStartedAt - 2_000L
        val providers = buildList {
            if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
            if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            if (manager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) add(LocationManager.PASSIVE_PROVIDER)
        }
        if (providers.isEmpty()) return@withContext null

        val samples = mutableListOf<Location>()
        fun addIfValid(location: Location?) {
            if (location == null) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && location.isMock) return
            samples += location
        }

        providers.forEach { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()?.let(::addIfValid)
        }

        val targetAccuracy = if (precise) BuildConfig.DEFAULT_TARGET_ACCURACY_METERS else 50f

        fun isFreshEnough(location: Location): Boolean {
            if (!precise) return true
            val fixTime = location.time
            return fixTime <= 0L || fixTime >= preciseFreshCutoffMs
        }

        fun bestSample(): Location? = samples
            .asSequence()
            .filter(::isFreshEnough)
            .sortedWith(
                compareBy<Location> { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }
                    .thenByDescending { it.time }
                    .thenBy { if (it.provider == LocationManager.GPS_PROVIDER) 0 else 1 }
            )
            .firstOrNull()

        val deferred = CompletableDeferred<Location?>()
        val listener = LocationListener { location ->
            addIfValid(location)
            val best = bestSample()
            if (best != null && (!precise || (best.hasAccuracy() && best.accuracy <= targetAccuracy))) {
                if (!deferred.isCompleted) deferred.complete(best)
            }
        }

        providers.forEach { provider ->
            runCatching {
                manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
        }

        if (!precise) {
            bestSample()?.let {
                if (!deferred.isCompleted) deferred.complete(it)
            }
        }

        val start = System.currentTimeMillis()
        while (!deferred.isCompleted && System.currentTimeMillis() - start < timeoutMs) {
            kotlinx.coroutines.delay(500)
        }
        if (!deferred.isCompleted) {
            deferred.complete(bestSample())
        }

        providers.forEach { provider ->
            runCatching { manager.removeUpdates(listener) }
        }

        deferred.await()?.let { location ->
            BridgeLocation(
                lat = location.latitude,
                lon = location.longitude,
                accuracy = if (location.hasAccuracy()) location.accuracy else null,
                timestamp = if (location.time > 0) location.time else System.currentTimeMillis(),
                deviceId = deviceId,
                provider = location.provider,
                source = if (precise) "native-precise:$reason" else "native-background:$reason",
                isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock else null,
                batteryPct = null,
                speedMps = if (location.hasSpeed()) location.speed else null,
                bearing = if (location.hasBearing()) location.bearing else null,
                altitude = if (location.hasAltitude()) location.altitude else null,
                address = null,
                note = null,
            )
        }
    }
}
