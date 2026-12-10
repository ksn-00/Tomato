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
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tests for [AppStatRepository], which records a session against today's row for one topic. */
class StatRepositoryTest : DatabaseTest() {

    private var now = ZonedDateTime.parse("2026-12-05T12:30:00Z")
    private val preferences = FakePreferenceRepository(Topic.DEFAULT_TOPIC_ID)
    private val stateRepository by lazy { StateRepository(preferences, FakeTopicRepository()) }
    private val repository by lazy { AppStatRepository(statDao, Dispatchers.IO, stateRepository) { now } }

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
