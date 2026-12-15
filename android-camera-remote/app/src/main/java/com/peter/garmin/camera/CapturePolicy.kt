package com.peter.garmin.camera

internal class CommandHistory {
    private val seen = linkedSetOf<Pair<Int, Int>>()
    fun accept(session: Int, id: Int): Boolean {
        if (id <= 0 || !seen.add(session to id)) return false
        if (seen.size > 40) seen.remove(seen.first())
        return true
    }
}

internal object CapturePolicy {
    fun canTrigger(active: Boolean, unlocked: Boolean, target: String?, foreground: String?) =
        active && unlocked && !target.isNullOrBlank() && target == foreground

    fun retryHttp(code: Int) = code == 408 || code == 429 || code in 500..599
}

// Strong change, or two consecutive, similar samples showing a smaller change.
internal class ThumbnailChange(private val baseline: IntArray) {
    private var previous: IntArray? = null

    fun updated(sample: IntArray): Boolean {
        val delta = difference(baseline, sample)
        val last = previous
        previous = if (delta >= 3) sample else null
        return delta >= 11 || (delta >= 3 && last != null && difference(last, sample) <= 2)
    }

    private fun difference(a: IntArray, b: IntArray): Int {
        require(a.isNotEmpty() && a.size == b.size)
        var sum = 0
        for (i in a.indices) {
            for (shift in 0..16 step 8) {
                sum += kotlin.math.abs(((a[i] shr shift) and 255) - ((b[i] shr shift) and 255))
            }
        }
        return sum / (a.size * 3)
    }
}
