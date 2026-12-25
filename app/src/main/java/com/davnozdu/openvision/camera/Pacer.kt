package com.davnozdu.openvision.camera

/** Bluetooth delivers frames in bursts. The pacer shows them in the rhythm they were filmed in, waiting only as long as
 * the recent unevenness needs. */
class Pacer {
    private var base = Long.MAX_VALUE
    /** How long frames are held at the moment, at most [LIMIT_US]. */
    var holdUs = 0L
        private set

    /** When to show the frame, on the clock of [arrivedUs]; never before it came. */
    fun showAt(filmedUs: Long, arrivedUs: Long): Long {
        val travel = arrivedUs - filmedUs
        // A new stream, or a pause: the old rhythm says nothing about it.
        if (base == Long.MAX_VALUE || travel - base > RESET_US || base - travel > RESET_US) { base = travel; holdUs = 0 }
        // The fastest frame sets the base; it creeps up, because the clocks of the glasses and the phone drift apart.
        base = minOf(base + DRIFT_US, travel)
        holdUs = maxOf(holdUs - holdUs / 200, minOf(travel - base, LIMIT_US))
        return maxOf(filmedUs + base + holdUs, arrivedUs)
    }

    private companion object {
        const val LIMIT_US = 120_000L
        const val RESET_US = 1_000_000L
        const val DRIFT_US = 5L
    }
}
