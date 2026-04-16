package com.mileagetracker.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.mileagetracker.app.data.Trip
import com.mileagetracker.app.databinding.ItemTripBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class TripAdapter(
    private val onLongClick: (Trip) -> Unit
) : ListAdapter<Trip, TripAdapter.TripViewHolder>(TripDiffCallback()) {

    private val dateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TripViewHolder {
        val binding = ItemTripBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return TripViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TripViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TripViewHolder(
        private val binding: ItemTripBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(trip: Trip) {
            binding.tripDate.text = dateFormat.format(Date(trip.startTimeMillis))

            val startTime = timeFormat.format(Date(trip.startTimeMillis))
            val endTime = trip.endTimeMillis?.let { timeFormat.format(Date(it)) } ?: "..."
            binding.tripTime.text = "$startTime → $endTime"

            binding.tripDistance.text = "%.1f mi".format(trip.distanceMiles)

            val durationMs = trip.durationMillis
            val hours = TimeUnit.MILLISECONDS.toHours(durationMs)
            val minutes = TimeUnit.MILLISECONDS.toMinutes(durationMs) % 60
            binding.tripDuration.text = if (hours > 0) {
                "${hours}h ${minutes}m"
            } else {
                "${minutes}m"
            }

            // Average speed
            val durationHours = durationMs / 3_600_000.0
            if (durationHours > 0) {
                val avgMph = trip.distanceMiles / durationHours
                binding.tripAvgSpeed.text = "%.0f mph avg".format(avgMph)
            } else {
                binding.tripAvgSpeed.text = ""
            }

            binding.root.setOnLongClickListener {
                onLongClick(trip)
                true
            }
        }
    }

    class TripDiffCallback : DiffUtil.ItemCallback<Trip>() {
        override fun areItemsTheSame(oldItem: Trip, newItem: Trip) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Trip, newItem: Trip) = oldItem == newItem
    }
}
