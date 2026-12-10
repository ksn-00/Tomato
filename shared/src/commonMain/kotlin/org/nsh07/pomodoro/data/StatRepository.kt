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

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import org.nsh07.pomodoro.utils.androidSdkVersionAtLeast
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Interface for reading/writing statistics to the app's database. Ideally, writing should be done
 * through the timer screen's ViewModel and reading should be done through the stats screen's
 * ViewModel
 */
interface StatRepository {
    suspend fun insertStat(stat: Stat)

    suspend fun replaceStat(stat: Stat)

    suspend fun addFocusTime(topicId: Long, focusTime: Long)

    suspend fun addBreakTime(topicId: Long, breakTime: Long)

    suspend fun recordTrackedTime(interval: TrackedInterval)

    fun observeDailyBreakdown(): Flow<Map<LocalDate, List<DailyFocusInterval>>>

    suspend fun saveFocusInterval(original: DailyFocusInterval?, startMillis: Long, endMillis: Long): Boolean

    suspend fun deleteFocusInterval(interval: DailyFocusInterval): Boolean

    /** The current statistics date, updated when the configured cutoff takes effect. */
    fun observeToday(): Flow<LocalDate>

    fun getTodayStat(): Flow<Stat?>

    fun getLastNDaysStats(n: Int): Flow<List<Stat>>

    fun getLastNDaysAverageFocusTimes(n: Int): Flow<StatTime?>

    fun getAllTimeTotalFocusTime(): Flow<Long?>

    suspend fun getLastDate(): LocalDate?

    suspend fun deleteAllStats()
}

