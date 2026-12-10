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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.nsh07.pomodoro.service.FakePreferenceRepository
import org.nsh07.pomodoro.service.FakeTopicRepository
import org.nsh07.pomodoro.ui.settingsScreen.viewModel.SettingsKey
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests for [AppStatRepository], which records a session against today's row for one topic. */
class StatRepositoryTest : DatabaseTest(seedsDefaultTopic = true) {

    private var now = ZonedDateTime.parse("2026-12-05T12:30:00Z")
    private val preferences = FakePreferenceRepository(Topic.DEFAULT_TOPIC_ID)
    private val stateRepository by lazy { StateRepository(preferences, FakeTopicRepository()) }
    private val repository by lazy { AppStatRepository(statDao, Dispatchers.IO, stateRepository) { now } }

    @Test
    fun `daily breakdown joins consecutive saves and splits them at the day switch`(): Unit = runBlocking {
        val work = insertTopic("Work")
        now = ZonedDateTime.of(2026, 12, 8, 5, 0, 0, 0, ZoneId.systemDefault())
        val cutoff = now.toInstant().toEpochMilli()
        val minute = 60_000L
        val start = cutoff - 2 * minute
        val end = cutoff + minute
        repository.recordTrackedTime(TrackedInterval(work.id, start, cutoff - minute, true))
        repository.recordTrackedTime(TrackedInterval(work.id, cutoff - minute, end, true))
        repository.recordTrackedTime(TrackedInterval(work.id, end + minute, end + 2 * minute, false))

        val days = repository.observeDailyBreakdown().first()
        val today = now.toLocalDate()
        assertEquals(listOf(today, today.minusDays(1)), days.keys.toList())
        assertEquals(
            listOf(cutoff to end),
            days.getValue(today).map { it.startMillis to it.endMillis }
        )
        val previous = days.getValue(today.minusDays(1)).single()
        assertEquals(start to cutoff, previous.startMillis to previous.endMillis)
        assertEquals(minute, repository.getTodayStat().first()?.totalFocusTime())
        assertEquals(2 * minute, statDao.getStat(today.minusDays(1)).first()?.totalFocusTime())
        assertEquals(minute, repository.getTodayStat().first()?.breakTime)

        repository.deleteAllStats()
        assertEquals(emptyMap(), repository.observeDailyBreakdown().first())
    }

    @Test
    fun `editing and deleting a day slice preserves the rest of the focus run`(): Unit = runBlocking {
        val work = insertTopic("Work")
        now = ZonedDateTime.of(2026, 12, 8, 5, 0, 0, 0, ZoneId.systemDefault())
        val cutoff = now.toInstant().toEpochMilli()
        val minute = 60_000L
        val today = now.toLocalDate()
        val yesterday = today.minusDays(1)
        repository.recordTrackedTime(TrackedInterval(work.id, cutoff - 2 * minute, cutoff - minute, true))
        repository.recordTrackedTime(TrackedInterval(work.id, cutoff - minute, cutoff + minute, true))
        repository.addBreakTime(work.id, minute)

        assertTrue(repository.saveFocusInterval(null, cutoff + 3 * minute, cutoff + 4 * minute))
        assertEquals(4 * minute, repository.getAllTimeTotalFocusTime().first())
        val original = repository.observeDailyBreakdown().first().getValue(today).first()
        assertTrue(repository.saveFocusInterval(original, cutoff, cutoff + 2 * minute))
        assertFalse(repository.deleteFocusInterval(original))
        assertEquals(5 * minute, repository.getAllTimeTotalFocusTime().first())
        assertEquals(3 * minute, repository.getTodayStat().first()?.totalFocusTime())

        val edited = repository.observeDailyBreakdown().first().getValue(today).first()
        assertEquals(cutoff + 2 * minute, edited.endMillis)
        assertEquals(work.id, edited.topicId)
        assertTrue(repository.deleteFocusInterval(edited))

        val days = repository.observeDailyBreakdown().first()
        assertEquals(cutoff + 3 * minute, days.getValue(today).single().startMillis)
        val previous = days.getValue(yesterday).single()
        assertEquals(cutoff - 2 * minute, previous.startMillis)
        assertEquals(cutoff, previous.endMillis)
        assertEquals(3 * minute, repository.getAllTimeTotalFocusTime().first())
        assertEquals(minute, repository.getTodayStat().first()?.totalFocusTime())
        assertEquals(minute, repository.getTodayStat().first()?.breakTime)
    }

    @Test
    fun `moving an interval transfers its focus across days and time buckets`(): Unit = runBlocking {
        val zone = ZoneId.systemDefault()
        val oldDay = ZonedDateTime.of(2026, 12, 8, 11, 59, 0, 0, zone)
        val newDay = oldDay.plusDays(1)
        val minute = 60_000L
        val oldStart = oldDay.toInstant().toEpochMilli()
        val newStart = newDay.toInstant().toEpochMilli()

        assertTrue(repository.saveFocusInterval(null, oldStart, oldStart + 2 * minute))
        val initial = statDao.getStat(oldDay.toLocalDate()).first()
        assertEquals(minute, initial?.focusTimeQ2)
        assertEquals(minute, initial?.focusTimeQ3)

        val interval = repository.observeDailyBreakdown().first().values.single().single()
        assertTrue(repository.saveFocusInterval(interval, newStart + minute, newStart + 3 * minute))
        val moved = repository.getLastNDaysStats(7).first().single()
        assertEquals(newDay.toLocalDate(), moved.date)
        assertEquals(0L, moved.focusTimeQ2)
        assertEquals(2 * minute, moved.focusTimeQ3)
        assertEquals(2 * minute, repository.getAllTimeTotalFocusTime().first())

        val updated = repository.observeDailyBreakdown().first().values.single().single()
        assertTrue(repository.deleteFocusInterval(updated))
        assertTrue(repository.getLastNDaysStats(7).first().isEmpty())
        assertEquals(null, repository.getAllTimeTotalFocusTime().first())
    }

