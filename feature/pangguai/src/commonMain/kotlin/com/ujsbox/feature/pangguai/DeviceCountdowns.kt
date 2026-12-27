package com.ujsbox.feature.pangguai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlin.math.abs

/** The detail response does not specify the counter unit. Never schedule from a single raw number. */
internal class DeviceCountdowns {
    private data class Sample(val counter: Long, val at: Long)
    private val samples = MutableStateFlow(emptyMap<String, Sample>())

    fun observe(id: String, counter: Long?, now: Long): Long? {
        val previous = samples.getAndUpdate { current ->
            val fresh = current.filterValues { now - it.at in 0..90_000L }
            when {
                counter == null || counter <= 0L -> fresh - id
                else -> fresh + (id to Sample(counter, now))
            }
        }[id] ?: return null
        if (counter == null || counter <= 0L) return null
        val elapsed = now - previous.at
        if (elapsed !in 15_000L..90_000L) return null
        val delta = previous.counter - counter
        return when {
            abs(delta - elapsed) <= 2_000L -> counter
            counter <= 86_400L && abs(delta * 1_000 - elapsed) <= 2_000L -> counter * 1_000L
            else -> null
        }
    }

    companion object {
        /** Only plausible future Unix timestamps; a duration or an expired deadline is not an ETA. */
        fun untilEnd(value: String?, now: Long, alternate: String? = null): Long? =
            futureDuration(value, now) ?: futureDuration(alternate, now)

        private fun futureDuration(value: String?, now: Long): Long? {
            val stamp = value?.trim()?.toLongOrNull() ?: return null
            val millis = when (stamp) {
                in 1_000_000_000L..9_999_999_999L -> stamp * 1_000
                in 1_000_000_000_000L..9_999_999_999_999L -> stamp
                else -> return null
            }
            return (millis - now).takeIf { it in 1L..86_400_000L }
        }
    }
}
