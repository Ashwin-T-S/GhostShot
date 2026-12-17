package com.ghostshot.app.data

import java.util.concurrent.TimeUnit

enum class DurationUnit(val labelSingular: String, val labelPlural: String) {
    MINUTES("minute", "minutes"),
    HOURS("hour", "hours"),
    DAYS("day", "days");

    fun formatLabel(value: Int): String = if (value == 1) labelSingular else labelPlural

    fun toMillis(value: Int): Long = when (this) {
        MINUTES -> TimeUnit.MINUTES.toMillis(value.toLong())
        HOURS -> TimeUnit.HOURS.toMillis(value.toLong())
        DAYS -> TimeUnit.DAYS.toMillis(value.toLong())
    }
}

/**
 * Represents one quick-action timer slot shown on the screenshot pop-up.
 * Up to 6 slots can be configured; 1 to 6 slots may be enabled at a time.
 */
data class TimerPreset(
    val id: Int,
    val value: Int,
    val unit: DurationUnit,
    val enabled: Boolean
) {
    val shortLabel: String
        get() = "$value ${unit.formatLabel(value)}"

    val durationMillis: Long
        get() = unit.toMillis(value)

    companion object {
        const val MAX_SLOTS = 6

        val DEFAULTS: List<TimerPreset> = listOf(
            TimerPreset(id = 0, value = 45, unit = DurationUnit.MINUTES, enabled = true),
            TimerPreset(id = 1, value = 5, unit = DurationUnit.HOURS, enabled = true),
            TimerPreset(id = 2, value = 1, unit = DurationUnit.DAYS, enabled = true),
            TimerPreset(id = 3, value = 3, unit = DurationUnit.DAYS, enabled = true),
            TimerPreset(id = 4, value = 15, unit = DurationUnit.MINUTES, enabled = false),
            TimerPreset(id = 5, value = 7, unit = DurationUnit.DAYS, enabled = false)
        )
    }
}
