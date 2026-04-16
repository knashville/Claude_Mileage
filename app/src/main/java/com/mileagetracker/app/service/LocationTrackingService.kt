package com.mileagetracker.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.location.Location
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.mileagetracker.app.MileageTrackerApp
import com.mileagetracker.app.R
import com.mileagetracker.app.data.LocationPoint
import com.mileagetracker.app.data.Trip
import com.mileagetracker.app.data.TripDao
import com.mileagetracker.app.ui.MainActivity
import com.mileagetracker.app.util.DistanceCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LocationTrackingService : Service() {

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var dao: TripDao

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastLocation: Location? = null
    private var currentTripId: Long? = null
    private var accumulatedDistance: Double = 0.0
    private var lastMovementTime: Long = 0L
    private var tripStartPending = false

    // Consecutive stationary readings needed to end a trip
    private var stationaryCount = 0

    companion object {
        private const val TAG = "LocationTrackingSvc"
        const val NOTIFICATION_ID = 1
        const val ACTION_START = "com.mileagetracker.START_TRACKING"
        const val ACTION_STOP = "com.mileagetracker.STOP_TRACKING"

        // Speed threshold to detect driving (m/s) — ~5 mph / ~8 km/h
        private const val DRIVING_SPEED_THRESHOLD = 2.2f

        // Minimum accuracy to accept a GPS reading (meters)
        private const val MIN_ACCURACY = 50f

        // Number of stationary readings before ending a trip (~2 min at 5s intervals)
        private const val STATIONARY_COUNT_THRESHOLD = 24

        // Minimum distance for a valid trip (meters) — ~0.1 miles
        private const val MIN_TRIP_DISTANCE = 160.0

        // Location update interval
        private const val UPDATE_INTERVAL_MS = 5_000L
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        dao = (application as MileageTrackerApp).database.tripDao()
        createLocationCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTracking()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIFICATION_ID, buildNotification("Monitoring for trips..."))
                acquireWakeLock()
                startLocationUpdates()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        fusedLocationClient.removeLocationUpdates(locationCallback)
        releaseWakeLock()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "MileageTracker::LocationTracking"
            ).apply {
                acquire(12 * 60 * 60 * 1000L) // 12 hour max
            }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null
    }

    private fun createLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (location in result.locations) {
                    processLocation(location)
                }
            }
        }
    }

    @Suppress("MissingPermission")
    private fun startLocationUpdates() {
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
            .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 2)
            .setWaitForAccurateLocation(false)
            .build()

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission not granted", e)
            stopSelf()
        }
    }

    private fun processLocation(location: Location) {
        // Skip inaccurate readings
        if (location.accuracy > MIN_ACCURACY) return

        val speed = if (location.hasSpeed()) location.speed else 0f
        val now = System.currentTimeMillis()

        if (currentTripId != null) {
            // We're in an active trip
            handleActiveTrip(location, speed, now)
        } else {
            // Waiting for a trip to start
            handleIdleState(location, speed, now)
        }

        lastLocation = location
    }

    private fun handleIdleState(location: Location, speed: Float, now: Long) {
        if (speed >= DRIVING_SPEED_THRESHOLD) {
            if (!tripStartPending) {
                tripStartPending = true
                lastMovementTime = now
            } else if (now - lastMovementTime > 3_000) {
                // Sustained movement for 3+ seconds — start a trip
                startNewTrip(location, now)
                tripStartPending = false
            }
        } else {
            tripStartPending = false
        }
    }

    private fun handleActiveTrip(location: Location, speed: Float, now: Long) {
        val tripId = currentTripId ?: return
        val prev = lastLocation

        // Record the location point
        serviceScope.launch {
            dao.insertLocationPoint(
                LocationPoint(
                    tripId = tripId,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    speedMps = speed,
                    accuracy = location.accuracy,
                    timestampMillis = now
                )
            )
        }

        // Accumulate distance
        if (prev != null) {
            val dist = DistanceCalculator.distanceMeters(
                prev.latitude, prev.longitude,
                location.latitude, location.longitude
            )
            // Only accumulate if the distance is plausible (< 500m per reading at 5s interval)
            if (dist < 500) {
                accumulatedDistance += dist
            }
        }

        // Check if stationary
        if (speed < DRIVING_SPEED_THRESHOLD) {
            stationaryCount++
            if (stationaryCount >= STATIONARY_COUNT_THRESHOLD) {
                endCurrentTrip(location, now)
            }
        } else {
            stationaryCount = 0
            lastMovementTime = now
        }

        // Update notification with live distance
        val miles = accumulatedDistance * 0.000621371
        updateNotification("Tracking trip: %.1f mi".format(miles))

        // Periodically persist the distance
        if (stationaryCount % 6 == 0) {
            serviceScope.launch {
                dao.getActiveTrip()?.let { trip ->
                    dao.updateTrip(trip.copy(distanceMeters = accumulatedDistance))
                }
            }
        }
    }

    private fun startNewTrip(location: Location, now: Long) {
        Log.i(TAG, "Starting new trip at ${location.latitude}, ${location.longitude}")
        accumulatedDistance = 0.0
        stationaryCount = 0

        serviceScope.launch {
            // End any orphaned active trips
            dao.getActiveTrip()?.let { orphan ->
                dao.updateTrip(orphan.copy(
                    isActive = false,
                    endTimeMillis = now
                ))
            }

            val trip = Trip(
                startTimeMillis = now,
                startLatitude = location.latitude,
                startLongitude = location.longitude,
                isActive = true
            )
            currentTripId = dao.insertTrip(trip)

            dao.insertLocationPoint(
                LocationPoint(
                    tripId = currentTripId!!,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    speedMps = location.speed,
                    accuracy = location.accuracy,
                    timestampMillis = now
                )
            )
        }

        updateNotification("Trip started — tracking mileage...")
    }

    private fun endCurrentTrip(location: Location, now: Long) {
        val tripId = currentTripId ?: return
        Log.i(TAG, "Ending trip $tripId — distance: %.1f m".format(accumulatedDistance))

        serviceScope.launch {
            val trip = dao.getActiveTrip()
            if (trip != null) {
                if (accumulatedDistance < MIN_TRIP_DISTANCE) {
                    // Too short — probably not a real trip, delete it
                    dao.deleteTrip(trip.id)
                    Log.i(TAG, "Trip too short (${accumulatedDistance}m), discarded")
                } else {
                    dao.updateTrip(
                        trip.copy(
                            endTimeMillis = now,
                            endLatitude = location.latitude,
                            endLongitude = location.longitude,
                            distanceMeters = accumulatedDistance,
                            isActive = false
                        )
                    )
                }
            }
        }

        currentTripId = null
        accumulatedDistance = 0.0
        stationaryCount = 0
        updateNotification("Monitoring for trips...")
    }

    private fun stopTracking() {
        // End any active trip before stopping
        val now = System.currentTimeMillis()
        lastLocation?.let { endCurrentTrip(it, now) }

        fusedLocationClient.removeLocationUpdates(locationCallback)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(text: String): Notification {
        val activityIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, LocationTrackingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, MileageTrackerApp.TRACKING_CHANNEL_ID)
            .setContentTitle("Mileage Tracker")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_car)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_stop, "Stop", stopPendingIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = buildNotification(text)
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }
}
