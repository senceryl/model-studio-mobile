package com.modelstudio.mobile.engine

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure-JVM 5-field POSIX cron parser and next-trigger evaluator:
 * `minute (0-59) hour (0-23) dayOfMonth (1-31) month (1-12) dayOfWeek (0-6, Sun=0 or 7)`.
 */
class CronExpression private constructor(
    val source: String,
    val minutes: Set<Int>,
    val hours: Set<Int>,
    val daysOfMonth: Set<Int>,
    val months: Set<Int>,
    val daysOfWeek: Set<Int>,
    val dayOfMonthWildcard: Boolean,
    val dayOfWeekWildcard: Boolean,
) {
    fun matches(time: ZonedDateTime): Boolean {
        if (time.minute !in minutes) return false
        if (time.hour !in hours) return false
        if (time.monthValue !in months) return false
        val dow = time.dayOfWeek.value % 7 // Sunday=0 .. Saturday=6
        val domMatch = time.dayOfMonth in daysOfMonth
        val dowMatch = dow in daysOfWeek
        return when {
            dayOfMonthWildcard && dayOfWeekWildcard -> true
            dayOfMonthWildcard -> dowMatch
            dayOfWeekWildcard -> domMatch
            else -> domMatch || dowMatch
        }
    }

    /**
     * Computes the next trigger timestamp strictly after [afterEpochMillis], searching up to 366 days ahead.
     */
    fun nextTriggerAfter(afterEpochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        var cursor = Instant.ofEpochMilli(afterEpochMillis)
            .atZone(zone)
            .withSecond(0)
            .withNano(0)
            .plusMinutes(1)
        val limit = cursor.plusDays(366)
        while (!cursor.isAfter(limit)) {
            if (cursor.monthValue !in months) {
                cursor = cursor.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0)
                continue
            }
            val dow = cursor.dayOfWeek.value % 7
            val dayOk = when {
                dayOfMonthWildcard && dayOfWeekWildcard -> true
                dayOfMonthWildcard -> dow in daysOfWeek
                dayOfWeekWildcard -> cursor.dayOfMonth in daysOfMonth
                else -> cursor.dayOfMonth in daysOfMonth || dow in daysOfWeek
            }
            if (!dayOk) {
                cursor = cursor.plusDays(1).withHour(0).withMinute(0)
                continue
            }
            if (cursor.hour !in hours) {
                cursor = cursor.plusHours(1).withMinute(0)
                continue
            }
            if (cursor.minute !in minutes) {
                cursor = cursor.plusMinutes(1)
                continue
            }
            return cursor.toInstant().toEpochMilli()
        }
        return null
    }

    companion object {
        fun parse(expression: String): CronExpression {
            val trimmed = expression.trim()
            val normalized = when (trimmed.lowercase()) {
                "@hourly" -> "0 * * * *"
                "@daily", "@midnight" -> "0 0 * * *"
                "@weekly" -> "0 0 * * 0"
                "@monthly" -> "0 0 1 * *"
                else -> trimmed
            }
            val parts = normalized.split(Regex("\\s+"))
            require(parts.size == 5) { "Cron expression must have 5 fields: $expression" }
            val minutes = parseField(parts[0], 0, 59, mapSevenToZero = false)
            val hours = parseField(parts[1], 0, 23, mapSevenToZero = false)
            val dom = parseField(parts[2], 1, 31, mapSevenToZero = false)
            val months = parseField(parts[3], 1, 12, mapSevenToZero = false)
            val dow = parseField(parts[4], 0, 7, mapSevenToZero = true)
            return CronExpression(
                source = trimmed,
                minutes = minutes,
                hours = hours,
                daysOfMonth = dom,
                months = months,
                daysOfWeek = dow,
                dayOfMonthWildcard = parts[2] == "*",
                dayOfWeekWildcard = parts[4] == "*",
            )
        }

        fun isValid(expression: String): Boolean = runCatching { parse(expression) }.isSuccess

        private fun parseField(field: String, min: Int, max: Int, mapSevenToZero: Boolean): Set<Int> {
            val values = linkedSetOf<Int>()
            for (token in field.split(',')) {
                val part = token.trim()
                require(part.isNotEmpty()) { "Empty cron token in '$field'" }
                val stepParts = part.split('/')
                require(stepParts.size in 1..2) { "Invalid cron step syntax: '$part'" }
                val step = if (stepParts.size == 2) {
                    val parsed = stepParts[1].toIntOrNull()
                    require(parsed != null && parsed > 0) { "Invalid cron step: '$part'" }
                    parsed
                } else {
                    1
                }
                val rangeToken = stepParts[0]
                val (start, end) = when {
                    rangeToken == "*" -> min to max
                    '-' in rangeToken -> {
                        val bounds = rangeToken.split('-')
                        require(bounds.size == 2) { "Invalid cron range: '$part'" }
                        val lo = bounds[0].toIntOrNull()
                        val hi = bounds[1].toIntOrNull()
                        require(lo != null && hi != null && lo <= hi && lo >= min && hi <= max) {
                            "Cron range out of bounds [$min..$max]: '$part'"
                        }
                        lo to hi
                    }
                    else -> {
                        val single = rangeToken.toIntOrNull()
                        require(single != null && single in min..max) {
                            "Cron value out of bounds [$min..$max]: '$part'"
                        }
                        if (stepParts.size == 2) single to max else single to single
                    }
                }
                var v = start
                while (v <= end) {
                    values.add(if (mapSevenToZero && v == 7) 0 else v)
                    v += step
                }
            }
            require(values.isNotEmpty()) { "Empty cron field '$field'" }
            return values
        }
    }
}