/**
 * See [StatRepository] for more details
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppStatRepository(
    private val statDao: StatDao,
    private val ioDispatcher: CoroutineDispatcher,
    private val stateRepository: StateRepository,
    private val onFocusHistoryChanged: suspend () -> Unit = {},
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() }
) : StatRepository {
    override suspend fun insertStat(stat: Stat) = statDao.insertStat(stat)

    override suspend fun replaceStat(stat: Stat) = statDao.replaceStat(stat)

    override suspend fun addFocusTime(topicId: Long, focusTime: Long) =
        withContext(ioDispatcher) {
            addStatTimes(statForTime(topicId, focusTime, isFocus = true))
        }

    override suspend fun addBreakTime(topicId: Long, breakTime: Long) =
        withContext(ioDispatcher) {
            addStatTimes(statForTime(topicId, breakTime, isFocus = false))
        }

    override suspend fun recordTrackedTime(interval: TrackedInterval) =
        withContext(ioDispatcher) {
            if (interval.isFocus) {
                statDao.recordFocusIntervals(interval.inStatsBuckets(loadDaySwitchMinutes(), now().zone))
            } else {
                val stat = statForTime(interval.topicId, interval.endMillis - interval.startMillis, isFocus = false)
                statDao.recordTrackedTime(interval, stat)
            }
        }

    override fun observeDailyBreakdown(): Flow<Map<LocalDate, List<DailyFocusInterval>>> =
        combine(statDao.observeFocusIntervals(), observeDaySwitchMinutes()) { intervals, minutes ->
            intervals.dailyFocusBreakdown(minutes, ZoneId.systemDefault())
        }.flowOn(ioDispatcher)

    override suspend fun saveFocusInterval(
        original: DailyFocusInterval?,
        startMillis: Long,
        endMillis: Long
    ): Boolean = withContext(ioDispatcher) {
        require(startMillis < endMillis)
        val replacement = TrackedInterval(
            original?.topicId ?: Topic.DEFAULT_TOPIC_ID, startMillis, endMillis, isFocus = true
        ).inStatsBuckets(loadDaySwitchMinutes(), ZoneId.systemDefault())
        val saved = if (original == null) {
            statDao.recordFocusIntervals(replacement)
            true
        } else {
            statDao.replaceDailyFocusInterval(original, replacement)
        }
        if (saved) onFocusHistoryChanged()
        saved
    }

    override suspend fun deleteFocusInterval(interval: DailyFocusInterval): Boolean =
        withContext(ioDispatcher) {
            val deleted = statDao.replaceDailyFocusInterval(interval, emptyList())
            if (deleted) onFocusHistoryChanged()
            deleted
        }

    private suspend fun statForTime(topicId: Long, duration: Long, isFocus: Boolean): Stat {
        val daySwitchMinutes = loadDaySwitchMinutes()
        val timestamp = now()
        val currentTime = timestamp.toLocalTime().toSecondOfDay()
        val secondsInDay = 24 * 60 * 60
        val quarter = when (currentTime) {
            in 0..(secondsInDay / 4) -> 1
            in (secondsInDay / 4)..(secondsInDay / 2) -> 2
            in (secondsInDay / 2)..(3 * secondsInDay / 4) -> 3
            else -> 4
        }
        val focusTime = if (isFocus) duration else 0
        return Stat(
            date = timestamp.statDate(daySwitchMinutes),
            topicId = topicId,
            focusTimeQ1 = if (quarter == 1) focusTime else 0,
            focusTimeQ2 = if (quarter == 2) focusTime else 0,
            focusTimeQ3 = if (quarter == 3) focusTime else 0,
            focusTimeQ4 = if (quarter == 4) focusTime else 0,
            breakTime = if (isFocus) 0 else duration
        )
    }

    private suspend fun addStatTimes(stat: Stat) {
        if (androidSdkVersionAtLeast(30)) {
            statDao.addStatTimes(
                stat.date, stat.topicId, stat.focusTimeQ1, stat.focusTimeQ2,
                stat.focusTimeQ3, stat.focusTimeQ4, stat.breakTime
            )
        } else {
            statDao.addStatTimesLegacy(
                stat.date, stat.topicId, stat.focusTimeQ1, stat.focusTimeQ2,
                stat.focusTimeQ3, stat.focusTimeQ4, stat.breakTime
            )
        }
    }

    private suspend fun loadDaySwitchMinutes(): Int {
        stateRepository.topicLoaded.first { it }
        return stateRepository.settingsState.value.daySwitchMinutes
    }

    private fun observeDaySwitchMinutes(): Flow<Int> = stateRepository.settingsState
        .onStart { stateRepository.topicLoaded.first { it } }
        .map { it.daySwitchMinutes }
        .distinctUntilChanged()

    override fun observeToday(): Flow<LocalDate> = observeDaySwitchMinutes()
        .transformLatest { minutes ->
            while (true) {
                val timestamp = now()
                val today = timestamp.statDate(minutes)
                emit(today)
                val nextSwitch = today.plusDays(1).atDaySwitch(minutes, timestamp.zone)
                val millisUntilSwitch = Duration.between(timestamp, nextSwitch).toMillis()
                // Recheck periodically in case the wall clock or timezone changes.
                delay(millisUntilSwitch.coerceIn(1L, 60_000L))
            }
        }
        .distinctUntilChanged()

    override fun getTodayStat(): Flow<Stat?> = observeToday().flatMapLatest(statDao::getStat)

    override fun getLastNDaysStats(n: Int): Flow<List<Stat>> =
        statDao.getLastNDaysStats(n)

    override fun getLastNDaysAverageFocusTimes(n: Int): Flow<StatTime?> =
        statDao.getLastNDaysAvgStats(n)

    override fun getAllTimeTotalFocusTime(): Flow<Long?> =
        statDao.getAllTimeTotalFocusTime()

    override suspend fun getLastDate(): LocalDate? = statDao.getLastDate()

    override suspend fun deleteAllStats() = statDao.clearStatsAndIntervals()
}

internal fun ZonedDateTime.statDate(daySwitchMinutes: Int): LocalDate {
    val date = toLocalDate()
    return if (isBefore(date.atDaySwitch(daySwitchMinutes, zone))) date.minusDays(1) else date
}

internal fun LocalDate.atDaySwitch(minutes: Int, zone: ZoneId): ZonedDateTime =
    atStartOfDay().plusMinutes(minutes.toLong()).atZone(zone)
