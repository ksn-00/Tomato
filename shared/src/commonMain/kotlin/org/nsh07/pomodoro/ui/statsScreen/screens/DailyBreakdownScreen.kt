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

package org.nsh07.pomodoro.ui.statsScreen.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_EXPANDED_LOWER_BOUND
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.nsh07.pomodoro.data.DailyFocusInterval
import org.nsh07.pomodoro.ui.mergePaddingValues
import org.nsh07.pomodoro.ui.theme.LocalAppFonts
import org.nsh07.pomodoro.ui.theme.TomatoShapeDefaults.PANE_MAX_WIDTH
import org.nsh07.pomodoro.ui.topBarWindowInsets
import tomato.shared.generated.resources.Res
import tomato.shared.generated.resources.add
import tomato.shared.generated.resources.add_focus_interval
import tomato.shared.generated.resources.arrow_back
import tomato.shared.generated.resources.back
import tomato.shared.generated.resources.cancel
import tomato.shared.generated.resources.confirm_delete_focus_interval
import tomato.shared.generated.resources.daily_breakdown
import tomato.shared.generated.resources.daily_breakdown_empty
import tomato.shared.generated.resources.delete
import tomato.shared.generated.resources.delete_focus_interval
import tomato.shared.generated.resources.delete_focus_interval_confirm
import tomato.shared.generated.resources.edit
import tomato.shared.generated.resources.edit_focus_interval
import tomato.shared.generated.resources.focus_interval_end
import tomato.shared.generated.resources.focus_interval_failed
import tomato.shared.generated.resources.focus_interval_invalid
import tomato.shared.generated.resources.focus_interval_start
import tomato.shared.generated.resources.save_focus_interval
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
fun DailyBreakdownScreen(
    days: Map<LocalDate, List<DailyFocusInterval>>?,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSave: suspend (DailyFocusInterval?, Long, Long) -> Boolean,
    onDelete: suspend (DailyFocusInterval) -> Boolean
) {
    val widthExpanded = currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WIDTH_DP_EXPANDED_LOWER_BOUND)
    val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val currentYear = LocalDate.now(zone).year
    val dayFormat = remember(locale) { DateTimeFormatter.ofPattern("MMM d", locale) }
    val fullDateFormat = remember(locale) { DateTimeFormatter.ofPattern("MMM d, uuuu", locale) }
    val timeFormat = remember(locale, zone) {
        DateTimeFormatter.ofPattern("HH:mm", locale)
            .withZone(zone)
            .withDecimalStyle(DecimalStyle.of(locale))
    }
    val scope = rememberCoroutineScope()
    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DailyFocusInterval?>(null) }
    var deleting by remember { mutableStateOf<DailyFocusInterval?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun submit(operation: suspend () -> Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                if (operation()) {
                    editorOpen = false
                    deleting = null
                } else {
                    failed = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(Res.string.daily_breakdown),
                        fontFamily = LocalAppFonts.current.topBarTitle
                    )
                },
                navigationIcon = {
                    if (!widthExpanded) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(Res.drawable.arrow_back), stringResource(Res.string.back))
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            editing = null
                            failed = false
                            editorOpen = true
                        },
                        enabled = days != null
                    ) {
                        Icon(
                            painterResource(Res.drawable.add),
                            stringResource(Res.string.add_focus_interval)
                        )
                    }
                },
                windowInsets = topBarWindowInsets()
            )
        }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val insets = mergePaddingValues(innerPadding, contentPadding)
            when {
                days == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                days.isEmpty() -> Text(
                    stringResource(Res.string.daily_breakdown_empty),
                    modifier = Modifier.align(Alignment.Center).padding(insets).padding(24.dp),
                    textAlign = TextAlign.Center,
                    color = colorScheme.onSurfaceVariant
                )
                else -> LazyColumn(
                    modifier = Modifier.widthIn(max = PANE_MAX_WIDTH).fillMaxSize().padding(horizontal = 16.dp),
                    contentPadding = insets,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    days.forEach { (date, intervals) ->
                        item(key = date.toString()) {
                            Text(
                                date.format(if (date.year == currentYear) dayFormat else fullDateFormat),
                                style = typography.titleLarge,
                                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp)
                                    .semantics { heading() }
                            )
                        }
                        items(intervals, key = { "$date-${it.id}" }) { interval ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(colorScheme.surfaceContainerLow)
                                    .padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val start = timeFormat.format(Instant.ofEpochMilli(interval.startMillis))
                                val end = timeFormat.format(Instant.ofEpochMilli(interval.endMillis))
                                Text("$start – $end", Modifier.weight(1f), style = typography.bodyLarge)
                                val minutes = TimeUnit.MILLISECONDS.toMinutes(interval.endMillis - interval.startMillis)
                                Text(
                                    String.format(locale, "%d:%02d", minutes / 60, minutes % 60),
                                    style = typography.bodyLarge,
                                    textAlign = TextAlign.End
                                )
                                IconButton(onClick = {
                                    editing = interval
                                    failed = false
                                    editorOpen = true
                                }) {
                                    Icon(
                                        painterResource(Res.drawable.edit),
                                        stringResource(Res.string.edit_focus_interval)
                                    )
                                }
                                IconButton(onClick = {
                                    deleting = interval
                                    failed = false
                                }) {
                                    Icon(
                                        painterResource(Res.drawable.delete),
                                        stringResource(Res.string.delete_focus_interval)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editorOpen) {
        FocusIntervalEditor(
            interval = editing,
            zone = zone,
            busy = busy,
            failed = failed,
            onDismiss = { if (!busy) editorOpen = false },
            onSave = { start, end ->
                val original = editing
                submit { onSave(original, start, end) }
            }
        )
    }
    deleting?.let { interval ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(stringResource(Res.string.delete_focus_interval)) },
            text = {
                Text(stringResource(
                    if (failed) Res.string.focus_interval_failed
                    else Res.string.delete_focus_interval_confirm
                ))
            },
            confirmButton = {
                TextButton(onClick = { submit { onDelete(interval) } }, enabled = !busy) {
                    Text(stringResource(Res.string.confirm_delete_focus_interval))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, enabled = !busy) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun FocusIntervalEditor(
    interval: DailyFocusInterval?,
    zone: ZoneId,
    busy: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
    onSave: (Long, Long) -> Unit
) {
    val initialEnd = remember(interval) {
        interval?.endMillis ?: Instant.now().truncatedTo(ChronoUnit.MINUTES).toEpochMilli()
    }
    val initialStart = interval?.startMillis ?: (initialEnd - 30 * 60_000L)
    var startMillis by remember(interval) { mutableStateOf<Long?>(initialStart) }
    var endMillis by remember(interval) { mutableStateOf<Long?>(initialEnd) }
    var invalid by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(
                if (interval == null) Res.string.add_focus_interval else Res.string.edit_focus_interval
            ))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FocusIntervalDateTimeField(
                    label = stringResource(Res.string.focus_interval_start),
                    initialMillis = initialStart,
                    zone = zone,
                    enabled = !busy,
                    isError = invalid,
                    onValueChange = {
                        startMillis = it
                        invalid = false
                    }
                )
                FocusIntervalDateTimeField(
                    label = stringResource(Res.string.focus_interval_end),
                    initialMillis = initialEnd,
                    zone = zone,
                    enabled = !busy,
                    isError = invalid,
                    onValueChange = {
                        endMillis = it
                        invalid = false
                    }
                )
                if (invalid) {
                    Text(stringResource(Res.string.focus_interval_invalid), color = colorScheme.error)
                } else if (failed) {
                    Text(stringResource(Res.string.focus_interval_failed), color = colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val start = startMillis
                    val end = endMillis
                    if (start != null && end != null && start < end) onSave(start, end)
                    else invalid = true
                }
            ) {
                Text(stringResource(Res.string.save_focus_interval))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(Res.string.cancel)) }
        }
    )
}

@Composable
internal expect fun FocusIntervalDateTimeField(
    label: String,
    initialMillis: Long,
    zone: ZoneId,
    enabled: Boolean,
    isError: Boolean,
    onValueChange: (Long?) -> Unit
)

internal fun LocalDateTime.resolveIntervalTime(initial: Long, zone: ZoneId): Long? {
    val initialTime = Instant.ofEpochMilli(initial).atZone(zone)
    if (this == initialTime.toLocalDateTime()) return initial
    val offsets = zone.rules.getValidOffsets(this)
    val offset = offsets.firstOrNull { it == initialTime.offset } ?: offsets.firstOrNull() ?: return null
    return toInstant(offset).toEpochMilli()
}
