/*
 * Copyright (c) 2025-2026 Nishant Mishra
 *
 * This file is part of Tomato - a minimalist pomodoro timer for Android.
 *
 * Tomato is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * Tomato is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even
 * the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Tomato.
 * If not, see <https://www.gnu.org/licenses/>.
 */

package org.nsh07.pomodoro.data

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** A saved portion of an uninterrupted timer run, with times in epoch milliseconds. */
@Entity(
    tableName = "tracked_interval",
    foreignKeys = [
        ForeignKey(
            entity = Topic::class,
            parentColumns = ["id"],
            childColumns = ["topicId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("topicId"), Index("startMillis")]
)
data class TrackedInterval(
    val topicId: Long,
    val startMillis: Long,
    val endMillis: Long,
    val isFocus: Boolean,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val statsDate: LocalDate? = null,
    val statsQuarter: Int? = null
)

/** Divide focus time into pieces that can each be added to or removed from one stats bucket. */
internal fun TrackedInterval.inStatsBuckets(minutes: Int, zone: ZoneId): List<TrackedInterval> =
    buildList {
        var start = startMillis
        while (start < endMillis) {
            val instant = Instant.ofEpochMilli(start)
            val time = instant.atZone(zone)
            val date = time.statDate(minutes)
            val quarter = time.hour / 6
            val nextDay = date.plusDays(1).atDaySwitch(minutes, zone).toInstant().toEpochMilli()
            val quarterBoundary = time.toLocalDate().atStartOfDay().plusHours((quarter + 1) * 6L)
            val nextQuarter = ZonedDateTime.ofLocal(quarterBoundary, zone, time.offset)
                .toInstant().toEpochMilli()
            val nextTransition = zone.rules.nextTransition(instant)?.instant?.toEpochMilli()
            val end = minOf(endMillis, nextDay, nextQuarter, nextTransition ?: Long.MAX_VALUE)
            add(copy(id = 0, startMillis = start, endMillis = end, statsDate = date, statsQuarter = quarter))
            start = end
        }
    }

internal fun TrackedInterval.focusStats(duration: Long): Stat? {
    val date = statsDate ?: return null
    val quarter = statsQuarter ?: return null
    return Stat(
        date, topicId,
        if (quarter == 0) duration else 0,
        if (quarter == 1) duration else 0,
        if (quarter == 2) duration else 0,
        if (quarter == 3) duration else 0,
        0
    )
}

/** A visible portion of a focus run, with the original records needed to change it. */
data class DailyFocusInterval(
    val startMillis: Long,
    val endMillis: Long,
    val records: List<TrackedInterval>
) {
    val id get() = records.first().id
    val topicId get() = records.first().topicId
}

/** Joins consecutive saves within each recorded statistics day. */
internal fun List<TrackedInterval>.dailyFocusBreakdown(
    daySwitchMinutes: Int,
    zone: ZoneId
): Map<LocalDate, List<DailyFocusInterval>> {
    class Run(val start: Long, var end: Long, val records: MutableList<TrackedInterval>)

    val days = sortedMapOf<LocalDate, MutableList<Run>>(reverseOrder())
    for (record in this) {
        var start = record.startMillis
        while (start < record.endMillis) {
            val date = record.statsDate
                ?: Instant.ofEpochMilli(start).atZone(zone).statDate(daySwitchMinutes)
            val end = if (record.statsDate != null) record.endMillis else minOf(
                record.endMillis,
                date.plusDays(1).atDaySwitch(daySwitchMinutes, zone).toInstant().toEpochMilli()
            )
            val runs = days.getOrPut(date) { mutableListOf() }
            val previous = runs.lastOrNull()
            if (previous != null && previous.end == start && previous.records.last().topicId == record.topicId) {
                previous.end = end
                previous.records.add(record)
            } else {
                runs.add(Run(start, end, mutableListOf(record)))
            }
            start = end
        }
    }
    return days.mapValues { (_, runs) ->
        runs.map { DailyFocusInterval(it.start, it.end, it.records.toList()) }
    }
}
