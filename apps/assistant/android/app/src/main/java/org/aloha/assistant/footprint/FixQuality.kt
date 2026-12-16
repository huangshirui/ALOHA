package org.aloha.assistant.footprint

/** Reject invalid/stale fixes, not merely low-accuracy observations. */
internal object FixQuality {
    fun accepts(lat: Double, lon: Double, accuracy: Float, ageNanos: Long): Boolean =
        lat.isFinite() && lat in -90.0..90.0 &&
            lon.isFinite() && lon in -180.0..180.0 &&
            accuracy.isFinite() && accuracy >= 0f &&
            ageNanos in -5_000_000_000L..120_000_000_000L
}
