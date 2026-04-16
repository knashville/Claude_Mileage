package com.mileagetracker.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.mileagetracker.app.data.AppDatabase

class MileageTrackerApp : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        val trackingChannel = NotificationChannel(
            TRACKING_CHANNEL_ID,
            "Trip Tracking",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows when mileage tracking is active"
            setShowBadge(false)
        }

        val tripChannel = NotificationChannel(
            TRIP_CHANNEL_ID,
            "Trip Alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifications about completed trips"
        }

        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(trackingChannel)
        notificationManager.createNotificationChannel(tripChannel)
    }

    companion object {
        const val TRACKING_CHANNEL_ID = "tracking_channel"
        const val TRIP_CHANNEL_ID = "trip_channel"
    }
}
