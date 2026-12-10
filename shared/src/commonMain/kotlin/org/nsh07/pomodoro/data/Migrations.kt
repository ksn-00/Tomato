/*
 * Copyright (c) 2026 Nishant Mishra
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

import androidx.compose.ui.graphics.Color
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import org.nsh07.pomodoro.data.Topic.Companion.defaultTopic
import java.time.Instant
import java.time.ZoneId

val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `topic` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL COLLATE NOCASE,
                `color` INTEGER NOT NULL,
                `shape` TEXT NOT NULL,
                `focusTime` INTEGER NOT NULL,
                `shortBreakTime` INTEGER NOT NULL,
                `longBreakTime` INTEGER NOT NULL,
                `sessionLength` INTEGER NOT NULL,
                `autostartNextSession` INTEGER NOT NULL,
                `dndEnabled` INTEGER NOT NULL
            )
            """.trimIndent()
        )

        connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_topic_name` ON `topic` (`name`)")

        // Seed default topic with current global settings or hardcoded defaults if preferences don't exist
        connection.execSQL(
            """
            INSERT OR IGNORE INTO `topic`
                (`id`, `name`, `color`, `shape`, `focusTime`, `shortBreakTime`, `longBreakTime`, `sessionLength`, `autostartNextSession`, `dndEnabled`)
            VALUES (
                ${defaultTopic.id},
                '${defaultTopic.name}',
                ${Color.White.value.toLong()},
                '${defaultTopic.shape.name}',
                COALESCE((SELECT value FROM int_preference WHERE key = 'focus_time'), 1500000),
                COALESCE((SELECT value FROM int_preference WHERE key = 'short_break_time'), 300000),
                COALESCE((SELECT value FROM int_preference WHERE key = 'long_break_time'), 900000),
                COALESCE((SELECT value FROM int_preference WHERE key = 'session_length'), 4),
                COALESCE((SELECT value FROM boolean_preference WHERE key = 'autostart_next_session'), 0),
                COALESCE((SELECT value FROM boolean_preference WHERE key = 'dnd_enabled'), 0)
            )
            """.trimIndent()
        )

        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `new_stat` (
                `date` TEXT NOT NULL,
                `topicId` INTEGER NOT NULL,
                `focusTimeQ1` INTEGER NOT NULL, 
                `focusTimeQ2` INTEGER NOT NULL, 
                `focusTimeQ3` INTEGER NOT NULL, 
                `focusTimeQ4` INTEGER NOT NULL, 
                `breakTime` INTEGER NOT NULL, 
                PRIMARY KEY(`date`, `topicId`), 
                FOREIGN KEY(`topicId`) REFERENCES `topic`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )

        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_stat_topicId` ON `new_stat` (`topicId`)")

        // Copy existing data into new_stat, mapping to 'default' topic
        connection.execSQL(
            """
            INSERT INTO `new_stat` (`date`, `topicId`, `focusTimeQ1`, `focusTimeQ2`, `focusTimeQ3`, `focusTimeQ4`, `breakTime`)
            SELECT `date`, ${defaultTopic.id}, `focusTimeQ1`, `focusTimeQ2`, `focusTimeQ3`, `focusTimeQ4`, `breakTime` FROM `stat`
            """.trimIndent()
        )

        connection.execSQL("DROP TABLE `stat`")
        connection.execSQL("ALTER TABLE `new_stat` RENAME TO `stat`")

        // Clean up migrated settings from global preference tables
        connection.execSQL("DELETE FROM int_preference WHERE key IN ('focus_time', 'short_break_time', 'long_break_time', 'session_length')")
        connection.execSQL("DELETE FROM boolean_preference WHERE key IN ('autostart_next_session', 'dnd_enabled')")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE tracked_interval ADD COLUMN statsDate TEXT")
        connection.execSQL("ALTER TABLE tracked_interval ADD COLUMN statsQuarter INTEGER")

        val minutes = connection.prepare("SELECT value FROM int_preference WHERE key = 'day_switch_time'").use {
            if (it.step()) it.getLong(0).toInt() else 300
        }
        val zone = ZoneId.systemDefault()
        val intervals = connection.prepare(
            "SELECT topicId, startMillis, endMillis, id FROM tracked_interval WHERE isFocus = 1 ORDER BY id"
        ).use { rows ->
            buildList {
                while (rows.step()) {
                    add(TrackedInterval(rows.getLong(0), rows.getLong(1), rows.getLong(2), true, rows.getLong(3)))
                }
            }
        }

        // Version 4 booked timer saves at save time and also allowed log-only rows.
        // Use the interval end to identify the likely old bucket. Never subtract more than
        // was in that bucket before migration, or touch a different bucket to find a match.
        val remaining = mutableMapOf<Triple<String, Long, Int>, Long>()
        val migrated = mutableListOf<TrackedInterval>()
        for (interval in intervals) {
            val duration = interval.endMillis - interval.startMillis
            if (duration <= 0) continue
            val end = Instant.ofEpochMilli(interval.endMillis).atZone(zone)
            val date = end.statDate(minutes).toString()
            val quarter = ((end.toLocalTime().toSecondOfDay() - 1).coerceAtLeast(0) / (6 * 60 * 60)) + 1
            val column = "focusTimeQ$quarter"
            val key = Triple(date, interval.topicId, quarter)
            val credit = remaining.getOrPut(key) {
                connection.prepare("SELECT $column FROM stat WHERE date = ? AND topicId = ?").use {
                    it.bindText(1, date)
                    it.bindLong(2, interval.topicId)
                    if (it.step()) it.getLong(0) else 0
                }
            }
            // Without a matching balance, there is no reliable old contribution to reverse.
            if (credit < duration) continue
            remaining[key] = credit - duration
            connection.prepare("UPDATE stat SET $column = $column - ? WHERE date = ? AND topicId = ?").use {
                it.bindLong(1, duration)
                it.bindText(2, date)
                it.bindLong(3, interval.topicId)
                it.step()
            }
            connection.prepare(
                """
                DELETE FROM stat WHERE date = ? AND topicId = ?
                    AND focusTimeQ1 = 0 AND focusTimeQ2 = 0 AND focusTimeQ3 = 0 AND focusTimeQ4 = 0
                    AND breakTime = 0
                """.trimIndent()
            ).use {
                it.bindText(1, date)
                it.bindLong(2, interval.topicId)
                it.step()
            }
            connection.prepare("DELETE FROM tracked_interval WHERE id = ?").use {
                it.bindLong(1, interval.id)
                it.step()
            }
            migrated.addAll(interval.inStatsBuckets(minutes, zone))
        }

        for (interval in migrated) {
            val date = checkNotNull(interval.statsDate).toString()
            val quarter = checkNotNull(interval.statsQuarter)
            connection.prepare(
                "INSERT INTO tracked_interval (topicId, startMillis, endMillis, isFocus, statsDate, statsQuarter) VALUES (?, ?, ?, 1, ?, ?)"
            ).use {
                it.bindLong(1, interval.topicId)
                it.bindLong(2, interval.startMillis)
                it.bindLong(3, interval.endMillis)
                it.bindText(4, date)
                it.bindLong(5, quarter.toLong())
                it.step()
            }
            connection.prepare(
                """
                INSERT OR IGNORE INTO stat (date, topicId, focusTimeQ1, focusTimeQ2, focusTimeQ3, focusTimeQ4, breakTime)
                VALUES (?, ?, 0, 0, 0, 0, 0)
                """.trimIndent()
            ).use {
                it.bindText(1, date)
                it.bindLong(2, interval.topicId)
                it.step()
            }
            val column = "focusTimeQ${quarter + 1}"
            connection.prepare("UPDATE stat SET $column = $column + ? WHERE date = ? AND topicId = ?").use {
                it.bindLong(1, interval.endMillis - interval.startMillis)
                it.bindText(2, date)
                it.bindLong(3, interval.topicId)
                it.step()
            }
        }

    }
}
