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

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle

private enum class Picker { Date, Time }

@Composable
internal actual fun FocusIntervalDateTimeField(
    label: String,
    initialMillis: Long,
    zone: ZoneId,
    enabled: Boolean,
    isError: Boolean,
    onValueChange: (Long?) -> Unit
) {
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val locale = context.resources.configuration.locales[0]
    val dateFormatter = remember(locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            .withDecimalStyle(DecimalStyle.of(locale))
    }
    val timeFormatter = remember(locale, is24Hour) {
        DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale)
            .withDecimalStyle(DecimalStyle.of(locale))
    }
    val updateValue by rememberUpdatedState(onValueChange)
    var selected by remember(initialMillis, zone) {
        mutableStateOf(Instant.ofEpochMilli(initialMillis).atZone(zone).toLocalDateTime())
    }
    var picker by remember { mutableStateOf<Picker?>(null) }

    fun select(value: LocalDateTime) {
        selected = value
        updateValue(value.resolveIntervalTime(initialMillis, zone))
    }

    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val date = selected.format(dateFormatter)
            val time = selected.format(timeFormatter)
            OutlinedButton(
                onClick = { picker = Picker.Date },
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { contentDescription = "$label, $date" }
            ) {
                Text(date)
            }
            OutlinedButton(
                onClick = { picker = Picker.Time },
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "$label, $time" }
            ) {
                Text(time)
            }
        }
    }

    val activePicker = picker ?: return
    DisposableEffect(context, activePicker) {
        val dialog = when (activePicker) {
            Picker.Date -> DatePickerDialog(
                context,
                { _, year, month, day ->
                    select(LocalDate.of(year, month + 1, day).atTime(selected.toLocalTime()))
                },
                selected.year,
                selected.monthValue - 1,
                selected.dayOfMonth
            )
            Picker.Time -> TimePickerDialog(
                context,
                { _, hour, minute ->
                    val time = if (selected.hour == hour && selected.minute == minute) {
                        selected.toLocalTime()
                    } else {
                        LocalTime.of(hour, minute)
                    }
                    select(selected.toLocalDate().atTime(time))
                },
                selected.hour,
                selected.minute,
                is24Hour
            )
        }
        dialog.setOnDismissListener { picker = null }
        dialog.show()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}
