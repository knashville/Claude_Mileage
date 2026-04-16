package com.mileagetracker.app.data

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface TripDao {

    @Insert
    suspend fun insertTrip(trip: Trip): Long

    @Update
    suspend fun updateTrip(trip: Trip)

    @Insert
    suspend fun insertLocationPoint(point: LocationPoint)

    @Query("SELECT * FROM trips WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveTrip(): Trip?

    @Query("SELECT * FROM trips WHERE isActive = 1 LIMIT 1")
    fun getActiveTripLive(): LiveData<Trip?>

    @Query("SELECT * FROM trips WHERE isActive = 0 ORDER BY startTimeMillis DESC")
    fun getCompletedTripsLive(): LiveData<List<Trip>>

    @Query("SELECT * FROM trips ORDER BY startTimeMillis DESC")
    fun getAllTripsLive(): LiveData<List<Trip>>

    @Query("SELECT SUM(distanceMeters) FROM trips WHERE isActive = 0")
    fun getTotalDistanceLive(): LiveData<Double?>

    @Query("SELECT COUNT(*) FROM trips WHERE isActive = 0")
    fun getTripCountLive(): LiveData<Int>

    @Query("SELECT SUM(distanceMeters) FROM trips WHERE isActive = 0 AND startTimeMillis >= :sinceMillis")
    fun getDistanceSinceLive(sinceMillis: Long): LiveData<Double?>

    @Query("DELETE FROM trips WHERE id = :tripId")
    suspend fun deleteTrip(tripId: Long)

    @Query("SELECT * FROM location_points WHERE tripId = :tripId ORDER BY timestampMillis ASC")
    suspend fun getLocationPointsForTrip(tripId: Long): List<LocationPoint>
}
