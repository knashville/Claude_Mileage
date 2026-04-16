package com.mileagetracker.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.mileagetracker.app.MileageTrackerApp
import com.mileagetracker.app.R
import com.mileagetracker.app.databinding.ActivityMainBinding
import com.mileagetracker.app.service.LocationTrackingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var tripAdapter: TripAdapter
    private var isTracking = false

    private val dao by lazy { (application as MileageTrackerApp).database.tripDao() }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true

        if (fineGranted) {
            // Now request background location separately (Android 11+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requestBackgroundLocation()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                requestBackgroundLocationQ()
            } else {
                requestNotificationPermission()
            }
        } else {
            Toast.makeText(this, "Location permission is required for mileage tracking", Toast.LENGTH_LONG).show()
        }
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            requestNotificationPermission()
        } else {
            // Can still work in foreground, just warn
            Toast.makeText(this, "Background location helps track trips automatically", Toast.LENGTH_LONG).show()
            requestNotificationPermission()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "Notifications help you see active trip info", Toast.LENGTH_SHORT).show()
        }
        startTrackingService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRecyclerView()
        setupObservers()
        setupClickListeners()
        checkPermissionsAndStart()
    }

    private fun setupRecyclerView() {
        tripAdapter = TripAdapter { trip ->
            // Long press to delete
            AlertDialog.Builder(this)
                .setTitle("Delete Trip")
                .setMessage("Delete this trip (%.1f mi)?".format(trip.distanceMiles))
                .setPositiveButton("Delete") { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            dao.deleteTrip(trip.id)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.tripsRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = tripAdapter
        }
    }

    private fun setupObservers() {
        dao.getCompletedTripsLive().observe(this) { trips ->
            tripAdapter.submitList(trips)
            binding.emptyView.visibility = if (trips.isEmpty()) View.VISIBLE else View.GONE
            binding.tripsRecyclerView.visibility = if (trips.isEmpty()) View.GONE else View.VISIBLE
        }

        dao.getTotalDistanceLive().observe(this) { totalMeters ->
            val miles = (totalMeters ?: 0.0) * 0.000621371
            binding.totalMileage.text = "%.1f mi".format(miles)
        }

        dao.getTripCountLive().observe(this) { count ->
            binding.tripCount.text = "$count trips"
        }

        // Show current month mileage
        val startOfMonth = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        dao.getDistanceSinceLive(startOfMonth).observe(this) { meters ->
            val miles = (meters ?: 0.0) * 0.000621371
            binding.monthMileage.text = "%.1f mi this month".format(miles)
        }

        dao.getActiveTripLive().observe(this) { activeTrip ->
            if (activeTrip != null) {
                binding.activeTripCard.visibility = View.VISIBLE
                val miles = activeTrip.distanceMiles
                binding.activeTripDistance.text = "%.1f mi".format(miles)
                val durationMin = activeTrip.durationMillis / 60_000
                binding.activeTripDuration.text = "${durationMin} min"
            } else {
                binding.activeTripCard.visibility = View.GONE
            }
        }
    }

    private fun setupClickListeners() {
        binding.trackingToggle.setOnClickListener {
            if (isTracking) {
                stopTrackingService()
            } else {
                checkPermissionsAndStart()
            }
        }
    }

    private fun checkPermissionsAndStart() {
        when {
            hasAllPermissions() -> startTrackingService()
            hasForegroundLocationPermission() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    requestBackgroundLocation()
                } else {
                    requestNotificationPermission()
                }
            }
            else -> requestLocationPermissions()
        }
    }

    private fun hasAllPermissions(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val foregroundOk = fine == PackageManager.PERMISSION_GRANTED

        if (!foregroundOk) return false

        // Background location is nice-to-have, not required
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bg = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            // We'll still start even without background permission, so just check foreground
        }

        return true
    }

    private fun hasForegroundLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestLocationPermissions() {
        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    private fun requestBackgroundLocationQ() {
        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AlertDialog.Builder(this)
                .setTitle("Background Location")
                .setMessage("To automatically track trips, please select \"Allow all the time\" for location access in the next screen.")
                .setPositiveButton("Open Settings") { _, _ ->
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                }
                .setNegativeButton("Skip") { _, _ ->
                    requestNotificationPermission()
                }
                .show()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startTrackingService()
        }
    }

    private fun startTrackingService() {
        val intent = Intent(this, LocationTrackingService::class.java).apply {
            action = LocationTrackingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        isTracking = true
        updateTrackingUI()
    }

    private fun stopTrackingService() {
        val intent = Intent(this, LocationTrackingService::class.java).apply {
            action = LocationTrackingService.ACTION_STOP
        }
        startService(intent)
        isTracking = false
        updateTrackingUI()
    }

    private fun updateTrackingUI() {
        if (isTracking) {
            binding.trackingToggle.text = getString(R.string.stop_tracking)
            binding.trackingToggle.setBackgroundColor(getColor(R.color.stop_red))
            binding.trackingStatus.text = getString(R.string.status_tracking)
            binding.trackingStatus.setTextColor(getColor(R.color.tracking_green))
            binding.statusDot.setColorFilter(getColor(R.color.tracking_green))
        } else {
            binding.trackingToggle.text = getString(R.string.start_tracking)
            binding.trackingToggle.setBackgroundColor(getColor(R.color.primary))
            binding.trackingStatus.text = getString(R.string.status_stopped)
            binding.trackingStatus.setTextColor(getColor(R.color.text_secondary))
            binding.statusDot.setColorFilter(getColor(R.color.text_secondary))
        }
    }
}
