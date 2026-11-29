package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.domain.GeoDistanceUtils
import com.example.model.GeoPoint
import com.example.model.ScooterProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ScooterLegRoute(
    val path: List<GeoPoint>,
    val distanceKm: Double,
    val durationMinutes: Int,
    val isOfflineEstimate: Boolean,
    val snappedOrigin: SnappedRoadPoint? = null
)

data class SnappedRoadPoint(
    val point: GeoPoint,
    val distanceMeters: Double,
    val roadName: String? = null
)

/**
 * Real street & bike-path scooter routing using keyless OpenStreetMap OSRM Bicycle/Foot APIs
 * with fast in-memory caching. Never draws crow-flies straight lines across buildings.
 */
class ScooterBikeRoutingRepository(
    private val context: Context
) {
    companion object {
        private const val TAG = "ScooterRouting"
        /** Max distance in meters to snap a tapped map pin onto a drivable road / bikeway. */
        const val MAX_SNAP_RADIUS_METERS = 250.0
    }

    init {
        TlsSecurityProviderManager.install(context)
    }

    private val client by lazy {
        TlsSecurityProviderManager.install(context)
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .connectionSpecs(
                listOf(
                    ConnectionSpec.MODERN_TLS,
                    ConnectionSpec.COMPATIBLE_TLS,
                    ConnectionSpec.CLEARTEXT
                )
            )
            .build()
    }

    // Client for interactive snap-to-road lookups (with generous timeouts for older devices)
    private val nearestClient by lazy {
        TlsSecurityProviderManager.install(context)
        OkHttpClient.Builder()
            .connectTimeout(5000, TimeUnit.MILLISECONDS)
            .readTimeout(6000, TimeUnit.MILLISECONDS)
            .callTimeout(8000, TimeUnit.MILLISECONDS)
            .connectionSpecs(
                listOf(
                    ConnectionSpec.MODERN_TLS,
                    ConnectionSpec.COMPATIBLE_TLS,
                    ConnectionSpec.CLEARTEXT
                )
            )
            .build()
    }

    // Keyless OSM street/bike routing servers:
    // 1. FOSSGIS bike routing (primary)
    // 2. OSRM project demo car/driving routing (worldwide global coverage fallback, exact OSM road network)
    // 3. FOSSGIS foot routing (paths & pedestrian ways)
    // 4. FOSSGIS car routing (road network fallback)
    private val routeUrlTemplates = listOf(
        "https://routing.openstreetmap.de/routed-bike/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
        "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
        "https://routing.openstreetmap.de/routed-foot/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
        "https://routing.openstreetmap.de/routed-car/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson"
    )

    // Matching OSRM nearest endpoints for snap-to-road
    private val nearestUrlTemplates = listOf(
        "https://routing.openstreetmap.de/routed-bike/nearest/v1/driving/%.6f,%.6f?number=1",
        "https://router.project-osrm.org/nearest/v1/driving/%.6f,%.6f?number=1",
        "https://routing.openstreetmap.de/routed-foot/nearest/v1/driving/%.6f,%.6f?number=1"
    )

    private data class CachedGeometry(
        val path: List<GeoPoint>,
        val distanceKm: Double,
        val snappedOrigin: SnappedRoadPoint? = null
    )

    private val routeCache = ConcurrentHashMap<String, CachedGeometry>()
    private val nearestCache = ConcurrentHashMap<String, SnappedRoadPoint>()

    /**
     * Queries the nearest drivable bike/scooter road point via OSRM `/nearest`.
     * Returns `null` if offline, on network/timeout errors, or if the closest road
     * exceeds [maxRadiusMeters] (e.g. deep inside lakes or remote wilderness).
     */
    suspend fun snapToNearestRoad(
        point: GeoPoint,
        maxRadiusMeters: Double = MAX_SNAP_RADIUS_METERS
    ): SnappedRoadPoint? = withContext(Dispatchers.IO) {
        val cacheKey = String.format(Locale.US, "%.5f,%.5f", point.latitude, point.longitude)
        nearestCache[cacheKey]?.let { cached ->
            return@withContext if (cached.distanceMeters <= maxRadiusMeters) cached else null
        }

        if (!NetworkConnectivityHelper.isOnline(context)) {
            Log.w(TAG, "snapToNearestRoad: device offline according to NetworkConnectivityHelper for point $point")
            return@withContext null
        }

        for (template in nearestUrlTemplates) {
            val url = String.format(Locale.US, template, point.longitude, point.latitude)
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "LetzteMeile-Android/0.4 (E-Scooter Snap-to-Road)")
                    .header("Accept", "application/json")
                    .build()

                nearestClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "snapToNearestRoad HTTP ${resp.code} (${resp.message}) for $url")
                        return@use
                    }
                    val body = resp.body?.string()
                    if (body == null) {
                        Log.w(TAG, "snapToNearestRoad null body for $url")
                        return@use
                    }
                    val parsed = parseOsrmNearestResponse(body, point)
                    if (parsed == null) {
                        Log.w(TAG, "snapToNearestRoad parse failed for $url: ${body.take(150)}")
                        return@use
                    }

                    if (nearestCache.size > 300) {
                        nearestCache.clear()
                    }
                    nearestCache[cacheKey] = parsed

                    Log.i(TAG, "snapToNearestRoad SUCCESS: snapped to '${parsed.roadName}' at ${parsed.point} (dist=${parsed.distanceMeters.toInt()}m)")
                    return@withContext if (parsed.distanceMeters <= maxRadiusMeters) parsed else null
                }
            } catch (e: Exception) {
                Log.w(TAG, "snapToNearestRoad exception for $url: ${e.message}")
            }
        }

        Log.w(TAG, "snapToNearestRoad: all nearest endpoints failed for $point")
        null
    }

    private fun parseOsrmNearestResponse(
        rawJson: String,
        originalPoint: GeoPoint
    ): SnappedRoadPoint? {
        return try {
            val root = JSONObject(rawJson)
            if (!root.optString("code").equals("Ok", ignoreCase = true)) return null
            val waypoints = root.optJSONArray("waypoints") ?: return null
            if (waypoints.length() == 0) return null
            val wp0 = waypoints.optJSONObject(0) ?: return null
            val location = wp0.optJSONArray("location") ?: return null
            if (location.length() < 2) return null

            val lon = location.optDouble(0, Double.NaN)
            val lat = location.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return null

            val snappedPoint = GeoPoint(lat, lon)
            val haversineMeters = GeoDistanceUtils.haversineKm(originalPoint, snappedPoint) * 1000.0
            val roadName = wp0.optString("name", "").trim().takeIf { it.isNotBlank() }

            SnappedRoadPoint(
                point = snappedPoint,
                distanceMeters = haversineMeters,
                roadName = roadName
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun routeScooterLeg(
        from: GeoPoint,
        to: GeoPoint,
        profile: ScooterProfile
    ): ScooterLegRoute = withContext(Dispatchers.IO) {
        val airKm = GeoDistanceUtils.haversineKm(from, to)

        // Very short distance (< 45m): no API call needed, direct path is exact
        if (airKm < 0.045) {
            return@withContext ScooterLegRoute(
                path = listOf(from, to),
                distanceKm = airKm,
                durationMinutes = 1,
                isOfflineEstimate = false,
                snappedOrigin = SnappedRoadPoint(from, 0.0, null)
            )
        }

        val cacheKey = String.format(
            Locale.US,
            "%.5f,%.5f->%.5f,%.5f",
            from.latitude,
            from.longitude,
            to.latitude,
            to.longitude
        )

        // 1. Instant cache hit (works offline too!)
        routeCache[cacheKey]?.let { cached ->
            return@withContext ScooterLegRoute(
                path = cached.path,
                distanceKm = cached.distanceKm,
                durationMinutes = GeoDistanceUtils.estimateScooterMinutes(cached.distanceKm, profile),
                isOfflineEstimate = false,
                snappedOrigin = cached.snappedOrigin
            )
        }

        // 2. If offline, fall back immediately without waiting for network timeout
        if (!NetworkConnectivityHelper.isOnline(context)) {
            Log.w(TAG, "routeScooterLeg offline: NetworkConnectivityHelper reports offline for $from -> $to")
            return@withContext buildOfflineFallback(from, to, airKm, profile)
        }

        // 3. Query real OSM Bicycle street/bike-path routing API
        for (template in routeUrlTemplates) {
            val url = String.format(
                Locale.US,
                template,
                from.longitude,
                from.latitude,
                to.longitude,
                to.latitude
            )
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "LetzteMeile-Android/0.4 (E-Scooter Bike Routing)")
                    .header("Accept", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "routeScooterLeg HTTP ${resp.code} (${resp.message}) for $url")
                        return@use
                    }
                    val body = resp.body?.string()
                    if (body == null) {
                        Log.w(TAG, "routeScooterLeg empty body for $url")
                        return@use
                    }
                    val parsed = parseOsrmResponse(body)
                    if (parsed == null) {
                        Log.w(TAG, "routeScooterLeg parse failed for $url: ${body.take(200)}")
                        return@use
                    }

                    if (routeCache.size > 300) {
                        routeCache.clear()
                    }
                    routeCache[cacheKey] = parsed

                    Log.i(
                        TAG,
                        "routeScooterLeg SUCCESS: ${String.format(Locale.US, "%.2f", parsed.distanceKm)}km, ${parsed.path.size} pts, snappedOrigin: ${parsed.snappedOrigin?.roadName ?: "point"} (${parsed.snappedOrigin?.distanceMeters?.toInt()}m)"
                    )
                    return@withContext ScooterLegRoute(
                        path = parsed.path,
                        distanceKm = parsed.distanceKm,
                        durationMinutes = GeoDistanceUtils.estimateScooterMinutes(parsed.distanceKm, profile),
                        isOfflineEstimate = false,
                        snappedOrigin = parsed.snappedOrigin
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "routeScooterLeg exception for $url: ${e.message}")
            }
        }

        // 4. Automatic offline fallback (never fails!)
        Log.w(TAG, "routeScooterLeg: ALL endpoints failed for $from -> $to, falling back to offline estimate")
        buildOfflineFallback(from, to, airKm, profile)
    }

    private fun buildOfflineFallback(
        from: GeoPoint,
        to: GeoPoint,
        airKm: Double,
        profile: ScooterProfile
    ): ScooterLegRoute {
        val estimatedKm = airKm * GeoDistanceUtils.SCOOTER_DETOUR_FACTOR
        return ScooterLegRoute(
            // Never return a fake 2-point straight-line Luftlinie across buildings
            path = emptyList(),
            distanceKm = estimatedKm,
            durationMinutes = GeoDistanceUtils.estimateScooterMinutes(estimatedKm, profile),
            isOfflineEstimate = true,
            snappedOrigin = null
        )
    }

    private fun parseOsrmResponse(rawJson: String): CachedGeometry? {
        return try {
            val root = JSONObject(rawJson)
            if (!root.optString("code").equals("Ok", ignoreCase = true)) return null
            val routes = root.optJSONArray("routes") ?: return null
            if (routes.length() == 0) return null
            val route0 = routes.optJSONObject(0) ?: return null
            val distanceMeters = route0.optDouble("distance", Double.NaN)
            if (distanceMeters.isNaN() || distanceMeters < 0.0) return null

            val geom = route0.optJSONObject("geometry") ?: return null
            val coords = geom.optJSONArray("coordinates") ?: return null
            if (coords.length() < 2) return null

            val points = ArrayList<GeoPoint>(coords.length())
            for (i in 0 until coords.length()) {
                val pair = coords.optJSONArray(i) ?: continue
                if (pair.length() < 2) continue
                val lon = pair.optDouble(0, Double.NaN)
                val lat = pair.optDouble(1, Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    points.add(GeoPoint(lat, lon))
                }
            }
            if (points.size < 2) return null

            var snappedOrigin: SnappedRoadPoint? = null
            val waypoints = root.optJSONArray("waypoints")
            if (waypoints != null && waypoints.length() > 0) {
                val wp0 = waypoints.optJSONObject(0)
                val loc = wp0?.optJSONArray("location")
                if (loc != null && loc.length() >= 2) {
                    val wLon = loc.optDouble(0, Double.NaN)
                    val wLat = loc.optDouble(1, Double.NaN)
                    if (!wLon.isNaN() && !wLat.isNaN()) {
                        val wDist = wp0.optDouble("distance", 0.0)
                        val wName = wp0.optString("name", "").trim().takeIf { it.isNotBlank() }
                        snappedOrigin = SnappedRoadPoint(GeoPoint(wLat, wLon), wDist, wName)
                    }
                }
            }
            if (snappedOrigin == null && points.isNotEmpty()) {
                snappedOrigin = SnappedRoadPoint(points.first(), 0.0, null)
            }

            CachedGeometry(
                path = points,
                distanceKm = distanceMeters / 1000.0,
                snappedOrigin = snappedOrigin
            )
        } catch (_: Exception) {
            null
        }
    }
}