    @Test
    fun `focus time is recorded against one topic at a time`(): Unit = runBlocking {
        val work = insertTopic("Work")
        val reading = insertTopic("Reading")

        repository.addFocusTime(work.id, 1000)
        repository.addFocusTime(work.id, 500)
        repository.addFocusTime(reading.id, 250)
        repository.addBreakTime(reading.id, 75)

        assertEquals(1500L, topicDao.getStats(work.id).single().totalFocusTime())
        assertEquals(0L, topicDao.getStats(work.id).single().breakTime)
        assertEquals(250L, topicDao.getStats(reading.id).single().totalFocusTime())
        assertEquals(75L, topicDao.getStats(reading.id).single().breakTime)
    }

    @Test
    fun `focus time still lands on a day that was seeded empty first`(): Unit = runBlocking {
        val work = insertTopic("Work")

        statDao.insertStat(Stat(now.toLocalDate(), work.id, 0, 0, 0, 0, 0))
        repository.addFocusTime(work.id, 1000)
        repository.addBreakTime(work.id, 250)

        val today = topicDao.getStats(work.id).single()
        assertEquals(1000L, today.totalFocusTime())
        assertEquals(250L, today.breakTime)
    }

    @Test
    fun `all of a session's focus time lands in a single quarter`(): Unit = runBlocking {
        val work = insertTopic("Work")

        repository.addFocusTime(work.id, 1000)

        val today = topicDao.getStats(work.id).single()
        val quarters = listOf(
            today.focusTimeQ1,
            today.focusTimeQ2,
            today.focusTimeQ3,
            today.focusTimeQ4
        )
        assertEquals(listOf(1000L), quarters.filter { it != 0L })
    }

    @Test
    fun `break time is kept out of the focus quarters`(): Unit = runBlocking {
        val work = insertTopic("Work")

        repository.addBreakTime(work.id, 500)

        val today = topicDao.getStats(work.id).single()
        assertEquals(0L, today.totalFocusTime())
        assertEquals(500L, today.breakTime)
    }

    @Test
    fun `today rolls over at five by default for both focus and breaks`(): Unit = runBlocking {
        val work = insertTopic("Work")
        now = ZonedDateTime.parse("2026-12-05T04:59:00Z")

        repository.addFocusTime(work.id, 1000)
        repository.addBreakTime(work.id, 500)
        val previousDay = statFor("2026-12-04", work.id)
        assertEquals(1000L, previousDay?.focusTimeQ1)
        assertEquals(500L, previousDay?.breakTime)
        assertEquals(previousDay?.date, repository.getTodayStat().first()?.date)

        now = now.plusMinutes(1)
        repository.addFocusTime(work.id, 250)
        repository.addBreakTime(work.id, 75)
        val newDay = repository.getTodayStat().first()
        assertEquals(now.toLocalDate(), newDay?.date)
        assertEquals(250L, newDay?.totalFocusTime())
        assertEquals(75L, newDay?.breakTime)
    }

    @Test
    fun `today follows saved and changed switch times during collection`(): Unit = runBlocking {
        preferences.saveIntPreference(SettingsKey.DAY_SWITCH_TIME.key, 6 * 60 + 15)
        now = ZonedDateTime.parse("2026-12-05T06:14:00Z")
        val yesterday = stat("2026-12-04", Stat.MERGED_TOPIC_ID)
        val today = stat("2026-12-05", Stat.MERGED_TOPIC_ID)
        val work = insertTopic("Work")
        statDao.insertStat(yesterday.copy(topicId = work.id))
        statDao.insertStat(today.copy(topicId = work.id))

        val observed = withTimeout(5000) {
            repository.getTodayStat()
                .take(2)
                .onEach { stateRepository.settingsState.update { it.copy(daySwitchMinutes = 0) } }
                .toList()
        }
        assertEquals(listOf(yesterday, today), observed)
    }

    @Test
    fun `an active today flow rolls over without new activity`(): Unit = runBlocking {
        val beforeSwitch = ZonedDateTime.parse("2026-12-05T04:59:59.999Z")
        val atSwitch = beforeSwitch.plusNanos(1_000_000)
        val timestamps = listOf(beforeSwitch, atSwitch).iterator()
        val repository = AppStatRepository(statDao, Dispatchers.IO, stateRepository) {
            if (timestamps.hasNext()) timestamps.next() else atSwitch
        }

        assertEquals(
            listOf(beforeSwitch.toLocalDate().minusDays(1), atSwitch.toLocalDate()),
            withTimeout(5000) { repository.observeToday().take(2).toList() }
        )
    }
}
